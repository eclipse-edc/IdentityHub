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

package org.eclipse.edc.identityhub.tests;

import io.restassured.http.ContentType;
import io.restassured.response.ValidatableResponse;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VcStatus;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.identityhub.tests.fixtures.DefaultRuntimes;
import org.eclipse.edc.identityhub.tests.fixtures.SharedPostgresqlEndToEndExtension;
import org.eclipse.edc.identityhub.tests.fixtures.issuerservice.IssuerService;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListCredentialPublisher;
import org.eclipse.edc.issuerservice.spi.holder.store.HolderStore;
import org.eclipse.edc.issuerservice.spi.issuance.model.IssuanceProcess;
import org.eclipse.edc.issuerservice.spi.issuance.model.IssuanceProcessStates;
import org.eclipse.edc.issuerservice.spi.issuance.process.store.IssuanceProcessStore;
import org.eclipse.edc.json.JacksonTypeManager;
import org.eclipse.edc.junit.annotations.EndToEndTest;
import org.eclipse.edc.junit.annotations.PostgresqlIntegrationTest;
import org.eclipse.edc.junit.extensions.ComponentRuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContextState;
import org.eclipse.edc.spi.query.QuerySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.RegisterExtension;
import tools.jackson.databind.DeserializationFeature;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.identityhub.tests.TestData.EXAMPLE_REVOCATION_CREDENTIAL_JWT;
import static org.eclipse.edc.identityhub.tests.TestData.ISSUER_RUNTIME_NAME;
import static org.eclipse.edc.identityhub.tests.TestData.exampleRevocationCredential;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeTokenBased;
import static org.eclipse.edc.identityhub.tests.fixtures.common.AbstractIdentityHub.SUPER_USER;

/**
 * Covers what happens to the data of an issuer when its participant context is deleted or re-created.
 */
@SuppressWarnings("JUnitMalformedDeclaration")
public class IssuerParticipantContextLifecycleEndToEndTest {

    abstract static class Tests {
        private final String issuer = "issuer-" + UUID.randomUUID();

        @BeforeEach
        void createParticipant(IssuerService issuerService) {
            issuerService.createParticipant(issuer);
        }

        // a participant context with ongoing issuance processes cannot be deleted, so its deletion is not asserted on
        @AfterEach
        void teardown(IdentityHubParticipantContextService pcService) {
            pcService.query(QuerySpec.none()).getContent()
                    .forEach(pc -> pcService.deleteParticipantContext(pc.getParticipantContextId()));
        }

        @Test
        void deleteParticipant_whenIssuanceProcessOngoing_expect409(IssuerService issuerService, IssuanceProcessStore store) {
            // SUBMITTED is not advanced by the state machine, so the process stays ongoing
            store.save(issuanceProcess(IssuanceProcessStates.SUBMITTED));

            deleteParticipant(issuerService, issuer)
                    .statusCode(409);

            assertThat(issuerService.getParticipant(issuer).getState()).isEqualTo(ParticipantContextState.ACTIVATED.code());
        }

        @Test
        void deleteParticipant_whenIssuanceProcessCompleted_expect204(IssuerService issuerService, IssuanceProcessStore store,
                                                                       IdentityHubParticipantContextService pcService) {
            store.save(issuanceProcess(IssuanceProcessStates.DELIVERED));

            deleteParticipant(issuerService, issuer)
                    .statusCode(204);

            assertThat(pcService.getParticipantContext(issuer).succeeded()).isFalse();
        }

        @Test
        void createParticipant_whenIssuerDataLeftBehind_expect409(IssuerService issuerService, HolderStore holderStore) {
            issuerService.createHolder(issuer, "holder-id", "did:web:holder", "holder");
            deleteParticipant(issuerService, issuer)
                    .statusCode(204);

            var manifest = issuerService.buildParticipantManifest(issuer, "did:web:%s#%s-key".formatted(issuer, issuer))
                    .did("did:web:" + issuer)
                    .active(true)
                    .build();
            issuerService.getIdentityEndpoint().baseRequest()
                    .header(authorizeTokenBased(SUPER_USER, issuerService))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(409);

            assertThat(holderStore.findById(issuer, "holder-id").succeeded()).isTrue();
        }

        @Test
        void deleteCredential(IssuerService issuerService, CredentialStore store) {
            var credential = statusListCredential(issuerService.getService(StatusListCredentialPublisher.class).publicUrl(UUID.randomUUID().toString()));
            store.create(credential).orElseThrow(f -> new RuntimeException(f.getFailureDetail()));

            issuerService.getAdminEndpoint().baseRequest()
                    .header(authorizeTokenBased(issuer, issuerService))
                    .delete("/v1/participants/%s/credentials/%s".formatted(issuer, credential.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204);

            assertThat(store.findById(issuer, credential.getId()).succeeded()).isFalse();
        }

        @Test
        void deleteCredential_whenHolderCredential_expect400(IssuerService issuerService, CredentialStore store) {
            var statusListCredential = statusListCredential(issuerService.getService(StatusListCredentialPublisher.class).publicUrl(UUID.randomUUID().toString()));
            var credential = VerifiableCredentialResource.Builder.newHolder()
                    .state(VcStatus.ISSUED)
                    .issuerId("did:web:other-issuer")
                    .holderId("did:web:" + issuer)
                    .id(UUID.randomUUID().toString())
                    .participantContextId(issuer)
                    .credential(statusListCredential.getVerifiableCredential())
                    .build();
            store.create(credential).orElseThrow(f -> new RuntimeException(f.getFailureDetail()));

            issuerService.getAdminEndpoint().baseRequest()
                    .header(authorizeTokenBased(issuer, issuerService))
                    .delete("/v1/participants/%s/credentials/%s".formatted(issuer, credential.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400);

            assertThat(store.findById(issuer, credential.getId()).succeeded()).isTrue();
        }

        @Test
        void deleteCredential_whenNotFound_expect404(IssuerService issuerService) {
            issuerService.getAdminEndpoint().baseRequest()
                    .header(authorizeTokenBased(issuer, issuerService))
                    .delete("/v1/participants/%s/credentials/%s".formatted(issuer, "unknown-credential"))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(404);
        }

        @Test
        void deleteParticipant_takesStatusListCredentialOffline(IssuerService issuerService, CredentialStore store) {
            var publicUrl = issuerService.getService(StatusListCredentialPublisher.class).publicUrl(UUID.randomUUID().toString());
            var credential = statusListCredential(publicUrl);
            store.create(credential).orElseThrow(f -> new RuntimeException(f.getFailureDetail()));
            given().accept("application/json").get(publicUrl).then().log().ifValidationFails().statusCode(200);

            deleteParticipant(issuerService, issuer)
                    .statusCode(204);

            given().accept("application/json").get(publicUrl).then().log().ifValidationFails().statusCode(404);
            assertThat(store.findById(issuer, credential.getId()).getContent().getMetadata()).containsEntry("published", false);
        }

        private ValidatableResponse deleteParticipant(IssuerService issuerService, String participantContextId) {
            return issuerService.getIdentityEndpoint().baseRequest()
                    .header(authorizeTokenBased(SUPER_USER, issuerService))
                    .delete("/v1/participants/%s".formatted(participantContextId))
                    .then()
                    .log().ifValidationFails();
        }

        private IssuanceProcess issuanceProcess(IssuanceProcessStates state) {
            return IssuanceProcess.Builder.newInstance()
                    .id(UUID.randomUUID().toString())
                    .state(state.code())
                    .holderId("holder-id")
                    .participantContextId(issuer)
                    .holderPid(UUID.randomUUID().toString())
                    .claims(Map.of("test-claim", "test-value"))
                    .credentialDefinitions(List.of("test-cred-def"))
                    .credentialFormats(Map.of("test-format", CredentialFormat.VC1_0_JWT))
                    .build();
        }

        private VerifiableCredentialResource statusListCredential(String publicUrl) {
            var mapper = new JacksonTypeManager().getMapper().rebuild()
                    .enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
                    .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .build();
            var credential = mapper.readValue(exampleRevocationCredential(publicUrl), VerifiableCredential.class);
            return VerifiableCredentialResource.Builder.newStatusList()
                    .state(VcStatus.ISSUED)
                    .issuerId("did:web:" + issuer)
                    .holderId("did:web:" + issuer)
                    .id(UUID.randomUUID().toString())
                    .participantContextId(issuer)
                    .credential(new VerifiableCredentialContainer(EXAMPLE_REVOCATION_CREDENTIAL_JWT, CredentialFormat.VC2_0_JOSE, credential))
                    .metadata("published", true)
                    .metadata("publicUrl", publicUrl)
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
                .build();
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
                .build();
    }
}
