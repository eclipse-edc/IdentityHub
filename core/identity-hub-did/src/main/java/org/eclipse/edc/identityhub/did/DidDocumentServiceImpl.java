/*
 *  Copyright (c) 2023 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.did;

import com.nimbusds.jose.jwk.JWK;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import org.eclipse.edc.iam.did.spi.document.DidDocument;
import org.eclipse.edc.iam.did.spi.document.Service;
import org.eclipse.edc.iam.did.spi.document.VerificationMethod;
import org.eclipse.edc.identityhub.keypairs.PublicKeyJwk;
import org.eclipse.edc.identityhub.spi.did.DidDocumentPublisherRegistry;
import org.eclipse.edc.identityhub.spi.did.DidDocumentService;
import org.eclipse.edc.identityhub.spi.did.model.DidResource;
import org.eclipse.edc.identityhub.spi.did.model.DidState;
import org.eclipse.edc.identityhub.spi.did.store.DidResourceStore;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairActivated;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairDeactivated;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairRevoked;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextUpdated;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.keys.spi.KeyParserRegistry;
import org.eclipse.edc.participantcontext.spi.store.ParticipantContextStore;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContext;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContextState;
import org.eclipse.edc.security.token.jwt.CryptoConverter;
import org.eclipse.edc.spi.event.Event;
import org.eclipse.edc.spi.event.EventEnvelope;
import org.eclipse.edc.spi.event.EventSubscriber;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.query.SortOrder;
import org.eclipse.edc.spi.result.AbstractResult;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.spi.telemetry.Telemetry;
import org.eclipse.edc.spi.telemetry.TraceCarrier;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.jetbrains.annotations.Nullable;

import java.security.KeyPair;
import java.security.PublicKey;
import java.text.ParseException;
import java.util.Collection;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;
import static org.eclipse.edc.spi.result.Result.failure;
import static org.eclipse.edc.spi.result.ServiceResult.success;

/**
 * This is an aggregate service to manage CRUD operations of {@link DidDocument}s as well as handle their
 * publishing and un-publishing. All methods are executed transactionally.
 * <p>
 * Every change of a DID document reads the {@link DidResource}, changes it and writes it back as a whole. The resource is
 * therefore locked until the transaction completes, so that concurrent changes, e.g. on several runtimes, can not
 * overwrite each other.
 */
public class DidDocumentServiceImpl implements DidDocumentService, EventSubscriber {

    private final TransactionContext transactionContext;
    private final DidResourceStore didResourceStore;
    private final DidDocumentPublisherRegistry registry;
    private final ParticipantContextStore participantContextStore;
    private final Monitor monitor;
    private final KeyParserRegistry keyParserRegistry;
    private final Telemetry telemetry;
    private final ServiceEndpointValidator serviceEndpointValidator = new ServiceEndpointValidator();

    public DidDocumentServiceImpl(TransactionContext transactionContext, DidResourceStore didResourceStore, DidDocumentPublisherRegistry registry,
                                  ParticipantContextStore participantContextStore, Monitor monitor, KeyParserRegistry keyParserRegistry, Telemetry telemetry) {
        this.transactionContext = transactionContext;
        this.didResourceStore = didResourceStore;
        this.registry = registry;
        this.participantContextStore = participantContextStore;
        this.monitor = monitor;
        this.keyParserRegistry = keyParserRegistry;
        this.telemetry = telemetry;
    }

    @Override
    @WithSpan(value = "did-document.store", kind = SpanKind.INTERNAL)
    public ServiceResult<Void> store(DidDocument document, String participantContextId) {
        var services = serviceEndpointValidator.validate(document.getService());
        if (services.failed()) {
            return ServiceResult.badRequest(services.getFailureDetail());
        }
        return transactionContext.execute(() -> {
            var res = DidResource.Builder.newInstance()
                    .document(document)
                    .did(document.getId())
                    .participantContextId(participantContextId)
                    .state(DidState.GENERATED.code())
                    .build();
            var result = didResourceStore.save(res);
            return result.succeeded() ?
                    success() :
                    ServiceResult.fromFailure(result);
        });
    }

    @Override
    public ServiceResult<Void> deleteById(String did) {
        return transactionContext.execute(() -> {
            var existing = findByIdForUpdate(did);
            if (existing == null) {
                return ServiceResult.notFound(notFoundMessage(did));
            }
            if (existing.getState() == DidState.PUBLISHED.code()) {
                return ServiceResult.conflict("Cannot delete DID '%s' because it is already published. Un-publish first!".formatted(did));
            }
            var res = didResourceStore.deleteById(did);
            return res.succeeded() ?
                    success() :
                    ServiceResult.fromFailure(res);
        });
    }

    @Override
    public ServiceResult<Void> publish(String did) {
        return transactionContext.execute(() -> {
            var existingResource = findByIdForUpdate(did);
            if (existingResource == null) {
                return ServiceResult.notFound(notFoundMessage(did));
            }
            var participantContextId = existingResource.getParticipantContextId();
            return ServiceResult.from(participantContextStore.findById(participantContextId))
                    .map(ParticipantContext::getStateAsEnum)
                    .compose(state -> {
                        var canPublish = state.equals(ParticipantContextState.ACTIVATED);
                        if (canPublish) {
                            var publisher = registry.getPublisher(did);
                            if (publisher == null) {
                                return ServiceResult.badRequest(noPublisherFoundMessage(did));
                            }
                            var publishResult = publisher.publish(did);
                            return publishResult.succeeded() ?
                                    success() :
                                    ServiceResult.badRequest(publishResult.getFailureDetail());
                        }
                        return ServiceResult.badRequest(("Cannot publish DID '%s' for participant '%s' because the ParticipantContext state is not '%s', " +
                                "but '%s'.")
                                .formatted(did, participantContextId, ParticipantContextState.ACTIVATED, state));
                    });
        });
    }

    @Override
    public ServiceResult<Void> unpublish(String did) {
        return transactionContext.execute(() -> {
            var existingResource = findByIdForUpdate(did);
            if (existingResource == null) {
                return ServiceResult.notFound(notFoundMessage(did));
            }

            var participantContextId = existingResource.getParticipantContextId();
            return ServiceResult.from(participantContextStore.findById(participantContextId))
                    .map(ParticipantContext::getStateAsEnum)
                    .compose(state -> {
                        var canUnpublish = state.equals(ParticipantContextState.DEACTIVATED);
                        if (canUnpublish) {
                            var publisher = registry.getPublisher(did);
                            if (publisher == null) {
                                return ServiceResult.badRequest(noPublisherFoundMessage(did));
                            }
                            // only unpublish if published, NOOP otherwise
                            if (existingResource.getState() == DidState.PUBLISHED.code()) {
                                var publishResult = publisher.unpublish(did);
                                return publishResult.succeeded() ?
                                        success() :
                                        ServiceResult.badRequest(publishResult.getFailureDetail());
                            }
                            monitor.info("Unpublishing DID Document '%s' in state '%s', unpublishing is a NOOP.".formatted(did, existingResource.getStateAsEnum()));
                            return success();
                        }
                        return ServiceResult.badRequest(("Cannot un-publish DID '%s' for participant '%s' because the ParticipantContext is not '%s' state, " +
                                "but was '%s'.")
                                .formatted(did, participantContextId, ParticipantContextState.DEACTIVATED, state));
                    });
        });
    }


    @Override
    public ServiceResult<Collection<DidDocument>> queryDocuments(QuerySpec query) {
        return transactionContext.execute(() -> {
            var res = didResourceStore.query(query);
            return success(res.stream().map(DidResource::getDocument).toList());
        });
    }

    @Override
    public DidResource findById(String did) {
        return transactionContext.execute(() -> didResourceStore.findById(did));
    }

    @Override
    public ServiceResult<Void> addService(String did, Service service) {
        var valid = serviceEndpointValidator.validate(service);
        if (valid.failed()) {
            return ServiceResult.badRequest(valid.getFailureDetail());
        }
        return transactionContext.execute(() -> {
            var didResource = findByIdForUpdate(did);
            if (didResource == null) {
                return ServiceResult.notFound("DID '%s' not found.".formatted(did));
            }
            var services = didResource.getDocument().getService();
            if (services.stream().anyMatch(s -> s.getId().equals(service.getId()))) {
                return ServiceResult.conflict("DID '%s' already contains a service endpoint with ID '%s'.".formatted(did, service.getId()));
            }
            services.add(service);
            var updateResult = didResourceStore.update(didResource);
            return updateResult.succeeded() ?
                    success() :
                    ServiceResult.fromFailure(updateResult);

        });
    }

    @Override
    public ServiceResult<Void> replaceService(String did, Service service) {
        var valid = serviceEndpointValidator.validate(service);
        if (valid.failed()) {
            return ServiceResult.badRequest(valid.getFailureDetail());
        }
        return transactionContext.execute(() -> {
            var didResource = findByIdForUpdate(did);
            if (didResource == null) {
                return ServiceResult.notFound("DID '%s' not found.".formatted(did));
            }

            var services = didResource.getDocument().getService();
            var toBeReplaced = services.stream().filter(s -> s.getId().equals(service.getId())).findAny();
            if (toBeReplaced.isEmpty()) {
                return ServiceResult.badRequest("DID '%s' does not contain a service endpoint with ID '%s'.".formatted(did, service.getId()));
            }

            services.remove(toBeReplaced.get());
            services.add(service);

            return didResourceStore.update(didResource).flatMap(ServiceResult::from);
        });
    }

    @Override
    public ServiceResult<Void> removeService(String did, String serviceId) {
        return transactionContext.execute(() -> {
            var didResource = findByIdForUpdate(did);
            if (didResource == null) {
                return ServiceResult.notFound("DID '%s' not found.".formatted(did));
            }
            var services = didResource.getDocument().getService();
            var hasRemoved = services.removeIf(s -> s.getId().equals(serviceId));
            if (!hasRemoved) {
                return ServiceResult.badRequest("DID '%s' does not contain a service endpoint with ID '%s'.".formatted(did, serviceId));
            }
            var updateResult = didResourceStore.update(didResource);
            return updateResult.succeeded() ?
                    success() :
                    ServiceResult.fromFailure(updateResult);

        });
    }

    @Override
    public <E extends Event> void on(EventEnvelope<E> eventEnvelope) {
        var payload = eventEnvelope.getPayload();


        var s = (Supplier<Void>) () -> {
            if (payload instanceof ParticipantContextUpdated event) {
                updated(event);
            } else if (payload instanceof KeyPairRevoked event) {
                keypairRevoked(event);
            } else if (payload instanceof KeyPairActivated event) {
                keyPairActivated(event);
            } else if (payload instanceof KeyPairDeactivated event) {
                keyPairDeactivated(event);
            } else {
                monitor.warning("Received event with unexpected payload type: %s".formatted(payload.getClass()));
            }
            return null;
        };

        if (payload instanceof TraceCarrier carrier) {
            telemetry.contextPropagationMiddleware(s, carrier).get();
        } else {
            s.get();
        }

    }

    @WithSpan(value = "did-document.keypair-activated", kind = SpanKind.INTERNAL)
    private void keyPairActivated(KeyPairActivated event) {
        transactionContext.execute(() -> {
            var didResources = findByParticipantContextIdForUpdate(event.getParticipantContextId());
            if (didResources.isEmpty()) {
                monitor.warning("No DidResources were found for participant '%s'. No updated will be performed.".formatted(event.getParticipantContextId()));
            }

            // add the public key as verification method to all did resources
            var serialized = event.getPublicKeySerialized();
            
            // only convert if not already in JWK format. The DID document is public, so only the public part of the key is
            // published, also for key pairs that were stored with private key material
            var jwkResult = tryParseJwk(serialized)
                    .onFailure(f -> monitor.debug("Serialized key is not JWK (message: %s), attempting to convert".formatted(f.getFailureDetail())))
                    .recover(f -> keyParserRegistry.parse(serialized)
                            .map(pk -> CryptoConverter.createJwk(new KeyPair((PublicKey) pk, null))))
                    .compose(PublicKeyJwk::publicPart);

            if (jwkResult.failed()) {
                monitor.warning("Error adding KeyPair '%s' to DID Document of participant '%s': %s".formatted(event.getKeyPairResource().getId(), event.getParticipantContextId(), jwkResult.getFailureDetail()));
                return;
            }

            // a participant context that is not active (yet) must not publish its DID documents. A participant context
            // that is created as active adds its key pairs first, and publishes its DID documents once it is activated.
            var isActive = participantContextStore.findById(event.getParticipantContextId())
                    .map(pc -> pc.getStateAsEnum() == ParticipantContextState.ACTIVATED)
                    .orElse(f -> false);

            var errors = didResources.stream()
                    .map(dd -> {
                        // verifiers reject a DID document whose verification methods do not have unique IDs, which would
                        // make all of the participant's keys unusable. A key pair that is activated (again) under an ID
                        // that is already present therefore replaces the verification method, instead of adding a second one.
                        // Adding a key pair with the same ID twice will effectively silently revoke the first one!
                        dd.getDocument().getVerificationMethod().removeIf(vm -> event.getKeyId().equals(vm.getId()));
                        dd.getDocument().getVerificationMethod().add(VerificationMethod.Builder.newInstance()
                                .id(event.getKeyId())
                                .publicKeyJwk(jwkResult.getContent().toJSONObject())
                                .controller(dd.getDocument().getId())
                                .type(event.getKeyType())
                                .build());
                        // the key is declared only for the verification relationships of its usages, so that e.g. a
                        // token signing key cannot be used to sign credentials. A re-activated key pair may have
                        // different usages, so relationships of earlier activations are removed first.
                        removeVerificationRelationships(dd.getDocument(), event.getKeyId());
                        event.getKeyPairResource().getUsage()
                                .forEach(usage -> verificationRelationship(dd.getDocument(), usage).add(event.getKeyId()));
                        return ServiceResult.from(didResourceStore.update(dd))
                                .compose(v -> isActive ? publish(dd.getDid()) : success());
                    })
                    .filter(ServiceResult::failed)
                    .map(AbstractResult::getFailureDetail)
                    .collect(Collectors.joining(","));

            if (!errors.isEmpty()) {
                monitor.warning("Updating DID documents after activating a KeyPair failed: %s".formatted(errors));
            }
        });
    }

    /**
     * Returns the verification relationship of the DID document that declares keys for the given usage:
     * <ul>
     *     <li>credentials are verified with the issuer's {@code assertionMethod} keys (VC Data Model, Controlled Identifiers)</li>
     *     <li>a verifier only accepts a VP whose signing key is declared for {@code authentication} (DCP §5.4.3)</li>
     *     <li>the signing key of a self-issued ID token MUST have the {@code capabilityInvocation} relationship (DCP §4.3.3)</li>
     * </ul>
     */
    private List<String> verificationRelationship(DidDocument document, KeyPairUsage usage) {
        return switch (usage) {
            case CREDENTIAL_SIGNING -> document.getAssertionMethod();
            case PRESENTATION_SIGNING -> document.getAuthentication();
            case TOKEN_SIGNING -> document.getCapabilityInvocation();
        };
    }

    private void removeVerificationRelationships(DidDocument document, String keyId) {
        document.getAssertionMethod().removeIf(keyId::equals);
        document.getAuthentication().removeIf(keyId::equals);
        document.getCapabilityInvocation().removeIf(keyId::equals);
    }

    private Result<JWK> tryParseJwk(String serialized) {
        try {
            return Result.success(JWK.parse(serialized));
        } catch (ParseException e) {
            return failure("Failed to parse JWK from string: %s".formatted(e));
        }
    }

    @WithSpan(value = "did-document.keypair-revoked", kind = SpanKind.INTERNAL)
    private void keypairRevoked(KeyPairRevoked event) {
        transactionContext.execute(() -> {
            var errors = findByParticipantContextIdForUpdate(event.getParticipantContextId()).stream()
                    .map(didResource -> removeKey(didResource, event.getKeyId()))
                    .filter(StoreResult::failed)
                    .map(AbstractResult::getFailureDetail)
                    .collect(Collectors.joining(","));

            if (!errors.isEmpty()) {
                monitor.warning("Updating DID documents after revoking a KeyPair failed: %s".formatted(errors));
            }
        });
    }

    @WithSpan(value = "did-document.keypair-deactivated", kind = SpanKind.INTERNAL)
    private void keyPairDeactivated(KeyPairDeactivated event) {
        transactionContext.execute(() -> {
            var errors = findByParticipantContextIdForUpdate(event.getParticipantContextId()).stream()
                    .map(didResource -> ServiceResult.from(removeKey(didResource, event.getKeyId()))
                            .compose(v -> didResource.getState() == DidState.PUBLISHED.code() ? publish(didResource.getDid()) : success()))
                    .filter(ServiceResult::failed)
                    .map(AbstractResult::getFailureDetail)
                    .collect(Collectors.joining(","));

            if (!errors.isEmpty()) {
                monitor.warning("Updating DID documents after deactivating a KeyPair failed: %s".formatted(errors));
            }
        });
    }

    /**
     * Removes the verification method of a key from the DID document, and from all verification relationships.
     */
    private StoreResult<Void> removeKey(DidResource didResource, String keyId) {
        didResource.getDocument().getVerificationMethod().removeIf(vm -> vm.getId().equals(keyId));
        removeVerificationRelationships(didResource.getDocument(), keyId);
        return didResourceStore.update(didResource);
    }

    @WithSpan(value = "did-document.updated", kind = SpanKind.INTERNAL)
    private void updated(ParticipantContextUpdated event) {
        var newState = event.getNewState();
        var forParticipant = findByParticipantContextId(event.getParticipantContextId());
        var errors = forParticipant
                .stream()
                .map(resource -> switch (newState) {
                    case ACTIVATED -> publish(resource.getDid());
                    case DEACTIVATED -> unpublish(resource.getDid());
                    default -> ServiceResult.success();
                })
                .filter(AbstractResult::failed)
                .map(AbstractResult::getFailureDetail)
                .collect(Collectors.joining(", "));

        if (!errors.isEmpty()) {
            monitor.warning("Updating DID documents after updating a ParticipantContext failed: %s".formatted(errors));
        }
    }

    /**
     * Finds the {@link DidResource} and locks it until the surrounding transaction completes.
     */
    private @Nullable DidResource findByIdForUpdate(String did) {
        var query = QuerySpec.Builder.newInstance()
                .filter(new Criterion("did", "=", did))
                .build();
        return didResourceStore.queryForUpdate(query).stream().findFirst().orElse(null);
    }

    /**
     * Finds the {@link DidResource}s of the participant and locks them until the surrounding transaction completes.
     */
    private Collection<DidResource> findByParticipantContextIdForUpdate(String participantContextId) {
        return didResourceStore.queryForUpdate(byParticipantContextId(participantContextId));
    }

    private Collection<DidResource> findByParticipantContextId(String participantContextId) {
        return didResourceStore.query(byParticipantContextId(participantContextId));
    }

    /**
     * Sorts the {@link DidResource}s by DID, so that all transactions that change several of them lock them in the same
     * order, and can not deadlock.
     */
    private QuerySpec byParticipantContextId(String participantContextId) {
        return queryByParticipantContextId(participantContextId)
                .sortField("did")
                .sortOrder(SortOrder.ASC)
                .build();
    }

}
