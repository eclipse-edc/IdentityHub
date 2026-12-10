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

import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.issuerservice.spi.holder.model.Holder;
import org.eclipse.edc.issuerservice.spi.holder.store.HolderStore;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.store.CredentialDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.model.AttestationDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.IssuanceProcess;
import org.eclipse.edc.issuerservice.spi.issuance.process.store.IssuanceProcessStore;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.ServiceFailure;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.transaction.spi.NoopTransactionContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IssuerParticipantContextGuardTest {
    private static final String PARTICIPANT_CONTEXT_ID = "test-issuer";
    private static final Criterion OWNED = new Criterion("participantContextId", "=", PARTICIPANT_CONTEXT_ID);

    private final IssuanceProcessStore issuanceProcessStore = mock();
    private final HolderStore holderStore = mock();
    private final AttestationDefinitionStore attestationDefinitionStore = mock();
    private final CredentialDefinitionStore credentialDefinitionStore = mock();
    private final CredentialStore credentialStore = mock();
    private final ParticipantManifest manifest = mock();
    private final IdentityHubParticipantContext participantContext = mock();
    private final IssuerParticipantContextGuard guard = new IssuerParticipantContextGuard(issuanceProcessStore, holderStore,
            attestationDefinitionStore, credentialDefinitionStore, credentialStore, new NoopTransactionContext());

    @BeforeEach
    void setUp() {
        when(manifest.getParticipantContextId()).thenReturn(PARTICIPANT_CONTEXT_ID);
        when(participantContext.getParticipantContextId()).thenReturn(PARTICIPANT_CONTEXT_ID);
        when(issuanceProcessStore.query(any())).thenAnswer(i -> Stream.empty());
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of()));
        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(List.of()));
        when(credentialDefinitionStore.query(any())).thenReturn(StoreResult.success(List.of()));
        when(credentialStore.query(any())).thenReturn(StoreResult.success(List.of()));
    }

    @Test
    void canCreate_whenNoIssuerDataExists_shouldSucceed() {
        assertThat(guard.canCreate(manifest)).isSucceeded();

        // only the data of that participant context counts, and only the credentials an issuer keeps
        assertThat(captureQuery(issuanceProcessStore).getFilterExpression()).containsExactly(OWNED);
        var holderQuery = ArgumentCaptor.forClass(QuerySpec.class);
        verify(holderStore).query(holderQuery.capture());
        assertThat(holderQuery.getValue().getFilterExpression()).containsExactly(OWNED);
        var credentialQuery = ArgumentCaptor.forClass(QuerySpec.class);
        verify(credentialStore, times(2)).query(credentialQuery.capture());
        assertThat(credentialQuery.getAllValues()).extracting(QuerySpec::getFilterExpression).containsExactly(
                List.of(OWNED, new Criterion("usage", "=", "IssuanceTracking")),
                List.of(OWNED, new Criterion("usage", "=", "StatusList")));
    }

    @Test
    void canCreate_whenIssuanceProcessesExist_shouldObject() {
        when(issuanceProcessStore.query(any())).thenAnswer(i -> Stream.of(mock(IssuanceProcess.class)));

        assertConflict("issuance processes");
    }

    @Test
    void canCreate_whenHoldersExist_shouldObject() {
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(mock(Holder.class))));

        assertConflict("holders");
    }

    @Test
    void canCreate_whenAttestationDefinitionsExist_shouldObject() {
        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(List.of(mock(AttestationDefinition.class))));

        assertConflict("attestation definitions");
    }

    @Test
    void canCreate_whenCredentialDefinitionsExist_shouldObject() {
        when(credentialDefinitionStore.query(any())).thenReturn(StoreResult.success(List.of(mock(CredentialDefinition.class))));

        assertConflict("credential definitions");
    }

    @Test
    void canCreate_whenIssuerCredentialsExist_shouldObject() {
        when(credentialStore.query(any())).thenReturn(StoreResult.success(List.of(mock(VerifiableCredentialResource.class))));

        assertConflict("issued credentials or status list credentials");
    }

    @Test
    void canCreate_whenStoreFails_shouldFail() {
        when(holderStore.query(any())).thenReturn(StoreResult.generalError("database down"));

        assertThat(guard.canCreate(manifest)).isFailed().detail().isEqualTo("database down");
    }

    @Test
    void canDelete_whenNoIssuanceProcessIsOngoing_shouldSucceed() {
        assertThat(guard.canDelete(participantContext)).isSucceeded();

        // processes in the terminal states DELIVERED (200) and ERRORED (300) do not keep the issuer from being deleted
        assertThat(captureQuery(issuanceProcessStore).getFilterExpression())
                .containsExactly(OWNED, new Criterion("state", "in", List.of(50, 100, 150, 250)));
        // other data does not either: it is up to the client to remove it
        verifyNoInteractions(holderStore, attestationDefinitionStore, credentialDefinitionStore, credentialStore);
    }

    @Test
    void canDelete_whenIssuanceProcessIsOngoing_shouldObject() {
        when(issuanceProcessStore.query(any())).thenAnswer(i -> Stream.of(mock(IssuanceProcess.class)));

        assertThat(guard.canDelete(participantContext)).isFailed()
                .satisfies(f -> assertThat(f.getReason()).isEqualTo(ServiceFailure.Reason.CONFLICT))
                .detail().contains(PARTICIPANT_CONTEXT_ID).contains("ongoing issuance processes");
    }

    private void assertConflict(String leftover) {
        assertThat(guard.canCreate(manifest)).isFailed()
                .satisfies(f -> assertThat(f.getReason()).isEqualTo(ServiceFailure.Reason.CONFLICT))
                .detail().contains(PARTICIPANT_CONTEXT_ID).contains(leftover + " exist for this ID");
    }

    private QuerySpec captureQuery(IssuanceProcessStore store) {
        var query = ArgumentCaptor.forClass(QuerySpec.class);
        verify(store).query(query.capture());
        return query.getValue();
    }
}
