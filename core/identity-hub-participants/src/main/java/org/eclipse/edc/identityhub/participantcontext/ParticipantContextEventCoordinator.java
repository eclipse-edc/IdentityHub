/*
 *  Copyright (c) 2024 Metaform Systems, Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems, Inc. - initial API and implementation
 *
 */

package org.eclipse.edc.identityhub.participantcontext;

import org.eclipse.edc.iam.did.spi.document.DidDocument;
import org.eclipse.edc.identityhub.spi.did.DidDocumentService;
import org.eclipse.edc.identityhub.spi.keypair.KeyPairService;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextCreated;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextDeleting;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.spi.event.Event;
import org.eclipse.edc.spi.event.EventEnvelope;
import org.eclipse.edc.spi.event.EventSubscriber;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.spi.telemetry.Telemetry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.stream.Stream;

import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;
import static org.eclipse.edc.spi.result.ServiceResult.success;

/**
 * Coordinates {@link ParticipantContextCreated} events. More specifically, it coordinates the sequence, in which the following actions are performed:
 * <ul>
 *     <li>Create DID Document</li>
 *     <li>Optional: publish DID document</li>
 *     <li>Add the KeyPairs, if any</li>
 * </ul>
 * To that end, the {@link ParticipantContextEventCoordinator} directly collaborates with the {@link KeyPairService} and the {@link DidDocumentService}.
 * <p>
 * If any of these actions fails, the creation of the participant context is rolled back by throwing a {@link ProvisioningException}.
 * <p>
 * Please note that once this initial sequence is executed, every collaborator service emits their events as per their event contract.
 * For example, once a KeyPair is added, the {@link KeyPairService} will emit a {@link org.eclipse.edc.identityhub.spi.events.keypair.KeyPairAdded} event. The {@link DidDocumentService}
 * can then react to this event by updating the DID Document.
 */
class ParticipantContextEventCoordinator implements EventSubscriber {
    private final Monitor monitor;
    private final DidDocumentService didDocumentService;
    private final KeyPairService keyPairService;
    private final IdentityHubParticipantContextService participantContextService;
    private final Telemetry telemetry;

    ParticipantContextEventCoordinator(Monitor monitor, DidDocumentService didDocumentService, KeyPairService keyPairService, IdentityHubParticipantContextService participantContextService, Telemetry telemetry) {
        this.monitor = monitor;
        this.didDocumentService = didDocumentService;
        this.keyPairService = keyPairService;
        this.participantContextService = participantContextService;
        this.telemetry = telemetry;
    }

    @Override
    public <E extends Event> void on(EventEnvelope<E> event) {
        var payload = event.getPayload();
        if (payload instanceof ParticipantContextCreated createdEvent) {
            var manifest = createdEvent.getManifest();

            telemetry.contextPropagationMiddleware(() -> {
                var doc = DidDocument.Builder.newInstance()
                        .id(manifest.getDid())
                        .service(manifest.getServiceEndpoints().stream().toList())
                        // updating and adding a verification method happens as a result of the KeyPairAddedEvent
                        .build();

                if (manifest.isActive() && manifest.getKeys().isEmpty()) {
                    monitor.warning(("The ParticipantContext '%s' is 'active', but has no KeyPair. Its DID Document has no Verification Methods, " +
                            "so it is not operational until an active KeyPair is added.").formatted(manifest.getParticipantContextId()));
                }

                var addedKeys = new ArrayList<KeyDescriptor>();
                try {
                    var result = didDocumentService.store(doc, manifest.getParticipantContextId())
                            // adding the keypair event will cause the DidDocumentService to update the DID
                            .compose(u -> storeKeyPairs(createdEvent, addedKeys))
                            .compose(u -> manifest.isActive()
                                    ? participantContextService.updateParticipant(manifest.getParticipantContextId(), IdentityHubParticipantContext::activate) //implicitly publishes the did document
                                    : success());
                    if (result.failed()) {
                        // rolls back the creation of the participant context
                        throw new ProvisioningException(result);
                    }
                } catch (RuntimeException e) {
                    // the key material is not part of the transaction that creates the participant context
                    addedKeys.forEach(key -> keyPairService.discardKeyMaterial(manifest.getParticipantContextId(), key));
                    throw e;
                }
                return null;
            }, createdEvent).get();


        } else if (payload instanceof ParticipantContextDeleting deletionEvent) {
            var participantContext = deletionEvent.getParticipantContext();

            // unpublish and delete did document, remove keypairs
            telemetry.contextPropagationMiddleware(() -> {
                didDocumentService.unpublish(participantContext.getDid())
                        .compose(u -> didDocumentService.deleteById(participantContext.getDid()))
                        .compose(u -> keyPairService.query(queryByParticipantContextId(participantContext.getParticipantContextId()).build()))
                        .compose(keyPairs -> keyPairs.stream()
                                .map(r -> keyPairService.revokeKey(r.getId(), null))
                                .reduce(this::merge)
                                .orElse(success()))
                        .onFailure(f -> monitor.warning("Removing key pairs from a deleted ParticipantContext failed: %s".formatted(f.getFailureDetail())));
                return null;
            }, deletionEvent).get();
        } else {
            monitor.warning("Received event with unexpected payload type: %s".formatted(payload.getClass()));
        }
    }

    /**
     * Adds the key pairs of the manifest until one fails. Active key pairs are added first, because an inactive one is
     * rejected if there is no active key pair for its usages. An active key pair becomes the default unless it shares a usage
     * with another default key pair. Those with more usages take precedence, so that fewer usages are left without a default.
     *
     * @param addedKeys collects the keys whose key pairs were added
     */
    private ServiceResult<Void> storeKeyPairs(ParticipantContextCreated createdEvent, List<KeyDescriptor> addedKeys) {
        var participantContextId = createdEvent.getParticipantContextId();
        var keys = createdEvent.getManifest().getKeys().stream()
                .sorted(Comparator.comparing(KeyDescriptor::isActive).reversed()
                        .thenComparing(key -> key.getUsage().size(), Comparator.reverseOrder())
                        .thenComparing(KeyDescriptor::getKeyId, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        var usagesWithDefault = EnumSet.noneOf(KeyPairUsage.class);
        for (var key : keys) {
            var makeDefault = key.isActive() && Collections.disjoint(usagesWithDefault, key.getUsage());
            var result = keyPairService.addKeyPair(participantContextId, key, makeDefault);
            if (result.failed()) {
                return result;
            }
            addedKeys.add(key);
            if (makeDefault) {
                usagesWithDefault.addAll(key.getUsage());
            }
        }
        return success();
    }

    private ServiceResult<Void> merge(ServiceResult<Void> sr1, ServiceResult<Void> sr2) {
        return sr1.succeeded() && sr2.succeeded() ? success() :
                ServiceResult.unexpected(Stream.concat(sr1.getFailureMessages().stream(), sr2.getFailureMessages().stream()).toArray(String[]::new));
    }
}
