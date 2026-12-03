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

package org.eclipse.edc.identityhub.core.services.query;

import org.eclipse.edc.iam.decentralizedclaims.spi.model.PresentationQueryMessage;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialStatus;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialSubject;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.DataModelVersion;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.Issuer;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.RevocationServiceRegistry;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.presentationdefinition.PresentationDefinition;
import org.eclipse.edc.identityhub.defaults.DiscriminatorMappingRegistryImpl;
import org.eclipse.edc.identityhub.defaults.EdcScopeToCriterionTransformer;
import org.eclipse.edc.identityhub.spi.transformation.ScopeToCriterionTransformer;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VcStatus;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.resolution.QueryFailure;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.StoreResult;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource.METADATA_SUPERSEDED_BY;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.eclipse.edc.spi.result.StoreResult.success;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CredentialQueryResolverImplTest {

    public static final String TEST_PARTICIPANT_CONTEXT_ID = "test-participant";
    private final CredentialStore storeMock = mock();
    private final RevocationServiceRegistry revocationServiceRegistry = mock();
    private final Monitor monitor = mock();
    private final CredentialQueryResolverImpl resolver = new CredentialQueryResolverImpl(storeMock, new EdcScopeToCriterionTransformer(new DiscriminatorMappingRegistryImpl()), revocationServiceRegistry, monitor, Clock.systemUTC());

    @BeforeEach
    void setUp() {
        when(revocationServiceRegistry.checkValidity(any())).thenReturn(Result.success());
    }

    @Test
    void query_noResult() {
        when(storeMock.query(any())).thenAnswer(i -> success(List.of()));
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:AnotherCredential:read"));
        assertThat(res).isSucceeded();
        assertThat(res.getContent()).isEmpty();
    }

    @Test
    void query_shouldQueryAllMatchingCredentials() {
        when(storeMock.query(any())).thenAnswer(i -> success(List.of()));

        resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));

        // a presentation contains all matching credentials, not just the first page of the default size
        verify(storeMock, atLeastOnce()).query(argThat(query -> query.getLimit() == Integer.MAX_VALUE));
    }

    @Test
    void query_shouldExcludeCredentialsInErrorState() {
        when(storeMock.query(any())).thenAnswer(i -> success(List.of()));

        resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));

        verify(storeMock, atLeastOnce()).query(argThat(query -> query.getFilterExpression().stream()
                .anyMatch(c -> c.getOperandLeft().equals("state") && c.getOperator().equals("!=") && c.getOperandRight().equals(VcStatus.ERROR.code()))));
    }

    @Test
    void query_invalidAccessTokenScope_shouldReturnEmpty() {
        when(storeMock.query(any())).thenReturn(success(Collections.emptyList()));
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("foobar"));
        assertThat(res).isFailed();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.INVALID_SCOPE);
        assertThat(res.getFailureDetail()).contains("Scope string cannot be converted: Scope string has invalid format.");
    }

    @Test
    void query_noQueryScope_shouldReturnFailure() {
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery(/*empty scopes*/), List.of("org.eclipse.dspace.dcp.vc.type:AnotherCredential:read"));

        assertThat(res).isFailed();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.INVALID_SCOPE);
        assertThat(res.getFailureDetail()).contains("The query does not request any scopes.");
        verifyNoInteractions(storeMock);
    }

    @Test
    void query_noQueryScope_noAccessTokenScope_shouldReturnFailure() {
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery(/*empty scopes*/), List.of());

        assertThat(res).isFailed();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.INVALID_SCOPE);
        verifyNoInteractions(storeMock);
    }

    @Test
    void query_noQueryScope_invalidAccessTokenScope_shouldReturnFailure() {
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery(/*empty scopes*/), List.of("foobar"));

        assertThat(res).isFailed();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.INVALID_SCOPE);
        assertThat(res.getFailureDetail()).contains("The query does not request any scopes.");
        verifyNoInteractions(storeMock);
    }

    @Test
    void query_noAccessTokenScope_withQueryScope_shouldReturnFailure() {
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery("org.eclipse.dspace.dcp.vc.type:AnotherCredential:read"), List.of());

        assertThat(res).isFailed();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.UNAUTHORIZED_SCOPE);
        assertThat(res.getFailureDetail()).contains("Permission was not granted on any credentials");
        // the query is rejected without looking up any credentials
        verifyNoInteractions(storeMock);
    }

    @Test
    void query_accessTokenScopeStringInvalid_shouldReturnFailure() {
        when(storeMock.query(any())).thenReturn(success(Collections.emptyList()));
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("invalid"), List.of("org.eclipse.dspace.dcp.vc.type:AnotherCredential:read"));
        assertThat(res.failed()).isTrue();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.INVALID_SCOPE);
        assertThat(res.getFailureDetail()).contains("Scope string has invalid format.");
    }

    @Test
    void query_scopeStringHasWrongOperator_shouldReturnFailure() {
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:write"), List.of("ignored"));
        assertThat(res.failed()).isTrue();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.INVALID_SCOPE);
        assertThat(res.getFailureDetail()).contains("Scope string cannot be converted: Scope string has invalid format.");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "org.eclipse.dspace.dcp.vc.type::read",
            "org.eclipse.dspace.dcp.vc.type:#:read",
            "org.eclipse.dspace.dcp.vc.type:https://www.w3.org/2018/credentials/v1#:read",
    })
    void query_requestedScopeWithoutType_shouldReturnFailure(String scope) {
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery(scope), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));

        assertThat(res).isFailed();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.INVALID_SCOPE);
        assertThat(res.getFailureDetail()).contains("no credential type given");
        verifyNoInteractions(storeMock);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "org.eclipse.dspace.dcp.vc.type::read",
            "org.eclipse.dspace.dcp.vc.type:#:read",
            "org.eclipse.dspace.dcp.vc.type:https://www.w3.org/2018/credentials/v1#:read",
    })
    void query_accessTokenScopeWithoutType_shouldReturnFailure(String scope) {
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of(scope));

        assertThat(res).isFailed();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.INVALID_SCOPE);
        assertThat(res.getFailureDetail()).contains("no credential type given");
        verifyNoInteractions(storeMock);
    }

    @Test
    void query_accessTokenScopeWithoutType_noQueryScope_shouldReturnFailure() {
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery(/*empty scopes*/), List.of("org.eclipse.dspace.dcp.vc.type:#:read"));

        assertThat(res).isFailed();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.INVALID_SCOPE);
        verifyNoInteractions(storeMock);
    }

    // a custom transformer may return no criteria for a scope, which must not turn into a query for all credentials
    @Test
    void query_requestedScopeTransformedToNoCriteria_shouldReturnFailure() {
        ScopeToCriterionTransformer transformer = mock();
        when(transformer.transformScope(TEST_PARTICIPANT_CONTEXT_ID, "allowed")).thenReturn(Result.success(List.of(new Criterion("verifiableCredential.credential.type", "contains", "TestCredential"))));
        when(transformer.transformScope(TEST_PARTICIPANT_CONTEXT_ID, "unrestricted")).thenReturn(Result.success(List.of()));
        var resolver = new CredentialQueryResolverImpl(storeMock, transformer, revocationServiceRegistry, monitor, Clock.systemUTC());

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery("unrestricted"), List.of("allowed"));

        assertThat(res).isFailed();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.INVALID_SCOPE);
        assertThat(res.getFailureDetail()).contains("Scope 'unrestricted' does not restrict the credentials it selects.");
        verifyNoInteractions(storeMock);
    }

    @Test
    void query_accessTokenScopeTransformedToNoCriteria_shouldReturnFailure() {
        ScopeToCriterionTransformer transformer = mock();
        when(transformer.transformScope(TEST_PARTICIPANT_CONTEXT_ID, "unrestricted")).thenReturn(Result.success(List.of()));
        var resolver = new CredentialQueryResolverImpl(storeMock, transformer, revocationServiceRegistry, monitor, Clock.systemUTC());

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery("unrestricted"), List.of("unrestricted"));

        assertThat(res).isFailed();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.INVALID_SCOPE);
        assertThat(res.getFailureDetail()).contains("Scope 'unrestricted' does not restrict the credentials it selects.");
        verifyNoInteractions(storeMock);
    }

    @Test
    void query_scopeStringWithFullyQualifiedCredentialType() {
        var cred = createCredential("TestCredential").context("https://example.com/contexts/v1").build();
        var resource = createCredentialResource(cred).build();
        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:https://example.com/contexts/v1#TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));
        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(resource.getVerifiableCredential());
    }

    @Test
    void query_singleScopeString() {
        var credential = createCredentialResource("TestCredential");
        when(storeMock.query(any())).thenAnswer(i -> success(List.of(credential)));
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));
        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(credential.getVerifiableCredential());
    }

    @Test
    void query_verifyDifferentObjects() {
        var credential1 = createCredentialResource(createCredential("TestCredential").build()).id("id1").build();
        var credential2 = createCredentialResource(createCredential("TestCredential").build()).id("id1").build();

        when(storeMock.query(any()))
                .thenReturn(success(List.of(credential1)))
                .thenReturn(success(List.of(credential2)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:all"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).usingRecursiveFieldByFieldElementComparator().containsExactly(credential2.getVerifiableCredential());
    }

    @Test
    void query_whenParticipantIdMismatch_expectEmptyResult() {
        when(storeMock.query(any())).thenAnswer(i -> success(List.of()));

        var res = resolver.query("another_participant_context_id",
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));
        assertThat(res).isSucceeded();
        assertThat(res.getContent()).isEmpty();
    }

    @Test
    void query_multipleScopeStrings() {
        var credential1 = createCredentialResource("TestCredential");
        var credential2 = createCredentialResource("AnotherCredential");
        var mapping = Map.of("TestCredential", credential1, "AnotherCredential", credential2);

        when(storeMock.query(any())).thenAnswer(i -> {
            QuerySpec querySpec = i.getArgument(0);
            return success(List.of(mapping.get(querySpec.getFilterExpression().get(0).getOperandRight().toString())));
        });

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read",
                        "org.eclipse.dspace.dcp.vc.type:AnotherCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read", "org.eclipse.dspace.dcp.vc.type:AnotherCredential:read"));
        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactlyInAnyOrder(credential1.getVerifiableCredential(), credential2.getVerifiableCredential());
    }

    @Test
    void query_presentationDefinition_unsupported() {
        var q = PresentationQueryMessage.Builder.newinstance().presentationDefinition(PresentationDefinition.Builder.newInstance().id("test-pd").build()).build();
        assertThatThrownBy(() -> resolver.query(TEST_PARTICIPANT_CONTEXT_ID, q, List.of("org.eclipse.dspace.dcp.vc.type:SomeCredential:read")))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("Querying with a DIF Presentation Exchange definition is not yet supported.");
    }

    @Test
    void query_requestsTooManyCredentials_shouldReturnFailure() {
        var credential1 = createCredentialResource("TestCredential_1");
        var credential2 = createCredentialResource("TestCredential_2");
        var credential3 = createCredentialResource("TestCredential_3");
        when(storeMock.query(argThat(q -> q != null && q.getFilterExpression().stream().anyMatch(c -> c.getOperandRight().toString().contains("TestCredential_1")))))
                .thenReturn(success(List.of(credential1)));

        when(storeMock.query(argThat(q -> q != null && q.getFilterExpression().stream().anyMatch(c -> c.getOperandRight().toString().contains("TestCredential_2")))))
                .thenReturn(success(List.of(credential2)));

        when(storeMock.query(argThat(q -> q != null && q.getFilterExpression().stream().anyMatch(c -> c.getOperandRight().toString().contains("TestCredential_3")))))
                .thenReturn(success(List.of(credential3)));


        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential_1:read", "org.eclipse.dspace.dcp.vc.type:TestCredential_2:read", "org.eclipse.dspace.dcp.vc.type:TestCredential_3:read"),
                List.of("org.eclipse.dspace.dcp.vc.type:TestCredential_1:read", "org.eclipse.dspace.dcp.vc.type:TestCredential_2:read"));

        assertThat(res).isSucceeded();
        var credentials = res.getContent().toList();
        assertThat(credentials).hasSize(2)
                .containsExactlyInAnyOrder(credential1.getVerifiableCredential(), credential2.getVerifiableCredential());
    }

    @Test
    void query_moreCredentialsAllowed_shouldReturnOnlyRequested() {
        var credential1 = createCredentialResource("TestCredential");
        when(storeMock.query(any())).thenAnswer(i -> success(List.of(credential1)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read", "org.eclipse.dspace.dcp.vc.type:AnotherCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsOnly(credential1.getVerifiableCredential());
    }

    @Test
    void query_exactMatchAllowedAndRequestedCredentials() {
        var credential1 = createCredentialResource("TestCredential");
        when(storeMock.query(any())).thenAnswer(i -> success(List.of(credential1)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsOnly(credential1.getVerifiableCredential());
    }

    @Test
    void query_requestedCredentialNotAllowed() {
        var credential1 = createCredentialResource("TestCredential");
        var credential2 = createCredentialResource("AnotherCredential");
        when(storeMock.query(any())).thenAnswer(i -> success(List.of(credential1)))
                .thenAnswer(i -> success(List.of(credential2)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:AnotherCredential:read"));

        assertThat(res).isSucceeded().satisfies(creds -> assertThat(creds).isEmpty());
    }

    @Test
    void query_sameSizeDifferentScope() {
        var credential1 = createCredentialResource("TestCredential");
        var credential2 = createCredentialResource("AnotherCredential");
        var credential3 = createCredentialResource("FooCredential");
        var credential4 = createCredentialResource("BarCredential");
        when(storeMock.query(any()))
                .thenReturn(success(List.of(credential1)))
                .thenReturn(success(List.of(credential2)))
                .thenReturn(success(List.of(credential3)))
                .thenReturn(success(List.of(credential4)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read", "org.eclipse.dspace.dcp.vc.type:AnotherCredential:read"),
                List.of("org.eclipse.dspace.dcp.vc.type:FooCredential:read", "org.eclipse.dspace.dcp.vc.type:BarCredential:read"));

        assertThat(res).isSucceeded()
                .satisfies(creds -> assertThat(creds).isEmpty());
    }

    @Test
    void query_storeReturnsFailure() {
        var credential1 = createCredentialResource("TestCredential");
        when(storeMock.query(any())).thenReturn(StoreResult.notFound("test-failure"));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:AnotherCredential:read"));

        assertThat(res.failed()).isTrue();
        assertThat(res.reason()).isEqualTo(QueryFailure.Reason.STORAGE_FAILURE);
        assertThat(res.getFailureDetail()).isEqualTo("test-failure");
    }

    @Test
    void query_whenExpiredCredential_doesNotInclude() {
        var credential = createCredential("TestCredential")
                .expirationDate(Instant.now().minus(1, ChronoUnit.HOURS))
                .build();
        var resource = createCredentialResource(credential).build();

        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).isEmpty();
        verify(monitor).warning(eq("Credential '%s' is expired.".formatted(credential.getId())));
    }

    @Test
    void query_whenExpiredAccordingToClock_doesNotInclude() {
        var clock = Clock.fixed(Instant.now().plus(1, ChronoUnit.DAYS), ZoneOffset.UTC);
        var resolverWithClock = new CredentialQueryResolverImpl(storeMock, new EdcScopeToCriterionTransformer(new DiscriminatorMappingRegistryImpl()), revocationServiceRegistry, monitor, clock);
        var credential = createCredential("TestCredential")
                .expirationDate(Instant.now().plus(1, ChronoUnit.HOURS))
                .build();
        var resource = createCredentialResource(credential).build();

        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));
        var res = resolverWithClock.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).isEmpty();
        verify(monitor).warning(eq("Credential '%s' is expired.".formatted(credential.getId())));
    }

    @Test
    void query_whenNotYetValidCredential_doesNotInclude() {
        var credential = createCredential("TestCredential")
                .issuanceDate(Instant.now().plus(1, ChronoUnit.HOURS))
                .build();
        var resource = createCredentialResource(credential).build();

        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).isEmpty();
        verify(monitor).warning(eq("Credential '%s' is not yet valid.".formatted(credential.getId())));
    }

    @Test
    void query_whenCredentialHasNoIssuanceDate_includes() {
        var credential = createCredential("TestCredential")
                .dataModelVersion(DataModelVersion.V_2_0)
                .issuanceDate(null)
                .build();
        var resource = createCredentialResource(credential).build();

        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(resource.getVerifiableCredential());
    }

    @Test
    void query_whenRevokedCredential_doesNotInclude() {
        when(revocationServiceRegistry.checkValidity(any())).thenReturn(Result.failure("revoked"));
        var credential = createCredential("TestCredential")
                .credentialStatus(new CredentialStatus("test-cred-stat-id", "StatusList2021Entry",
                        Map.of("statusListCredential", "https://university.example/credentials/status/3",
                                "statusPurpose", "suspension",
                                "statusListIndex", 69)))
                .build();
        var resource = createCredentialResource(credential).build();
        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).isEmpty();
        verify(monitor).warning(eq("Credential '%s' not valid: revoked".formatted(credential.getId())));
    }

    @Test
    void query_whenSupersededCredential_doesNotInclude() {
        var credential = createCredential("TestCredential").build();
        var resource = createCredentialResource(credential)
                .metadata(METADATA_SUPERSEDED_BY, "new-credential-id")
                .build();

        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));
        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"), List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).isEmpty();
        verify(monitor).warning(eq("Credential '%s' was superseded by 'new-credential-id'.".formatted(resource.getId())));
    }

    // CS-PRES-12: a mixed set of one type - valid, expired and revoked - must present only the valid credential
    @Test
    @DisplayName("CS-PRES-12: only the valid credential of a valid/expired/revoked set is presented")
    void query_mixedValidity_returnsOnlyValid() {
        var valid = createCredential("TestCredential").expirationDate(Instant.now().plus(1, ChronoUnit.DAYS)).build();
        var expired = createCredential("TestCredential").expirationDate(Instant.now().minus(1, ChronoUnit.DAYS)).build();
        var revoked = createCredential("TestCredential")
                .credentialStatus(new CredentialStatus("status-id", "StatusList2021Entry",
                        Map.of("statusListCredential", "https://university.example/credentials/status/3",
                                "statusPurpose", "revocation",
                                "statusListIndex", 42)))
                .build();
        // only the revoked one carries a status list entry, so only it is checked against the registry
        when(revocationServiceRegistry.checkValidity(revoked)).thenReturn(Result.failure("revoked"));
        // built once: the resolver queries the store twice, and the two result sets are correlated by resource id
        var resources = List.of(createCredentialResource(valid).build(),
                createCredentialResource(expired).build(),
                createCredentialResource(revoked).build());
        when(storeMock.query(any())).thenAnswer(i -> success(resources));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:TestCredential:read"),
                List.of("org.eclipse.dspace.dcp.vc.type:TestCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent().map(c -> c.credential().getId())).containsExactly(valid.getId());
    }

    // CS-PRES-11: a query for the vc.id alias returns exactly the credential with that id
    @Test
    @DisplayName("CS-PRES-11: a vc.id scope resolves to exactly that credential")
    void query_byCredentialId() {
        var credential = createCredential("TestCredential").build();
        var resource = createCredentialResource(credential).build();
        var idScope = "org.eclipse.dspace.dcp.vc.id:" + credential.getId();
        when(storeMock.query(queryingFor(credential.getId()))).thenReturn(success(List.of(resource)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery(idScope), List.of(idScope));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(resource.getVerifiableCredential());
        // the credential is selected by id, not by type
        verify(storeMock, atLeastOnce()).query(argThat(q -> q.getFilterExpression().stream()
                .anyMatch(c -> c.getOperandLeft().equals("verifiableCredential.credential.id") && c.getOperandRight().equals(credential.getId()))));
    }

    // negative variant: an id nobody holds yields an empty presentation rather than an error that leaks its absence
    @Test
    @DisplayName("CS-PRES-11: an unknown credential id yields an empty result, not an error")
    void query_byCredentialId_whenUnknown_returnsEmpty() {
        var idScope = "org.eclipse.dspace.dcp.vc.id:" + UUID.randomUUID();
        when(storeMock.query(any())).thenAnswer(i -> success(List.of()));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery(idScope), List.of(idScope));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).isEmpty();
    }

    // scope escalation must be caught for the id alias too: an access token for one credential does not unlock another
    @Test
    @DisplayName("CS-PRES-11: a vc.id query for a credential the token does not authorize returns nothing")
    void query_byCredentialId_whenNotAuthorized_returnsEmpty() {
        var authorized = createCredential("TestCredential").build();
        var other = createCredential("TestCredential").build();
        when(storeMock.query(queryingFor(authorized.getId()))).thenReturn(success(List.of(createCredentialResource(authorized).build())));
        when(storeMock.query(queryingFor(other.getId()))).thenReturn(success(List.of(createCredentialResource(other).build())));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.id:" + other.getId()),
                List.of("org.eclipse.dspace.dcp.vc.id:" + authorized.getId()));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).isEmpty();
    }

    @Test
    void query_credentialMatchedByTypeScopes_shouldBeReturnedOnce() {
        var resource = createCredentialResource("VerifiableCredential", "MembershipCredential");
        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:VerifiableCredential:read", "org.eclipse.dspace.dcp.vc.type:MembershipCredential:read"),
                List.of("org.eclipse.dspace.dcp.vc.type:MembershipCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(resource.getVerifiableCredential());
    }

    @Test
    void query_credentialMatchedByTypeAndIdScope_shouldBeReturnedOnce() {
        var resource = createCredentialResource("MembershipCredential");
        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:MembershipCredential:read",
                        "org.eclipse.dspace.dcp.vc.id:" + resource.getVerifiableCredential().credential().getId()),
                List.of("org.eclipse.dspace.dcp.vc.type:MembershipCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(resource.getVerifiableCredential());
    }

    @Test
    void query_sameScopeRequestedTwice_shouldReturnCredentialOnce() {
        var resource = createCredentialResource("MembershipCredential");
        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:MembershipCredential:read", "org.eclipse.dspace.dcp.vc.type:MembershipCredential:read"),
                List.of("org.eclipse.dspace.dcp.vc.type:MembershipCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(resource.getVerifiableCredential());
    }

    @Test
    void query_repeatedScopeStrings_shouldQueryEachScopeOnce() {
        var resource = createCredentialResource("MembershipCredential");
        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));
        var scope = "org.eclipse.dspace.dcp.vc.type:MembershipCredential:read";

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery(scope, scope, scope), List.of(scope, scope));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(resource.getVerifiableCredential());
        verify(storeMock, times(1)).query(any());
    }

    @Test
    void query_requestedScopesEqualAccessTokenScopes_shouldQueryEachScopeOnce() {
        var membership = createCredentialResource("MembershipCredential");
        var other = createCredentialResource("OtherCredential");
        when(storeMock.query(queryingFor("MembershipCredential"))).thenReturn(success(List.of(membership)));
        when(storeMock.query(queryingFor("OtherCredential"))).thenReturn(success(List.of(other)));
        var scopes = List.of("org.eclipse.dspace.dcp.vc.type:MembershipCredential:read", "org.eclipse.dspace.dcp.vc.type:OtherCredential:read");

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery(scopes.toArray(String[]::new)), scopes);

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(membership.getVerifiableCredential(), other.getVerifiableCredential());
        verify(storeMock, times(2)).query(any());
    }

    @Test
    void query_requestedScopeNotAnAccessTokenScope_shouldQueryEachScopeOnce() {
        var membership = createCredentialResource("VerifiableCredential", "MembershipCredential");
        var other = createCredentialResource("VerifiableCredential", "OtherCredential");
        var foreign = createCredentialResource("VerifiableCredential", "ForeignCredential");
        when(storeMock.query(queryingFor("MembershipCredential"))).thenReturn(success(List.of(membership)));
        when(storeMock.query(queryingFor("OtherCredential"))).thenReturn(success(List.of(other)));
        when(storeMock.query(queryingFor("VerifiableCredential"))).thenReturn(success(List.of(membership, other, foreign)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:MembershipCredential:read", "org.eclipse.dspace.dcp.vc.type:VerifiableCredential:read"),
                List.of("org.eclipse.dspace.dcp.vc.type:MembershipCredential:read", "org.eclipse.dspace.dcp.vc.type:OtherCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(membership.getVerifiableCredential(), other.getVerifiableCredential());
        verify(storeMock, times(3)).query(any());
    }

    @Test
    void query_overlappingGrantedScopes_shouldReturnCredentialOnce() {
        var resource = createCredentialResource("VerifiableCredential", "MembershipCredential");
        when(storeMock.query(any())).thenAnswer(i -> success(List.of(resource)));
        var scopes = List.of("org.eclipse.dspace.dcp.vc.type:VerifiableCredential:read", "org.eclipse.dspace.dcp.vc.type:MembershipCredential:read");

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID, createPresentationQuery(scopes.toArray(String[]::new)), scopes);

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(resource.getVerifiableCredential());
    }

    @Test
    void query_overlappingScopes_shouldKeepDistinctCredentials() {
        var membership = createCredentialResource("MembershipCredential");
        var other = createCredentialResource("OtherCredential");
        when(storeMock.query(queryingFor("MembershipCredential"))).thenReturn(success(List.of(membership)));
        when(storeMock.query(queryingFor("VerifiableCredential"))).thenReturn(success(List.of(membership, other)));

        var res = resolver.query(TEST_PARTICIPANT_CONTEXT_ID,
                createPresentationQuery("org.eclipse.dspace.dcp.vc.type:MembershipCredential:read", "org.eclipse.dspace.dcp.vc.type:VerifiableCredential:read"),
                List.of("org.eclipse.dspace.dcp.vc.type:VerifiableCredential:read"));

        assertThat(res).isSucceeded();
        assertThat(res.getContent()).containsExactly(membership.getVerifiableCredential(), other.getVerifiableCredential());
    }

    private QuerySpec queryingFor(String slug) {
        // null-safe: with more than one stubbed matcher, Mockito applies each to the placeholder argument of the others
        return argThat(q -> q != null && q.getFilterExpression().stream().anyMatch(c -> c.getOperandRight().toString().contains(slug)));
    }

    private VerifiableCredentialResource.Builder createCredentialResource(VerifiableCredential cred) {
        return VerifiableCredentialResource.Builder.newHolder()
                .credential(new VerifiableCredentialContainer("foobar", CredentialFormat.VC1_0_LD, cred))
                .holderId("test-holder")
                .issuerId("test-issuer")
                .participantContextId(TEST_PARTICIPANT_CONTEXT_ID);
    }

    private VerifiableCredential.Builder createCredential(String... type) {
        return VerifiableCredential.Builder.newInstance()
                .types(Arrays.asList(type))
                .id(UUID.randomUUID().toString())
                .issuer(new Issuer("test-issuer", Map.of()))
                .issuanceDate(Instant.now())
                .credentialSubject(CredentialSubject.Builder.newInstance().id("test-cred-id").claim("test-claim", "test-value").build());
    }

    private PresentationQueryMessage createPresentationQuery(@Nullable String... scope) {
        var scopes = new ArrayList<>(Arrays.asList(scope));
        return PresentationQueryMessage.Builder.newinstance().scopes(scopes).build();
    }

    private VerifiableCredentialResource createCredentialResource(String... type) {
        var cred = createCredential(type).build();
        return createCredentialResource(cred).build();
    }
}
