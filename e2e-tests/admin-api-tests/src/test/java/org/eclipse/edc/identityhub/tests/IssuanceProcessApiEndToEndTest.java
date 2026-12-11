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
 *       Metaform Systems Inc. - unique participant context IDs per test
 *       Metaform Systems Inc. - authorize list requests once per participant context
 *
 */

package org.eclipse.edc.identityhub.tests;

import io.restassured.http.Header;
import org.eclipse.edc.api.authentication.OauthServerEndToEndExtension;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.tests.fixtures.DefaultRuntimes;
import org.eclipse.edc.identityhub.tests.fixtures.SharedPostgresqlEndToEndExtension;
import org.eclipse.edc.identityhub.tests.fixtures.issuerservice.IssuerService;
import org.eclipse.edc.issuerservice.spi.issuance.model.IssuanceProcess;
import org.eclipse.edc.issuerservice.spi.issuance.model.IssuanceProcessStates;
import org.eclipse.edc.issuerservice.spi.issuance.process.store.IssuanceProcessStore;
import org.eclipse.edc.junit.annotations.EndToEndTest;
import org.eclipse.edc.junit.annotations.PostgresqlIntegrationTest;
import org.eclipse.edc.junit.extensions.ComponentRuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.query.SortOrder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.http.ContentType.JSON;
import static org.eclipse.edc.identityhub.tests.TestData.ISSUER_RUNTIME_NAME;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeOauth2;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeTokenBased;
import static org.hamcrest.Matchers.equalTo;

@SuppressWarnings("JUnitMalformedDeclaration")
public class IssuanceProcessApiEndToEndTest {
    abstract static class Tests {
        private final String issuer = "issuer-" + UUID.randomUUID();
        private final String issuer2 = "issuer2-" + UUID.randomUUID();

        // the participant context must exist before any issuer data is stored for it
        @BeforeEach
        void createParticipant(IssuerService issuerService) {
            issuerService.createParticipant(issuer);
        }

        @AfterEach
        void tearDown(IdentityHubParticipantContextService pcService) {
            pcService.query(QuerySpec.none()).getContent()
                    .forEach(pc -> pcService.deleteParticipantContext(pc.getParticipantContextId()).getContent());

        }

        @Test
        void getIssuanceProcess(IssuerService issuerService, IssuanceProcessStore store) {

            var process = createIssuanceProcess(issuer);
            store.save(process);

            issuerService.getAdminEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(issuer, issuerService))
                    .get("/v1/participants/%s/issuanceprocesses/%s".formatted(issuer, process.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .body("id", equalTo(process.getId()))
                    .body("participantContextId", equalTo(process.getParticipantContextId()))
                    .body("holderPid", equalTo(process.getHolderPid()))
                    .body("claims", equalTo(process.getClaims()))
                    .body("credentialDefinitions", equalTo(process.getCredentialDefinitions()))
                    .body("state", equalTo(process.stateAsString()))
                    .body("holderId", equalTo(process.getHolderId()));
        }

        @Test
        void getIssuanceProcess_notAuthorized(IssuerService issuerService, IssuanceProcessStore store) {
            issuerService.createParticipant(issuer);

            var process = createIssuanceProcess(issuer);
            store.save(process);

            issuerService.getAdminEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(issuer2, issuerService))
                    .get("/v1/participants/%s/issuanceprocesses/%s".formatted(issuer, process.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);
        }

        @Test
        void queryIssuanceProcesses(IssuerService issuerService, IssuanceProcessStore store) {

            var process = createIssuanceProcess(issuer);
            store.save(process);

            issuerService.getAdminEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(issuer, issuerService))
                    .body(QuerySpec.Builder.newInstance()
                            .sortField("id")
                            .sortOrder(SortOrder.ASC)
                            .filter(new Criterion("holderId", "=", process.getHolderId()))
                            .build())
                    .post("/v1/participants/%s/issuanceprocesses/query".formatted(issuer))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .body("size()", equalTo(1))
                    .body("[0].id", equalTo(process.getId()))
                    .body("[0].participantContextId", equalTo(process.getParticipantContextId()))
                    .body("[0].holderPid", equalTo(process.getHolderPid()))
                    .body("[0].claims", equalTo(process.getClaims()))
                    .body("[0].credentialDefinitions", equalTo(process.getCredentialDefinitions()))
                    .body("[0].state", equalTo(process.stateAsString()))
                    .body("[0].holderId", equalTo(process.getHolderId()));

        }

        @Test
        void queryIssuanceProcesses_notAuthorized(IssuerService issuerService, IssuanceProcessStore store) {
            issuerService.createParticipant(issuer);

            var process = createIssuanceProcess(issuer);
            store.save(process);

            issuerService.getAdminEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(issuer2, issuerService))
                    .body(QuerySpec.Builder.newInstance()
                            .sortField("id")
                            .sortOrder(SortOrder.ASC)
                            .filter(new Criterion("holderId", "=", process.getHolderId()))
                            .build())
                    .post("/v1/participants/%s/issuanceprocesses/query".formatted(issuer))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);

        }

        protected abstract Header authorizeUser(String participantContextId, IssuerService issuerService);

        private IssuanceProcess createIssuanceProcess(String participantContextId) {
            return IssuanceProcess.Builder.newInstance()
                    .id(UUID.randomUUID().toString())
                    .state(IssuanceProcessStates.DELIVERED.code())
                    .holderId("test-participant")
                    .participantContextId(participantContextId)
                    .holderPid(UUID.randomUUID().toString())
                    .claims(Map.of("test-claim", "test-value"))
                    .credentialDefinitions(List.of("test-cred-def"))
                    .credentialFormats(Map.of("test-format", CredentialFormat.VC1_0_JWT))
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

        @Override
        protected Header authorizeUser(String participantContextId, IssuerService issuerService) {
            return authorizeTokenBased(participantContextId, issuerService);
        }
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

        @Override
        protected Header authorizeUser(String participantContextId, IssuerService issuerService) {
            return authorizeTokenBased(participantContextId, issuerService);
        }
    }

    @Nested
    @EndToEndTest
    class InMemoryOauth2 extends Tests {

        static final String ISSUER = "issuer";

        @Order(0)
        @RegisterExtension
        static final OauthServerEndToEndExtension OAUTH_2_EXTENSION = OauthServerEndToEndExtension.Builder.newInstance()
                .issuer(ISSUER)
                .signingKeyId("signing-key-id")
                .build();

        @RegisterExtension
        static final RuntimeExtension ISSUER_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
                .name(ISSUER_RUNTIME_NAME)
                .modules(DefaultRuntimes.Issuer.MODULES_OAUTH2)
                .endpoints(DefaultRuntimes.Issuer.ENDPOINTS.build())
                .configurationProvider(DefaultRuntimes.Issuer::config)
                .configurationProvider(OAUTH_2_EXTENSION::getConfig)
                .paramProvider(IssuerService.class, IssuerService::forContext)
                .build();


        @Override
        protected Header authorizeUser(String participantContextId, IssuerService issuerService) {
            return authorizeOauth2(participantContextId, issuerService, OAUTH_2_EXTENSION.getAuthServer());
        }
    }

    @Nested
    @PostgresqlIntegrationTest
    class PostgresOauth2 extends Tests {
        static final String ISSUER = "issuer";

        @Order(0)
        @RegisterExtension
        static final OauthServerEndToEndExtension OAUTH_2_EXTENSION = OauthServerEndToEndExtension.Builder.newInstance()
                .issuer(ISSUER)
                .signingKeyId("signing-key-id")
                .build();

        @Order(0)
        @RegisterExtension
        static final SharedPostgresqlEndToEndExtension POSTGRESQL_EXTENSION = new SharedPostgresqlEndToEndExtension();
        @Order(2)
        @RegisterExtension
        static final RuntimeExtension ISSUER_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
                .name(ISSUER_RUNTIME_NAME)
                .modules(DefaultRuntimes.Issuer.SQL_OAUTH2_MODULES)
                .endpoints(DefaultRuntimes.Issuer.ENDPOINTS.build())
                .configurationProvider(DefaultRuntimes.Issuer::config)
                .configurationProvider(OAUTH_2_EXTENSION::getConfig)
                .configurationProvider(() -> POSTGRESQL_EXTENSION.configFor(ISSUER))
                .paramProvider(IssuerService.class, IssuerService::forContext)
                .build();
        @Order(1)
        @RegisterExtension
        static final BeforeAllCallback POSTGRES_CONTAINER_STARTER = context -> {
            POSTGRESQL_EXTENSION.createDatabase(ISSUER, "issuerservice");
        };


        @Override
        protected Header authorizeUser(String participantContextId, IssuerService issuerService) {
            return authorizeOauth2(participantContextId, issuerService, OAUTH_2_EXTENSION.getAuthServer());
        }
    }
}
