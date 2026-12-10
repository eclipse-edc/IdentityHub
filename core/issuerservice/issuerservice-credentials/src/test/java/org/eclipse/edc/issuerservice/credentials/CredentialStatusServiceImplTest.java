/*
 *  Copyright (c) 2025 Cofinity-X
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Cofinity-X - initial API and implementation
 *       Metaform Systems Inc. - status list managers per status list type
 *       Metaform Systems Inc. - deleting credentials, taking status list credentials offline
 *
 */

package org.eclipse.edc.issuerservice.credentials;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialStatus;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialUsage;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VcStatus;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.issuerservice.credentials.statuslist.StatusListInfoFactoryRegistryImpl;
import org.eclipse.edc.issuerservice.credentials.statuslist.StatusListManagerRegistryImpl;
import org.eclipse.edc.issuerservice.credentials.statuslist.bitstring.BitstringStatusListFactory;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListCredentialEntry;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListCredentialPublisher;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListInfo;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListManager;
import org.eclipse.edc.json.JacksonTypeManager;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.token.spi.TokenGenerationService;
import org.eclipse.edc.transaction.spi.NoopTransactionContext;
import org.eclipse.edc.transaction.spi.TransactionContext.ResultTransactionBlock;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.text.ParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.edc.issuerservice.credentials.statuslist.TestData.EXAMPLE_CREDENTIAL;
import static org.eclipse.edc.issuerservice.credentials.statuslist.TestData.EXAMPLE_CREDENTIAL_JWT;
import static org.eclipse.edc.issuerservice.credentials.statuslist.TestData.EXAMPLE_REVOCATION_CREDENTIAL;
import static org.eclipse.edc.issuerservice.credentials.statuslist.TestData.EXAMPLE_REVOCATION_CREDENTIAL_JWT;
import static org.eclipse.edc.issuerservice.credentials.statuslist.TestData.EXAMPLE_REVOCATION_CREDENTIAL_JWT_WITH_STATUS_BIT_SET;
import static org.eclipse.edc.issuerservice.credentials.statuslist.TestData.EXAMPLE_REVOCATION_CREDENTIAL_WITH_STATUS_BIT_SET;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.eclipse.edc.spi.result.ServiceFailure.Reason.BAD_REQUEST;
import static org.eclipse.edc.spi.result.ServiceFailure.Reason.NOT_FOUND;
import static org.eclipse.edc.spi.result.StoreResult.notFound;
import static org.eclipse.edc.spi.result.StoreResult.success;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CredentialStatusServiceImplTest {

    public static final TypeReference<Map<String, Object>> MAP_REF = new TypeReference<>() {
    };
    private static final String REVOCATION_CREDENTIAL_ID = "https://example.com/credentials/status/3";
    private static final String CREDENTIAL_ID = "https://example.com/credentials/23894672394";
    private static final String OWNER_ID = "test-owner";
    private final ObjectMapper objectMapper = new JacksonTypeManager().getMapper().rebuild()
            .enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private final CredentialStore credentialStore = mock();
    private final BitstringStatusListFactory bitstringStatusListFactory = mock();
    private final TokenGenerationService tokenGenerationService = mock(TokenGenerationService.class);
    private final Monitor monitor = mock();
    private final TestStatusListInfo statusListInfo = spy(new TestStatusListInfo());
    private final StatusListManager statusListManager = mock();
    private final StatusListCredentialPublisher publisher = mock();
    private final StatusListInfoFactoryRegistryImpl statusListInfoFactoryRegistry = new StatusListInfoFactoryRegistryImpl();
    private final StatusListManagerRegistryImpl statusListManagerRegistry = new StatusListManagerRegistryImpl();
    private CredentialStatusServiceImpl revocationService;

    @BeforeEach
    void setUp() {
        when(statusListManager.renew(any())).thenAnswer(i -> ServiceResult.success(i.getArgument(0)));
        when(publisher.publish(any())).thenReturn(Result.success("http://example.com/statuslist"));
        statusListInfoFactoryRegistry.register("BitstringStatusListEntry", bitstringStatusListFactory);
        when(bitstringStatusListFactory.create(any())).thenReturn(ServiceResult.success(statusListInfo));
        statusListManagerRegistry.register("BitstringStatusListEntry", statusListManager);

        revocationService = new CredentialStatusServiceImpl(credentialStore, new NoopTransactionContext(),
                monitor, statusListInfoFactoryRegistry, statusListManagerRegistry, publisher);
    }

    @Nested
    class Revoke {

        @Test
        void revokeCredential() {
            var statusListCredential = createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""));
            when(statusListInfo.getStatus()).thenReturn(Result.success("any"));
            when(statusListInfo.statusListCredential()).thenReturn(statusListCredential);
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))));
            when(credentialStore.update(any())).thenReturn(success());

            var result = revocationService.revokeCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isSucceeded();
            // signing it again renews its validity, and extends a status list that is shorter than configured
            verify(statusListManager).renew(any());
            // published once it is stored, so that a publisher that pushes it elsewhere serves the revocation
            var inOrder = inOrder(credentialStore, publisher);
            inOrder.verify(credentialStore, times(2)).update(any());
            inOrder.verify(publisher).publish(statusListCredential);
        }

        @Test
        void revokeCredential_whenNoManagerForStatusListType_shouldFail() {
            var statusListCredential = createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""));
            when(statusListInfo.getStatus()).thenReturn(Result.success("any"));
            when(statusListInfo.statusListCredential()).thenReturn(statusListCredential);
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))));
            var statusService = new CredentialStatusServiceImpl(credentialStore, new NoopTransactionContext(), monitor,
                    statusListInfoFactoryRegistry, new StatusListManagerRegistryImpl(), publisher);

            var result = statusService.revokeCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed().detail().contains("BitstringStatusListEntry");
            verify(credentialStore, never()).update(any());
            verify(publisher, never()).publish(any());
        }

        @Test
        void revokeCredential_whenStatusListCannotBePublished_shouldRollBack() {
            var transactionContext = new TrackingTransactionContext();
            var statusService = new CredentialStatusServiceImpl(credentialStore, transactionContext, monitor,
                    statusListInfoFactoryRegistry, statusListManagerRegistry, publisher);
            when(statusListInfo.getStatus()).thenReturn(Result.success("any"));
            when(statusListInfo.statusListCredential()).thenReturn(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", "")));
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))));
            when(credentialStore.update(any())).thenReturn(success());
            when(publisher.publish(any())).thenReturn(Result.failure("publication target unavailable"));

            var result = statusService.revokeCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed().detail().contains("publication target unavailable");
            // otherwise the issuer would record the revocation, while the published status list does not show it
            assertThat(transactionContext.rolledBack()).isTrue();
        }

        @Test
        void revokeCredential_readsAndWritesStatusListWithinOneTransaction() {
            var transactionContext = new TrackingTransactionContext();
            var statusService = new CredentialStatusServiceImpl(credentialStore, transactionContext, monitor,
                    statusListInfoFactoryRegistry, statusListManagerRegistry, publisher);
            var transactionsOfCalls = new ArrayList<Integer>();
            when(bitstringStatusListFactory.create(any())).thenAnswer(i -> {
                transactionsOfCalls.add(transactionContext.currentTransaction());
                return ServiceResult.success(statusListInfo);
            });
            when(credentialStore.update(any())).thenAnswer(i -> {
                transactionsOfCalls.add(transactionContext.currentTransaction());
                return success();
            });
            when(statusListInfo.getStatus()).thenReturn(Result.success("any"));
            when(statusListInfo.statusListCredential()).thenReturn(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", "")));
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))));

            var result = statusService.revokeCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isSucceeded();
            // the status list credential stays locked from being read until its transaction completes, so it has to be
            // written back, together with the revoked credential, within that same transaction
            assertThat(transactionsOfCalls).containsExactly(1, 1, 1);
        }

        @Test
        void revokeCredential_whenStatusCannotBeRead_shouldFail() {
            when(statusListInfo.getStatus()).thenReturn(Result.failure("cannot decode the bitstring"));
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))));

            var result = revocationService.revokeCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed().detail().isEqualTo("cannot decode the bitstring");
            verify(statusListInfo, never()).setStatus(anyBoolean());
            verify(statusListManager, never()).renew(any());
            verify(credentialStore, never()).update(any());
        }

        @Test
        void revokeCredential_whenRevokedCredentialCannotBeWritten_shouldRollBack() {
            var transactionContext = new TrackingTransactionContext();
            var statusService = new CredentialStatusServiceImpl(credentialStore, transactionContext, monitor,
                    statusListInfoFactoryRegistry, statusListManagerRegistry, publisher);
            when(statusListInfo.getStatus()).thenReturn(Result.success("any"));
            when(statusListInfo.statusListCredential()).thenReturn(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", "")));
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))));
            when(credentialStore.update(any()))
                    .thenReturn(success())
                    .thenReturn(StoreResult.generalError("cannot write"));

            var result = statusService.revokeCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed().detail().isEqualTo("cannot write");
            // the status list credential has already been written at that point, and must not be committed on its own
            assertThat(transactionContext.rolledBack()).isTrue();
            verify(credentialStore, times(2)).update(any());
        }

        @Test
        void revokeCredential_whenStatusListCannotBeWritten_shouldRollBack() {
            var transactionContext = new TrackingTransactionContext();
            var statusService = new CredentialStatusServiceImpl(credentialStore, transactionContext, monitor,
                    statusListInfoFactoryRegistry, statusListManagerRegistry, publisher);
            when(statusListInfo.getStatus()).thenReturn(Result.success("any"));
            when(statusListInfo.statusListCredential()).thenReturn(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", "")));
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))));
            when(credentialStore.update(any())).thenReturn(StoreResult.notFound("no status list"));

            var result = statusService.revokeCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed().detail().isEqualTo("no status list");
            assertThat(result.getFailure().getReason()).isEqualTo(NOT_FOUND);
            assertThat(transactionContext.rolledBack()).isTrue();
            // the revoked credential is not written once its status could not be recorded in the status list
            verify(credentialStore).update(any());
        }

        @Test
        void revokeCredential_credentialNotFound() {
            when(credentialStore.findById(eq(OWNER_ID), eq(REVOCATION_CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_REVOCATION_CREDENTIAL, EXAMPLE_REVOCATION_CREDENTIAL_JWT.replace("\n", ""))));
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(notFound("foo"));
            when(credentialStore.update(any())).thenReturn(success());

            var result = revocationService.revokeCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed().detail().isEqualTo("foo");
            assertThat(result.getFailure().getReason()).isEqualTo(NOT_FOUND);
            verifyNoInteractions(tokenGenerationService);
            verify(credentialStore, never()).update(any());
        }

        @Test
        void revokeCredential_whenAlreadyRevoked() {
            when(credentialStore.findById(eq(OWNER_ID), eq(REVOCATION_CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_REVOCATION_CREDENTIAL_WITH_STATUS_BIT_SET, EXAMPLE_REVOCATION_CREDENTIAL_JWT_WITH_STATUS_BIT_SET.replace("\n", ""))));
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))));
            when(credentialStore.update(any())).thenReturn(success());

            var result = revocationService.revokeCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isSucceeded();
            verifyNoInteractions(tokenGenerationService);
            verify(credentialStore, never()).update(any());
            verify(monitor).info(eq("Revocation not necessary, credential is already revoked."));
        }

        @Test
        void revokeCredential_noCredentialStatus() throws JacksonException, ParseException {
            when(credentialStore.findById(eq(OWNER_ID), eq(REVOCATION_CREDENTIAL_ID)))
                    .thenReturn(success(createCredential(EXAMPLE_REVOCATION_CREDENTIAL, EXAMPLE_REVOCATION_CREDENTIAL_JWT.replace("\n", ""))));

            var claims = objectMapper.readValue(EXAMPLE_CREDENTIAL, MAP_REF);
            claims.remove("credentialStatus");
            var jwt = sign(claims);

            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID)))
                    .thenReturn(success(createCredential(objectMapper.writeValueAsString(jwt.getJWTClaimsSet().getClaims()), jwt.serialize())));

            var result = revocationService.revokeCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed();
            assertThat(result.getFailure().getReason()).isEqualTo(BAD_REQUEST);
            verifyNoInteractions(tokenGenerationService);
            verify(credentialStore, never()).update(any());
        }

        @Test
        void revokeCredential_noRevocationCredentialFound() {
            when(bitstringStatusListFactory.create(any())).thenReturn(ServiceResult.notFound("foo"));
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))));
            when(credentialStore.update(any())).thenReturn(success());

            var result = revocationService.revokeCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed().detail().isEqualTo("foo");
            assertThat(result.getFailure().getReason()).isEqualTo(NOT_FOUND);

            verifyNoInteractions(tokenGenerationService);
            verify(credentialStore, never()).update(any());
        }

    }

    @Nested
    class AddCredential {

        private static final String PARTICIPANT_CONTEXT_ID = "test-participant";
        private static final String STATUS_LIST_TYPE = "BitstringStatusListEntry";
        private final StatusListManager statusListManager = mock();
        private final StatusListManager otherStatusListManager = mock();
        private final TrackingTransactionContext transactionContext = new TrackingTransactionContext();
        private final StatusListCredentialEntry entry = mock();
        private final CredentialStatus credentialStatus = new CredentialStatus("status-id", "BitstringStatusListEntry", Map.of("statusListIndex", 42));
        private CredentialStatusServiceImpl statusService;

        @BeforeEach
        void setUp() {
            var managers = new StatusListManagerRegistryImpl();
            managers.register(STATUS_LIST_TYPE, statusListManager);
            managers.register("StatusList2021Entry", otherStatusListManager);
            statusService = new CredentialStatusServiceImpl(credentialStore, transactionContext, monitor,
                    new StatusListInfoFactoryRegistryImpl(), managers, publisher);
            when(entry.createCredentialStatus()).thenReturn(credentialStatus);
        }

        @Test
        void addCredential_reservesIndexWithinOneTransaction() {
            var transactionsOfCalls = new ArrayList<Integer>();
            when(statusListManager.getActiveCredential(PARTICIPANT_CONTEXT_ID)).thenAnswer(i -> {
                transactionsOfCalls.add(transactionContext.currentTransaction());
                return ServiceResult.success(entry);
            });
            when(statusListManager.incrementIndex(entry)).thenAnswer(i -> {
                transactionsOfCalls.add(transactionContext.currentTransaction());
                return ServiceResult.success();
            });

            var result = statusService.addCredential(PARTICIPANT_CONTEXT_ID, holderCredential(), STATUS_LIST_TYPE);

            assertThat(result).isSucceeded()
                    .satisfies(credential -> assertThat(credential.getCredentialStatus()).contains(credentialStatus));
            // the index must be read and incremented while the status list credential stays locked, i.e. in one and the
            // same transaction
            assertThat(transactionsOfCalls).containsExactly(1, 1);
        }

        @Test
        void addCredential_whenNoActiveCredential_shouldFail() {
            when(statusListManager.getActiveCredential(PARTICIPANT_CONTEXT_ID)).thenReturn(ServiceResult.notFound("no status list"));

            var result = statusService.addCredential(PARTICIPANT_CONTEXT_ID, holderCredential(), STATUS_LIST_TYPE);

            assertThat(result).isFailed().detail().isEqualTo("no status list");
            verify(statusListManager, never()).incrementIndex(any());
        }

        @Test
        void addCredential_whenIncrementFails_shouldFail() {
            when(statusListManager.getActiveCredential(PARTICIPANT_CONTEXT_ID)).thenReturn(ServiceResult.success(entry));
            when(statusListManager.incrementIndex(entry)).thenReturn(ServiceResult.unexpected("update failed"));

            var result = statusService.addCredential(PARTICIPANT_CONTEXT_ID, holderCredential(), STATUS_LIST_TYPE);

            assertThat(result).isFailed().detail().isEqualTo("update failed");
        }

        @Test
        void addCredential_shouldUseManagerOfStatusListType() {
            when(otherStatusListManager.getActiveCredential(PARTICIPANT_CONTEXT_ID)).thenReturn(ServiceResult.success(entry));
            when(otherStatusListManager.incrementIndex(entry)).thenReturn(ServiceResult.success());

            var result = statusService.addCredential(PARTICIPANT_CONTEXT_ID, holderCredential(), "StatusList2021Entry");

            assertThat(result).isSucceeded();
            verifyNoInteractions(statusListManager);
        }

        @Test
        void addCredential_whenNoManagerForStatusListType_shouldFail() {
            var result = statusService.addCredential(PARTICIPANT_CONTEXT_ID, holderCredential(), "CustomStatusListEntry");

            assertThat(result).isFailed().detail().contains("CustomStatusListEntry");
            verifyNoInteractions(statusListManager, otherStatusListManager);
        }

        private VerifiableCredential holderCredential() {
            return createCredential(EXAMPLE_CREDENTIAL, null).getVerifiableCredential().credential();
        }
    }

    @Nested
    class Delete {
        @BeforeEach
        void setUp() {
            when(credentialStore.update(any())).thenReturn(success());
            when(credentialStore.deleteById(any(), any())).thenReturn(success());
            when(publisher.unpublish(any())).thenReturn(Result.success());
        }

        @Test
        void deleteCredential_whenIssuedCredential_shouldFail() {
            var credential = createCredentialBuilder(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))
                    .usage(CredentialUsage.IssuanceTracking)
                    .build();
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(credential));

            var result = revocationService.deleteCredential(OWNER_ID, CREDENTIAL_ID);

            // only status list credentials can be deleted, not the issuer's records of issued credentials
            assertThat(result).isFailed().detail().contains(CREDENTIAL_ID).contains("IssuanceTracking");
            assertThat(result.getFailure().getReason()).isEqualTo(BAD_REQUEST);
            verify(credentialStore, never()).deleteById(any(), any());
            verify(credentialStore, never()).update(any());
            verifyNoInteractions(publisher);
        }

        @Test
        void deleteCredential_whenStatusListCredential_shouldTakeItOfflineFirst() {
            var statusListCredential = publishedStatusListCredential();
            when(credentialStore.findById(eq(OWNER_ID), eq(REVOCATION_CREDENTIAL_ID))).thenReturn(success(statusListCredential));

            assertThat(revocationService.deleteCredential(OWNER_ID, REVOCATION_CREDENTIAL_ID)).isSucceeded();

            var inOrder = inOrder(credentialStore, publisher);
            inOrder.verify(credentialStore).update(argThat(updated -> Boolean.FALSE.equals(updated.getMetadata().get("published"))));
            inOrder.verify(publisher).unpublish(statusListCredential);
            inOrder.verify(credentialStore).deleteById(OWNER_ID, REVOCATION_CREDENTIAL_ID);
        }

        @Test
        void deleteCredential_whenStatusListCannotBeUnpublished_shouldNotDelete() {
            when(credentialStore.findById(eq(OWNER_ID), eq(REVOCATION_CREDENTIAL_ID))).thenReturn(success(publishedStatusListCredential()));
            when(publisher.unpublish(any())).thenReturn(Result.failure("publisher down"));

            assertThat(revocationService.deleteCredential(OWNER_ID, REVOCATION_CREDENTIAL_ID)).isFailed()
                    .detail().contains("publisher down");

            verify(credentialStore, never()).deleteById(any(), any());
        }

        @Test
        void deleteCredential_whenHolderCredential_shouldFail() {
            var credential = createCredentialBuilder(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))
                    .usage(CredentialUsage.Holder)
                    .build();
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(credential));

            var result = revocationService.deleteCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed().detail().contains(CREDENTIAL_ID).contains("Holder");
            assertThat(result.getFailure().getReason()).isEqualTo(BAD_REQUEST);
            verify(credentialStore, never()).deleteById(any(), any());
            verify(credentialStore, never()).update(any());
            verifyNoInteractions(publisher);
        }

        @Test
        void deleteCredential_whenNotFound_shouldFail() {
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(notFound("foo"));

            var result = revocationService.deleteCredential(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed().detail().isEqualTo("foo");
            assertThat(result.getFailure().getReason()).isEqualTo(NOT_FOUND);
            verify(credentialStore, never()).deleteById(any(), any());
        }
    }

    @Nested
    class UnpublishStatusListCredentials {
        @BeforeEach
        void setUp() {
            when(credentialStore.update(any())).thenReturn(success());
            when(publisher.unpublish(any())).thenReturn(Result.success());
        }

        @Test
        void shouldUnpublishAllPublishedStatusListCredentialsOfParticipantContext() {
            var first = publishedStatusListCredential();
            var second = publishedStatusListCredential();
            when(credentialStore.query(any())).thenReturn(success(List.of(first, second)));

            assertThat(revocationService.unpublishStatusListCredentials(OWNER_ID)).isSucceeded();

            var query = ArgumentCaptor.forClass(QuerySpec.class);
            verify(credentialStore).query(query.capture());
            assertThat(query.getValue().getFilterExpression()).containsExactly(
                    new Criterion("participantContextId", "=", OWNER_ID),
                    new Criterion("usage", "=", "StatusList"),
                    new Criterion("metadata.published", "=", true));
            verify(credentialStore, times(2)).update(argThat(updated -> Boolean.FALSE.equals(updated.getMetadata().get("published"))));
            verify(publisher).unpublish(first);
            verify(publisher).unpublish(second);
            // they are kept: removing them is up to the client
            verify(credentialStore, never()).deleteById(any(), any());
        }

        @Test
        void shouldReadNextPage_whenPageIsFull() {
            var fullPage = Stream.generate(() -> publishedStatusListCredential()).limit(100).toList();
            when(credentialStore.query(any()))
                    .thenReturn(success(fullPage))
                    .thenReturn(success(List.of(publishedStatusListCredential())));

            assertThat(revocationService.unpublishStatusListCredentials(OWNER_ID)).isSucceeded();

            verify(credentialStore, times(2)).query(any());
            verify(credentialStore, times(101)).update(any());
        }

        @Test
        void shouldSucceed_whenNoStatusListCredentialIsPublished() {
            when(credentialStore.query(any())).thenReturn(success(List.of()));

            assertThat(revocationService.unpublishStatusListCredentials(OWNER_ID)).isSucceeded();

            verifyNoInteractions(publisher);
        }

        @Test
        void shouldFail_whenPublisherFails() {
            when(credentialStore.query(any())).thenReturn(success(List.of(publishedStatusListCredential())));
            when(publisher.unpublish(any())).thenReturn(Result.failure("publisher down"));

            assertThat(revocationService.unpublishStatusListCredentials(OWNER_ID)).isFailed()
                    .detail().contains("publisher down");
        }

        @Test
        void shouldFail_whenStatusListCannotBeWritten() {
            when(credentialStore.query(any())).thenReturn(success(List.of(publishedStatusListCredential())));
            when(credentialStore.update(any())).thenReturn(StoreResult.generalError("database down"));

            assertThat(revocationService.unpublishStatusListCredentials(OWNER_ID)).isFailed()
                    .detail().contains("database down");
            verifyNoInteractions(publisher);
        }

        @Test
        void shouldFail_whenQueryFails() {
            when(credentialStore.query(any())).thenReturn(StoreResult.generalError("database down"));

            assertThat(revocationService.unpublishStatusListCredentials(OWNER_ID)).isFailed()
                    .detail().contains("database down");
        }
    }

    @Nested
    class Suspend {
        @Test
        void suspend() {
            assertThatThrownBy(() -> revocationService.suspendCredential(OWNER_ID, CREDENTIAL_ID, null))
                    .isInstanceOf(UnsupportedOperationException.class);
        }
    }

    @Nested
    class Resume {
        @Test
        void resume() {
            assertThatThrownBy(() -> revocationService.resumeCredential(OWNER_ID, CREDENTIAL_ID, null))
                    .isInstanceOf(UnsupportedOperationException.class);
        }
    }

    @Nested
    class GetCredentialStatus {
        @Test
        void getCredentialStatus() {
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID)))
                    .thenReturn(success(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))));

            var result = revocationService.getCredentialStatus(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isSucceeded().isEqualTo("revocation");
            verifyNoInteractions(tokenGenerationService);
        }

        @Test
        void getCredentialStatus_credentialNotFound() {
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(notFound("foo"));

            var result = revocationService.getCredentialStatus(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed().detail().isEqualTo("foo");
            assertThat(result.getFailure().getReason()).isEqualTo(NOT_FOUND);
            verifyNoInteractions(tokenGenerationService);
        }

        @Test
        void getCredentialStatus_noRevocationCredentialFound() {
            when(bitstringStatusListFactory.create(any())).thenReturn(ServiceResult.notFound("foo"));
            when(credentialStore.findById(eq(OWNER_ID), eq(CREDENTIAL_ID))).thenReturn(success(createCredential(EXAMPLE_CREDENTIAL, EXAMPLE_CREDENTIAL_JWT.replace("\n", ""))));

            var result = revocationService.getCredentialStatus(OWNER_ID, CREDENTIAL_ID);

            assertThat(result).isFailed().detail().isEqualTo("foo");
            assertThat(result.getFailure().getReason()).isEqualTo(NOT_FOUND);
            verifyNoInteractions(tokenGenerationService);
        }

    }

    private SignedJWT sign(Map<String, Object> claims) {
        var jwsHeader = new JWSHeader(JWSAlgorithm.ES256);
        var claimsSet = new JWTClaimsSet.Builder();
        claims.forEach(claimsSet::claim);
        var signedJwt = new SignedJWT(jwsHeader, claimsSet.build());
        try {
            var signingKey = new ECKeyGenerator(Curve.P_256).generate();
            signedJwt.sign(new ECDSASigner(signingKey));
            return signedJwt;
        } catch (JOSEException e) {
            throw new RuntimeException(e);
        }
    }

    private VerifiableCredentialResource publishedStatusListCredential() {
        return createCredentialBuilder(EXAMPLE_REVOCATION_CREDENTIAL, EXAMPLE_REVOCATION_CREDENTIAL_JWT.replace("\n", ""))
                .metadata(new HashMap<>(Map.of("published", true, "publicUrl", REVOCATION_CREDENTIAL_ID)))
                .build();
    }

    private VerifiableCredentialResource createCredential(String credentialJson, @Nullable String rawVc) {
        return createCredentialBuilder(credentialJson, rawVc)
                .build();
    }

    private VerifiableCredentialResource.Builder createCredentialBuilder(String credentialJson, @Nullable String rawVc) {
        try {
            var credential = objectMapper.readValue(credentialJson, VerifiableCredential.class);
            return VerifiableCredentialResource.Builder.newStatusList()
                    .participantContextId("test-participant")
                    .state(VcStatus.ISSUED)
                    .credential(new VerifiableCredentialContainer(rawVc, CredentialFormat.VC1_0_JWT, credential))
                    .issuerId(credential.getIssuer().id())
                    .holderId("did:web:testholder");
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Numbers the transactions it runs, so that a test can tell whether two calls happened within the same one, and
     * records whether one was rolled back, i.e. whether its block threw an exception.
     */
    private static class TrackingTransactionContext extends NoopTransactionContext {
        private int transactions;
        private int depth;
        private boolean rolledBack;

        @Override
        public <T> T execute(ResultTransactionBlock<T> block) {
            if (depth++ == 0) {
                transactions++;
            }
            try {
                return super.execute(block);
            } catch (RuntimeException e) {
                rolledBack = true;
                throw e;
            } finally {
                depth--;
            }
        }

        boolean rolledBack() {
            return rolledBack;
        }

        /**
         * The number of the transaction in progress, or 0 if there is none.
         */
        int currentTransaction() {
            return depth > 0 ? transactions : 0;
        }
    }

    private static class TestStatusListInfo implements StatusListInfo {

        @Override
        public Result<String> getStatus() {
            return Result.success("revocation");
        }

        @Override
        public Result<Void> setStatus(boolean status) {
            return Result.success();
        }

        @Override
        public VerifiableCredentialResource statusListCredential() {
            return null;
        }
    }

}
