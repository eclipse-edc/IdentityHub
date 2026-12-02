/*
 *  Copyright (c) 2026 Metaform Systems Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems Inc. - initial API and implementation
 *
 */

package org.eclipse.edc.identityhub.core.services.participant;

import org.eclipse.edc.identityhub.spi.credential.request.store.HolderCredentialRequestStore;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextDeleted;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialUsage;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialOfferStore;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.spi.event.Event;
import org.eclipse.edc.spi.event.EventEnvelope;
import org.eclipse.edc.spi.event.EventSubscriber;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.AbstractResult;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.transaction.spi.TransactionContext;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;

import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;

/**
 * Deletes the credentials, credential requests and credential offers a participant context holds, once the participant
 * context is deleted, so that a participant context that is created later with the same ID does not inherit them.
 * Credentials that an issuer keeps, e.g. status list credentials, are not deleted.
 */
public class HolderDataCleanup implements EventSubscriber {
    private static final int BATCH_SIZE = 100;
    private final CredentialStore credentialStore;
    private final HolderCredentialRequestStore credentialRequestStore;
    private final CredentialOfferStore credentialOfferStore;
    private final TransactionContext transactionContext;
    private final Monitor monitor;

    public HolderDataCleanup(CredentialStore credentialStore, HolderCredentialRequestStore credentialRequestStore,
                             CredentialOfferStore credentialOfferStore, TransactionContext transactionContext, Monitor monitor) {
        this.credentialStore = credentialStore;
        this.credentialRequestStore = credentialRequestStore;
        this.credentialOfferStore = credentialOfferStore;
        this.transactionContext = transactionContext;
        this.monitor = monitor;
    }

    @Override
    public <E extends Event> void on(EventEnvelope<E> event) {
        if (event.getPayload() instanceof ParticipantContextDeleted deleted) {
            deleteHolderData(deleted.getParticipantContextId());
        } else {
            monitor.warning("Received event with unexpected payload type: %s".formatted(event.getPayload().getClass()));
        }
    }

    private void deleteHolderData(String participantContextId) {
        transactionContext.execute(() -> {
            deleteInBatches(participantContextId, "credentials",
                    List.of(new Criterion("usage", "=", CredentialUsage.Holder.toString())),
                    credentialStore::query,
                    credential -> credentialStore.deleteById(participantContextId, credential.getId()));
            deleteInBatches(participantContextId, "credential requests", List.of(),
                    query -> StoreResult.success(credentialRequestStore.query(query)),
                    request -> credentialRequestStore.deleteById(request.getId()));
            deleteInBatches(participantContextId, "credential offers", List.of(),
                    query -> StoreResult.success(credentialOfferStore.query(query)),
                    offer -> credentialOfferStore.deleteById(offer.getId()));
        });
    }

    /**
     * Deletes the matching items page by page. Each page is read from the offset that skips the items that could not
     * be deleted, so that they are neither read again nor cause other items to be skipped.
     */
    private <T> void deleteInBatches(String participantContextId, String type, List<Criterion> filter,
                                     Function<QuerySpec, StoreResult<? extends Collection<T>>> query,
                                     Function<T, StoreResult<Void>> delete) {
        var errors = new ArrayList<String>();
        int batchSize;
        do {
            var querySpec = queryByParticipantContextId(participantContextId)
                    .filter(filter)
                    .sortField("id")
                    .offset(errors.size())
                    .limit(BATCH_SIZE)
                    .build();
            var result = query.apply(querySpec);
            if (result.failed()) {
                errors.add(result.getFailureDetail());
                break;
            }
            var batch = result.getContent();
            batch.stream()
                    .map(delete)
                    .filter(StoreResult::failed)
                    .map(AbstractResult::getFailureDetail)
                    .forEach(errors::add);
            batchSize = batch.size();
        } while (batchSize == BATCH_SIZE);

        if (!errors.isEmpty()) {
            warn(participantContextId, type, String.join(", ", errors));
        }
    }

    private void warn(String participantContextId, String type, String detail) {
        monitor.warning("Removing the %s of deleted participant context '%s' failed, they must be deleted manually: %s"
                .formatted(type, participantContextId, detail));
    }
}
