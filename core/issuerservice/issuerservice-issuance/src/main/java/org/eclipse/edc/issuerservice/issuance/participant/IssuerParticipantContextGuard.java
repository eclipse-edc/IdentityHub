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

package org.eclipse.edc.issuerservice.issuance.participant;

import org.eclipse.edc.identityhub.spi.participantcontext.ParticipantContextGuard;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialUsage;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.issuerservice.spi.holder.store.HolderStore;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.store.CredentialDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.model.IssuanceProcessStates;
import org.eclipse.edc.issuerservice.spi.issuance.process.store.IssuanceProcessStore;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.transaction.spi.TransactionContext;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;

/**
 * Guards the participant contexts of issuers.
 * <p>
 * The data of an issuer, i.e. its holders, attestation definitions, credential definitions, issuance processes, records of
 * issued credentials and status list credentials, is deliberately <em>not</em> deleted when its participant context is
 * deleted: removing it is up to the client that manages the issuer, e.g. an orchestration, through the Issuer Admin API,
 * before it deletes the participant context. This guard makes sure that this does not go wrong unnoticed:
 * <ul>
 *     <li>A participant context cannot be deleted while it has issuance processes that are not in a terminal state.</li>
 *     <li>A participant context cannot be created if issuer data exists for its ID. That data was created before the
 *     participant context, or belongs to a participant context that had the same ID and was deleted, and the new
 *     participant context must not inherit it.</li>
 * </ul>
 */
public class IssuerParticipantContextGuard implements ParticipantContextGuard {
    private static final List<Integer> ONGOING_STATES = List.of(
            IssuanceProcessStates.SUBMITTED.code(),
            IssuanceProcessStates.APPROVED.code(),
            IssuanceProcessStates.DELIVERING.code(),
            IssuanceProcessStates.REJECTING.code());
    private static final List<String> ISSUER_CREDENTIAL_USAGES = List.of(
            CredentialUsage.IssuanceTracking.toString(),
            CredentialUsage.StatusList.toString());

    private final IssuanceProcessStore issuanceProcessStore;
    private final HolderStore holderStore;
    private final AttestationDefinitionStore attestationDefinitionStore;
    private final CredentialDefinitionStore credentialDefinitionStore;
    private final CredentialStore credentialStore;
    private final TransactionContext transactionContext;

    public IssuerParticipantContextGuard(IssuanceProcessStore issuanceProcessStore, HolderStore holderStore,
                                         AttestationDefinitionStore attestationDefinitionStore,
                                         CredentialDefinitionStore credentialDefinitionStore, CredentialStore credentialStore,
                                         TransactionContext transactionContext) {
        this.issuanceProcessStore = issuanceProcessStore;
        this.holderStore = holderStore;
        this.attestationDefinitionStore = attestationDefinitionStore;
        this.credentialDefinitionStore = credentialDefinitionStore;
        this.credentialStore = credentialStore;
        this.transactionContext = transactionContext;
    }

    @Override
    public ServiceResult<Void> canCreate(ParticipantManifest manifest) {
        var participantContextId = manifest.getParticipantContextId();
        var any = one(participantContextId).build();

        var checks = new LinkedHashMap<String, Supplier<ServiceResult<Boolean>>>();
        checks.put("issuance processes", () -> ServiceResult.success(hasIssuanceProcesses(any)));
        checks.put("holders", () -> exists(holderStore::query, any));
        checks.put("attestation definitions", () -> exists(attestationDefinitionStore::query, any));
        checks.put("credential definitions", () -> exists(credentialDefinitionStore::query, any));
        checks.put("issued credentials or status list credentials", () -> hasIssuerCredentials(participantContextId));

        return transactionContext.execute(() -> {
            for (var check : checks.entrySet()) {
                var result = check.getValue().get();
                if (result.failed()) {
                    return result.mapEmpty();
                }
                if (result.getContent()) {
                    return ServiceResult.conflict(("Cannot create participant context '%s': %s exist for this ID. They were created before " +
                            "the participant context, or left behind by a deleted one with the same ID, and a new participant context " +
                            "must not take them over. Use another ID.")
                            .formatted(participantContextId, check.getKey()));
                }
            }
            return ServiceResult.success();
        });
    }

    @Override
    public ServiceResult<Void> canDelete(IdentityHubParticipantContext participantContext) {
        var participantContextId = participantContext.getParticipantContextId();
        var ongoing = one(participantContextId).filter(new Criterion("state", "in", ONGOING_STATES)).build();

        return transactionContext.execute(() -> hasIssuanceProcesses(ongoing) ?
                ServiceResult.conflict("Cannot delete participant context '%s': it has ongoing issuance processes. Wait until they are completed."
                        .formatted(participantContextId)) :
                ServiceResult.success());
    }

    private boolean hasIssuanceProcesses(QuerySpec query) {
        try (var processes = issuanceProcessStore.query(query)) {
            return processes.findAny().isPresent();
        }
    }

    // one query per usage: the in-memory CredentialStore does not match an enum against a list of strings with "in"
    private ServiceResult<Boolean> hasIssuerCredentials(String participantContextId) {
        for (var usage : ISSUER_CREDENTIAL_USAGES) {
            var result = exists(credentialStore::query, one(participantContextId).filter(new Criterion("usage", "=", usage)).build());
            if (result.failed() || result.getContent()) {
                return result;
            }
        }
        return ServiceResult.success(false);
    }

    private <T> ServiceResult<Boolean> exists(Function<QuerySpec, StoreResult<Collection<T>>> query, QuerySpec querySpec) {
        return ServiceResult.from(query.apply(querySpec)).map(items -> !items.isEmpty());
    }

    private QuerySpec.Builder one(String participantContextId) {
        return queryByParticipantContextId(participantContextId).limit(1);
    }
}
