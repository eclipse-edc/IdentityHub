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
 *       Metaform Systems, Inc. - apply the migration scripts with Flyway
 *
 */

package org.eclipse.edc.identityhub.tests.dcp.api;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import org.eclipse.edc.iam.did.spi.resolution.DidPublicKeyResolver;
import org.eclipse.edc.identityhub.tests.fixtures.DefaultRuntimes;
import org.eclipse.edc.identityhub.tests.fixtures.SharedPostgresqlEndToEndExtension;
import org.eclipse.edc.identityhub.tests.fixtures.issuerservice.IssuerService;
import org.eclipse.edc.issuerservice.spi.holder.HolderService;
import org.eclipse.edc.issuerservice.spi.holder.model.Holder;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionValidatorRegistry;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationSourceFactory;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationSourceFactoryRegistry;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.CredentialDefinitionService;
import org.eclipse.edc.issuerservice.spi.issuance.model.IssuanceProcess;
import org.eclipse.edc.issuerservice.spi.issuance.model.IssuanceProcessStates;
import org.eclipse.edc.issuerservice.spi.issuance.process.store.IssuanceProcessStore;
import org.eclipse.edc.junit.annotations.EndToEndTest;
import org.eclipse.edc.junit.annotations.PostgresqlIntegrationTest;
import org.eclipse.edc.junit.extensions.ComponentRuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.validator.spi.ValidationResult;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Map;
import java.util.UUID;

import static io.restassured.http.ContentType.JSON;
import static jakarta.ws.rs.core.HttpHeaders.AUTHORIZATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.iam.did.spi.document.VerificationRelationship.CAPABILITY_INVOCATION;
import static org.eclipse.edc.identityhub.tests.dcp.TestData.ISSUER_RUNTIME_NAME;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.JwtCreationUtil.generateJwt;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.VerifiableCredentialTestUtil.generateEcKey;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SuppressWarnings("JUnitMalformedDeclaration")
public class DcpCredentialRequestStatusApiEndToEndTest {

    protected static final DidPublicKeyResolver DID_PUBLIC_KEY_RESOLVER = mock();

    abstract static class Tests {

        public static final String ISSUER_DID = "did:web:issuer";
        public static final String PARTICIPANT_DID = "did:web:participant";
        public static final String DID_WEB_PARTICIPANT_KEY_1 = "did:web:participant#key1";
        public static final ECKey PARTICIPANT_KEY = generateEcKey(DID_WEB_PARTICIPANT_KEY_1);
        protected static final AttestationSourceFactory ATTESTATION_SOURCE_FACTORY = mock();
        protected static final String ISSUER_ID = "issuer";


        @BeforeAll
        static void beforeAll(IssuerService issuer) {
            var pipelineFactory = issuer.getService(AttestationSourceFactoryRegistry.class);
            var validationRegistry = issuer.getService(AttestationDefinitionValidatorRegistry.class);
            pipelineFactory.registerFactory("Attestation", ATTESTATION_SOURCE_FACTORY);
            validationRegistry.registerValidator("Attestation", def -> ValidationResult.success());
            issuer.createParticipant(ISSUER_ID);
        }

        private static @NotNull String issuanceStatusUrl(String id) {
            return "/v1/participants/%s/requests/%s".formatted(ISSUER_ID, id);
        }


        @AfterEach
        void teardown(HolderService holderService, CredentialDefinitionService credentialDefinitionService) {
            holderService.queryHolders(QuerySpec.none()).getContent()
                    .forEach(p -> holderService.deleteHolder(p.getParticipantContextId(), p.getHolderId()).getContent());

            credentialDefinitionService.queryCredentialDefinitions(QuerySpec.none()).getContent()
                    .forEach(c -> credentialDefinitionService.deleteCredentialDefinition(c.getParticipantContextId(), c.getId()).getContent());
        }

        @Test
        @DisplayName("IS-STAT-01: the requesting holder reads the status of its own request")
        void credentialStatus(IssuerService issuer, HolderService holderService,
                              IssuanceProcessStore issuanceProcessStore) throws JOSEException {

            var process = createIssuanceProcess();

            holderService.createHolder(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, "Participant"));
            issuanceProcessStore.save(process);

            var token = generateSiToken();


            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq(DID_WEB_PARTICIPANT_KEY_1), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PARTICIPANT_KEY.toPublicKey()));

            var response = issuer.getIssuerApiEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, token)
                    .get(issuanceStatusUrl(process.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .extract()
                    .body().as(Map.class);


            assertThat(response.get("holderPid")).isEqualTo(process.getHolderPid());
            assertThat(response.get("issuerPid")).isEqualTo(process.getId());
            assertThat(response.get("status")).isEqualTo("ISSUED");

        }

        @Test
        @DisplayName("IS-STAT-03: a different holder with a valid token cannot read another holder's request")
        void credentialStatus_wrongParticipant_shouldReturn401(IssuerService issuer, HolderService holderService,
                                                               IssuanceProcessStore issuanceProcessStore) throws JOSEException {

            var process = createIssuanceProcess();
            var wrongParticipant = "wrong-participant";
            var wrongParticipantDid = "did:web:%s".formatted(wrongParticipant);
            var wrongParticipantKeyId = "%s#key1".formatted(wrongParticipantDid);
            var wrongParticipantKey = generateEcKey(wrongParticipantKeyId);

            holderService.createHolder(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, "Participant"));
            holderService.createHolder(createHolder(wrongParticipant, wrongParticipantDid, "WrongParticipant"));

            issuanceProcessStore.save(process);

            var token = generateSiToken(ISSUER_DID, wrongParticipantDid, wrongParticipantKey);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq(wrongParticipantKeyId), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(wrongParticipantKey.toPublicKey()));

            issuer.getIssuerApiEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, token)
                    .get(issuanceStatusUrl(process.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(401);

        }

        @Test
        @DisplayName("TOK-02: a status query without an Authorization header is rejected with 401")
        void credentialStatus_tokenNotPresent_shouldReturn401(IssuerService issuer) {
            issuer.getIssuerApiEndpoint().baseRequest()
                    .contentType(JSON)
                    .get(issuanceStatusUrl("credentialRequestId"))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(401);

        }

        @Test
        void credentialStatus_participantNotFound_shouldReturn401(IssuerService issuer) {
            var token = generateSiToken();

            issuer.getIssuerApiEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, token)
                    .get(issuanceStatusUrl("credentialRequestId"))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(401);

        }

        @Test
        void credentialStatus_tokenVerificationFails_shouldReturn401(IssuerService issuer, HolderService holderService, IssuanceProcessStore issuanceProcessStore) throws JOSEException {

            var process = createIssuanceProcess();

            holderService.createHolder(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, "Participant"));
            issuanceProcessStore.save(process);

            holderService.createHolder(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, "Participant"));

            var spoofedKey = new ECKeyGenerator(Curve.P_256).keyID(DID_WEB_PARTICIPANT_KEY_1).generate();

            var token = generateSiToken();

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq(DID_WEB_PARTICIPANT_KEY_1), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(spoofedKey.toPublicKey()));

            issuer.getIssuerApiEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, token)
                    .get(issuanceStatusUrl(process.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(401);

        }

        @Test
        @DisplayName("TOK-09: a 'kid' naming a verification method outside the sender's DID document is rejected with 401")
        void credentialStatus_spoofedKeyId_shouldReturn401(IssuerService issuer, HolderService holderService, IssuanceProcessStore issuanceProcessStore) throws JOSEException {
            var process = createIssuanceProcess();
            holderService.createHolder(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, "Participant"));
            issuanceProcessStore.save(process);
            var spoofedKeyId = "did:web:spoofed#key1";
            var spoofedKey = new ECKeyGenerator(Curve.P_256).keyID(spoofedKeyId).generate();

            var token = generateSiToken(spoofedKey);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq(spoofedKeyId), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(spoofedKey.toPublicKey()));

            issuer.getIssuerApiEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, token)
                    .get(issuanceStatusUrl(process.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(401);


        }

        @Test
        @DisplayName("TOK-05: an 'aud' that is not the receiver's DID is rejected with 401")
        void credentialStatus_wrongTokenAudience_shouldReturn401(IssuerService issuer, HolderService holderService, IssuanceProcessStore issuanceProcessStore) throws JOSEException {

            var process = createIssuanceProcess();

            generateEcKey(DID_WEB_PARTICIPANT_KEY_1);

            holderService.createHolder(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, "Participant"));
            issuanceProcessStore.save(process);


            var token = generateSiToken("wrong-audience");

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq(DID_WEB_PARTICIPANT_KEY_1), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PARTICIPANT_KEY.toPublicKey()));

            issuer.getIssuerApiEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, token)
                    .get(issuanceStatusUrl(process.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(401);

        }


        private String generateSiToken() {
            return generateSiToken(ISSUER_DID);
        }

        private String generateSiToken(String audience) {
            return generateSiToken(audience, PARTICIPANT_DID, PARTICIPANT_KEY);
        }

        private String generateSiToken(ECKey key) {
            return generateSiToken(ISSUER_DID, key);
        }

        private String generateSiToken(String audience, ECKey key) {
            return generateJwt(audience, PARTICIPANT_DID, PARTICIPANT_DID, Map.of(), key);
        }

        private String generateSiToken(String audience, String participantDid, ECKey participantKey) {
            return "Bearer " + generateJwt(audience, participantDid, participantDid, Map.of(), participantKey);
        }

        private IssuanceProcess createIssuanceProcess() {
            return IssuanceProcess.Builder.newInstance()
                    .id(UUID.randomUUID().toString())
                    .state(IssuanceProcessStates.DELIVERED.code())
                    .holderId(PARTICIPANT_DID)
                    .participantContextId(ISSUER_ID)
                    .holderPid(UUID.randomUUID().toString())
                    .build();
        }

        private Holder createHolder(String id, String did, String name) {
            return Holder.Builder.newInstance()
                    .participantContextId(ISSUER_ID)
                    .holderId(id)
                    .did(did)
                    .holderName(name)
                    .build();
        }


    }

    @Nested
    @EndToEndTest
    class InMemory extends Tests {

        @RegisterExtension
        static final RuntimeExtension ISSUER_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
                .name(ISSUER_RUNTIME_NAME)
                .modules(DefaultRuntimes.Issuer.MODULES)
                .endpoints(DefaultRuntimes.Issuer.ENDPOINTS.build())
                .configurationProvider(DefaultRuntimes.Issuer::config)
                .paramProvider(IssuerService.class, IssuerService::forContext)
                .build()
                .registerServiceMock(DidPublicKeyResolver.class, DID_PUBLIC_KEY_RESOLVER);
    }

    @Nested
    @PostgresqlIntegrationTest
    class Postgres extends Tests {
        static final String ISSUER = "issuer";

        @Order(0)
        @RegisterExtension
        static final SharedPostgresqlEndToEndExtension POSTGRESQL_EXTENSION = new SharedPostgresqlEndToEndExtension();
        @Order(1)
        @RegisterExtension
        static final BeforeAllCallback POSTGRES_CONTAINER_STARTER = context -> {
            POSTGRESQL_EXTENSION.createDatabase(ISSUER, "issuerservice");
        };
        @Order(2)
        @RegisterExtension
        static final RuntimeExtension ISSUER_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
                .name(ISSUER_RUNTIME_NAME)
                .modules(DefaultRuntimes.Issuer.SQL_MODULES)
                .endpoints(DefaultRuntimes.Issuer.ENDPOINTS.build())
                .configurationProvider(DefaultRuntimes.Issuer::config)
                .configurationProvider(() -> POSTGRESQL_EXTENSION.configFor(ISSUER))
                .paramProvider(IssuerService.class, IssuerService::forContext)
                .build()
                .registerServiceMock(DidPublicKeyResolver.class, DID_PUBLIC_KEY_RESOLVER);

    }
}
