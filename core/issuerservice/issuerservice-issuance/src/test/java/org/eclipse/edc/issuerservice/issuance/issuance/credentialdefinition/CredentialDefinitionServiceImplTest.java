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
 *       Metaform Systems Inc. - multiple DCP profiles per issuer
 *
 */

package org.eclipse.edc.issuerservice.issuance.issuance.credentialdefinition;

import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerProfiles;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.DcpProfile;
import org.eclipse.edc.issuerservice.issuance.credentialdefinition.CredentialDefinitionServiceImpl;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.CredentialDefinitionService;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.store.CredentialDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.model.AttestationDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialRuleDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.MappingDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.rule.CredentialRuleDefinitionValidatorRegistry;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceFailure;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.transaction.spi.NoopTransactionContext;
import org.eclipse.edc.validator.spi.ValidationResult;
import org.eclipse.edc.validator.spi.Violation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat.VC1_0_JWT;
import static org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat.VC2_0_JOSE;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class CredentialDefinitionServiceImplTest {


    private final CredentialDefinitionStore credentialDefinitionStore = mock();
    private final AttestationDefinitionStore attestationDefinitionStore = mock();
    private static final DcpProfile VC11 = new DcpProfile("vc11-sl2021/jwt", VC1_0_JWT, "StatusList2021Entry");
    private static final DcpProfile VC20 = new DcpProfile("vc20-bssl/jwt", VC2_0_JOSE, "BitstringStatusListEntry");

    private final CredentialRuleDefinitionValidatorRegistry ruleDefinitionValidatorRegistry = mock();
    private final DcpIssuerProfiles issuerProfiles = mock();
    private final CredentialDefinitionService credentialDefinitionService = new CredentialDefinitionServiceImpl(new NoopTransactionContext(), credentialDefinitionStore,
            attestationDefinitionStore, ruleDefinitionValidatorRegistry, issuerProfiles);

    @BeforeEach
    void setUp() {
        when(issuerProfiles.resolve(VC11.name())).thenReturn(Result.success(VC11));
        when(issuerProfiles.resolve(VC20.name())).thenReturn(Result.success(VC20));
        when(credentialDefinitionStore.findById(any(), any())).thenAnswer(invocation -> StoreResult.success(credentialDefinitionBuilder(invocation.getArgument(1), "Membership")
                .participantContextId(invocation.getArgument(0))
                .build()));
    }

    @Test
    void createCredentialDefinition_withoutProfile_shouldGetOnlySupportedProfile() {
        when(issuerProfiles.resolve(null)).thenReturn(Result.success(VC20));
        var definition = credentialDefinitionBuilder().profile(null).build();
        stubValidDefinition(definition);
        when(credentialDefinitionStore.create(definition)).thenReturn(StoreResult.success());

        assertThat(credentialDefinitionService.createCredentialDefinition(definition)).isSucceeded();

        verify(credentialDefinitionStore).create(argThat(created -> VC20.name().equals(created.getProfile())));
    }

    @Test
    void createCredentialDefinition_whenProfileCannotBeResolved_shouldFail() {
        when(issuerProfiles.resolve("vc99-unknown/jwt")).thenReturn(Result.failure("The DCP profile 'vc99-unknown/jwt' is not registered"));
        var definition = credentialDefinitionBuilder().profile("vc99-unknown/jwt").build();

        assertThat(credentialDefinitionService.createCredentialDefinition(definition)).isFailed()
                .satisfies(failure -> {
                    assertThat(failure.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
                    assertThat(failure.getFailureDetail()).contains("'vc99-unknown/jwt'");
                });

        verifyNoInteractions(credentialDefinitionStore);
    }

    @Test
    void updateCredentialDefinition_withoutProfile_shouldKeepProfile() {
        var definition = credentialDefinitionBuilder().profile(null).build();
        stubValidDefinition(definition);
        when(credentialDefinitionStore.update(definition)).thenReturn(StoreResult.success());

        assertThat(credentialDefinitionService.updateCredentialDefinition(definition)).isSucceeded();

        verify(credentialDefinitionStore).update(argThat(updated -> VC11.name().equals(updated.getProfile())));
    }

    @Test
    void updateCredentialDefinition_whenProfileChanged_shouldFail() {
        var definition = credentialDefinitionBuilder().profile(VC20.name()).build();
        stubValidDefinition(definition);

        assertThat(credentialDefinitionService.updateCredentialDefinition(definition)).isFailed()
                .satisfies(failure -> {
                    assertThat(failure.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
                    assertThat(failure.getFailureDetail()).contains("'vc11-sl2021/jwt'").contains("'vc20-bssl/jwt'");
                });

        verify(credentialDefinitionStore, never()).update(any());
    }

    @Test
    void updateCredentialDefinition_whenNotFound_shouldFail() {
        var definition = credentialDefinition();
        stubValidDefinition(definition);
        doReturn(StoreResult.notFound("not found")).when(credentialDefinitionStore).findById(any(), any());

        assertThat(credentialDefinitionService.updateCredentialDefinition(definition)).isFailed()
                .satisfies(failure -> assertThat(failure.getReason()).isEqualTo(ServiceFailure.Reason.NOT_FOUND));

        verify(credentialDefinitionStore, never()).update(any());
    }

    @Test
    void createCredentialDefinition() {

        var definition = credentialDefinition();

        var attestations = definition.getAttestations().stream().map(id -> createAttestationDefinition(id, "type", Map.of()))
                .toList();

        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(attestations));
        when(credentialDefinitionStore.create(definition)).thenReturn(StoreResult.success());
        when(ruleDefinitionValidatorRegistry.validateDefinition(any())).thenReturn(ValidationResult.success());

        assertThat(credentialDefinitionService.createCredentialDefinition(definition)).isSucceeded();

        verify(credentialDefinitionStore).create(definition);
        // only attestations of the credential definition's own participant context can be referenced
        verify(attestationDefinitionStore).query(argThat(query -> query.getFilterExpression()
                .contains(Criterion.criterion("participantContextId", "=", definition.getParticipantContextId()))));
    }

    @Test
    void createCredentialDefinition_whenStoreFails() {

        var definition = credentialDefinition();
        var attestations = definition.getAttestations().stream().map(id -> createAttestationDefinition(id, "type", Map.of()))
                .toList();

        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(attestations));
        when(credentialDefinitionStore.create(definition)).thenReturn(StoreResult.alreadyExists("already exists"));
        when(ruleDefinitionValidatorRegistry.validateDefinition(any())).thenReturn(ValidationResult.success());
        assertThat(credentialDefinitionService.createCredentialDefinition(definition)).isFailed();

    }

    @Test
    void createCredentialDefinition_whenAttestationsValidationFails() {

        var definition = credentialDefinition();
        var attestations = definition.getAttestations().stream().map(id -> createAttestationDefinition(id, "type", Map.of()))
                .toList();

        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(attestations));
        when(credentialDefinitionStore.create(definition)).thenReturn(StoreResult.success());
        when(ruleDefinitionValidatorRegistry.validateDefinition(any())).thenReturn(ValidationResult.failure(Violation.violation("violation", "path")));

        assertThat(credentialDefinitionService.createCredentialDefinition(definition)).isFailed()
                .detail().contains("violation");


        verifyNoInteractions(credentialDefinitionStore);
    }

    @Test
    void createCredentialDefinition_whenRulesValidationFails() {

        var definition = credentialDefinition();

        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(List.of()));
        when(credentialDefinitionStore.create(definition)).thenReturn(StoreResult.success());

        assertThat(credentialDefinitionService.createCredentialDefinition(definition)).isFailed();

        verifyNoInteractions(credentialDefinitionStore);
    }

    @ParameterizedTest
    @ValueSource(strings = { "@context", "id", "type", "issuer", "issuanceDate", "validFrom", "expirationDate", "validUntil",
            "credentialStatus", "credentialStatus.statusListIndex", "proof" })
    void createCredentialDefinition_whenMappingOutputIsReserved(String output) {

        var definition = credentialDefinitionBuilder()
                .mapping(new MappingDefinition("input", output, true))
                .build();

        assertThat(credentialDefinitionService.createCredentialDefinition(definition)).isFailed()
                .satisfies(failure -> {
                    assertThat(failure.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
                    assertThat(failure.getFailureDetail()).contains(output);
                });

        verifyNoInteractions(credentialDefinitionStore);
    }

    @ParameterizedTest
    @ValueSource(strings = { "credentialSubject.foo", "credentialSubject.id", "name", "description" })
    void createCredentialDefinition_whenMappingOutputIsAllowed(String output) {

        var definition = credentialDefinitionBuilder()
                .mapping(new MappingDefinition("input", output, true))
                .build();
        var attestations = definition.getAttestations().stream().map(id -> createAttestationDefinition(id, "type", Map.of()))
                .toList();

        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(attestations));
        when(credentialDefinitionStore.create(definition)).thenReturn(StoreResult.success());
        when(ruleDefinitionValidatorRegistry.validateDefinition(any())).thenReturn(ValidationResult.success());

        assertThat(credentialDefinitionService.createCredentialDefinition(definition)).isSucceeded();

        verify(credentialDefinitionStore).create(definition);
    }

    // an entry of @context after the first one must be a URI, and a credential has the base context of one data model only
    @ParameterizedTest
    @ValueSource(strings = { "not a url", "", " ", "example.org/context", "/context", "https://www.w3.org/2018/credentials/v1", "https://www.w3.org/ns/credentials/v2" })
    void createCredentialDefinition_whenAdditionalContextIsInvalid(String context) {
        var definition = credentialDefinitionBuilder()
                .additionalContext(List.of("https://example.org/context/v1", context))
                .build();

        assertThat(credentialDefinitionService.createCredentialDefinition(definition)).isFailed()
                .satisfies(failure -> {
                    assertThat(failure.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
                    assertThat(failure.getFailureDetail()).contains("'%s'".formatted(context)).doesNotContain("https://example.org/context/v1");
                });

        verifyNoInteractions(credentialDefinitionStore);
    }

    @ParameterizedTest
    @ValueSource(strings = { "https://example.org/context/v1", "https://www.w3.org/2018/credentials/examples/v1", "urn:example:context", "did:web:example.org" })
    void createCredentialDefinition_whenAdditionalContextIsAbsoluteUri(String context) {
        var definition = credentialDefinitionBuilder()
                .additionalContext(List.of(context))
                .build();
        var attestations = definition.getAttestations().stream().map(id -> createAttestationDefinition(id, "type", Map.of()))
                .toList();

        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(attestations));
        when(credentialDefinitionStore.create(definition)).thenReturn(StoreResult.success());
        when(ruleDefinitionValidatorRegistry.validateDefinition(any())).thenReturn(ValidationResult.success());

        assertThat(credentialDefinitionService.createCredentialDefinition(definition)).isSucceeded();

        verify(credentialDefinitionStore).create(definition);
    }

    @ParameterizedTest
    @ValueSource(strings = { "not a url", "", "https://www.w3.org/2018/credentials/v1", "https://www.w3.org/ns/credentials/v2" })
    void updateCredentialDefinition_whenAdditionalContextIsInvalid(String context) {
        var definition = credentialDefinitionBuilder()
                .additionalContext(List.of(context))
                .build();

        assertThat(credentialDefinitionService.updateCredentialDefinition(definition)).isFailed()
                .satisfies(failure -> {
                    assertThat(failure.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
                    assertThat(failure.getFailureDetail()).contains("'%s'".formatted(context));
                });

        verifyNoInteractions(credentialDefinitionStore);
    }

    @Test
    void updateCredentialDefinition() {

        var definition = credentialDefinition();

        var attestations = definition.getAttestations().stream().map(id -> createAttestationDefinition(id, "type", Map.of()))
                .toList();

        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(attestations));
        when(credentialDefinitionStore.update(definition)).thenReturn(StoreResult.success());
        when(ruleDefinitionValidatorRegistry.validateDefinition(any())).thenReturn(ValidationResult.success());

        assertThat(credentialDefinitionService.updateCredentialDefinition(definition)).isSucceeded();

        verify(credentialDefinitionStore).update(definition);
    }

    @Test
    void updateCredentialDefinition_whenAttestationsValidationFails() {

        var definition = credentialDefinition();

        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(List.of()));
        when(credentialDefinitionStore.update(definition)).thenReturn(StoreResult.success());

        assertThat(credentialDefinitionService.updateCredentialDefinition(definition)).isFailed();

        verifyNoInteractions(credentialDefinitionStore);
    }

    @Test
    void updateCredentialDefinition_whenRulesValidationFails() {

        var definition = credentialDefinition();

        var attestations = definition.getAttestations().stream().map(id -> createAttestationDefinition(id, "type", Map.of()))
                .toList();

        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(attestations));
        when(credentialDefinitionStore.update(definition)).thenReturn(StoreResult.success());
        when(ruleDefinitionValidatorRegistry.validateDefinition(any())).thenReturn(ValidationResult.failure(Violation.violation("violation", "path")));

        assertThat(credentialDefinitionService.updateCredentialDefinition(definition)).isFailed()
                .detail().contains("violation");

        verifyNoInteractions(credentialDefinitionStore);
    }

    @ParameterizedTest
    @ValueSource(strings = { "@context", "id", "type", "issuer", "issuanceDate", "validFrom", "expirationDate", "validUntil",
            "credentialStatus", "credentialStatus.statusListIndex", "proof" })
    void updateCredentialDefinition_whenMappingOutputIsReserved(String output) {

        var definition = credentialDefinitionBuilder()
                .mapping(new MappingDefinition("input", output, true))
                .build();

        assertThat(credentialDefinitionService.updateCredentialDefinition(definition)).isFailed()
                .satisfies(failure -> {
                    assertThat(failure.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
                    assertThat(failure.getFailureDetail()).contains(output);
                });

        verifyNoInteractions(credentialDefinitionStore);
    }

    @Test
    void updateCredentialDefinition_whenMappingOutputIsCredentialSubject() {

        var definition = credentialDefinitionBuilder()
                .mapping(new MappingDefinition("input", "credentialSubject.foo", true))
                .build();
        var attestations = definition.getAttestations().stream().map(id -> createAttestationDefinition(id, "type", Map.of()))
                .toList();

        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(attestations));
        when(credentialDefinitionStore.update(definition)).thenReturn(StoreResult.success());
        when(ruleDefinitionValidatorRegistry.validateDefinition(any())).thenReturn(ValidationResult.success());

        assertThat(credentialDefinitionService.updateCredentialDefinition(definition)).isSucceeded();

        verify(credentialDefinitionStore).update(definition);
    }

    @Test
    void updateCredentialDefinition_whenStoreFails() {

        var definition = credentialDefinition();
        var attestations = definition.getAttestations().stream().map(id -> createAttestationDefinition(id, "type", Map.of()))
                .toList();

        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(attestations));
        when(credentialDefinitionStore.update(definition)).thenReturn(StoreResult.alreadyExists("already exists"));
        when(ruleDefinitionValidatorRegistry.validateDefinition(any())).thenReturn(ValidationResult.success());

        assertThat(credentialDefinitionService.updateCredentialDefinition(definition)).isFailed();

    }

    @Test
    void findCredentialDefinitionById() {

        var definition = credentialDefinition();

        when(credentialDefinitionStore.findById(definition.getParticipantContextId(), definition.getId())).thenReturn(StoreResult.success(definition));

        assertThat(credentialDefinitionService.findCredentialDefinitionById(definition.getParticipantContextId(), definition.getId()))
                .isSucceeded()
                .usingRecursiveComparison().isEqualTo(definition);

    }


    @Test
    void queryCredentialDefinitions() {

        var definition = credentialDefinition();

        when(credentialDefinitionStore.query(any())).thenReturn(StoreResult.success(List.of(definition)));

        assertThat(credentialDefinitionService.queryCredentialDefinitions(any()))
                .isSucceeded()
                .satisfies(credentialDefinitions ->
                        assertThat(credentialDefinitions).hasSize(1).contains(definition));

    }

    @Test
    void queryCredentialDefinitions_whenStoreFails() {


        when(credentialDefinitionStore.query(any())).thenReturn(StoreResult.generalError("error"));

        assertThat(credentialDefinitionService.queryCredentialDefinitions(any()))
                .isFailed();

    }

    @Test
    void deleteCredentialDefinition() {

        var id = UUID.randomUUID().toString();

        when(credentialDefinitionStore.deleteById("participant-id", id)).thenReturn(StoreResult.success());

        assertThat(credentialDefinitionService.deleteCredentialDefinition("participant-id", id))
                .isSucceeded();
    }

    @Test
    void deleteCredentialDefinition_whenStoreFails() {

        var id = UUID.randomUUID().toString();

        when(credentialDefinitionStore.deleteById("participant-id", id)).thenReturn(StoreResult.notFound("not found"));

        assertThat(credentialDefinitionService.deleteCredentialDefinition("participant-id", id))
                .isFailed();
    }

    private CredentialDefinition credentialDefinition() {
        return credentialDefinition(UUID.randomUUID().toString(), "Membership");
    }

    private void stubValidDefinition(CredentialDefinition definition) {
        var attestations = definition.getAttestations().stream().map(id -> createAttestationDefinition(id, "type", Map.of()))
                .toList();
        when(attestationDefinitionStore.query(any())).thenReturn(StoreResult.success(attestations));
        when(ruleDefinitionValidatorRegistry.validateDefinition(any())).thenReturn(ValidationResult.success());
    }

    private AttestationDefinition createAttestationDefinition(String id, String type, Map<String, Object> configuration) {
        return AttestationDefinition.Builder.newInstance()
                .id(id)
                .attestationType(type)
                .participantContextId(UUID.randomUUID().toString())
                .configuration(configuration).build();
    }

    private CredentialDefinition credentialDefinition(String id, String type) {
        return credentialDefinitionBuilder(id, type).build();
    }

    private CredentialDefinition.Builder credentialDefinitionBuilder() {
        return credentialDefinitionBuilder(UUID.randomUUID().toString(), "Membership");
    }

    private CredentialDefinition.Builder credentialDefinitionBuilder(String id, String type) {
        return CredentialDefinition.Builder.newInstance().id(id).jsonSchema("")
                .jsonSchemaUrl("http://example.com/schema").validity(1000)
                .attestation("test-attestation")
                .participantContextId(UUID.randomUUID().toString())
                .rule(new CredentialRuleDefinition("test-rule", Map.of()))
                .credentialType(type)
                .profile(VC11.name());
    }
}
