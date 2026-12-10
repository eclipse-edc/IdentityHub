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
 *       Metaform Systems Inc. - unique participant context IDs per test
 *
 */

package org.eclipse.edc.identityhub.tests;

import io.restassured.http.ContentType;
import io.restassured.http.Header;
import io.restassured.response.Response;
import io.restassured.response.ValidatableResponse;
import org.eclipse.edc.api.authentication.OauthServerEndToEndExtension;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.tests.fixtures.DefaultRuntimes;
import org.eclipse.edc.identityhub.tests.fixtures.SharedPostgresqlEndToEndExtension;
import org.eclipse.edc.identityhub.tests.fixtures.issuerservice.IssuerService;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.CredentialDefinitionService;
import org.eclipse.edc.issuerservice.spi.issuance.model.AttestationDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialRuleDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.MappingDefinition;
import org.eclipse.edc.junit.annotations.EndToEndTest;
import org.eclipse.edc.junit.annotations.PostgresqlIntegrationTest;
import org.eclipse.edc.junit.extensions.ComponentRuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.identityhub.tests.TestData.ISSUER_RUNTIME_NAME;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeOauth2;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeTokenBased;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.hamcrest.Matchers.containsString;

@SuppressWarnings("JUnitMalformedDeclaration")
public class CredentialDefinitionApiEndToEndTest {
    abstract static class Tests {

        private final String user = "user-" + UUID.randomUUID();

        // the participant context must exist before any issuer data is stored for it
        @BeforeEach
        void createParticipant(IssuerService issuerService) {
            issuerService.createParticipant(user);
        }

        @AfterEach
        void teardown(CredentialDefinitionService service, IdentityHubParticipantContextService pcService) {
            service.queryCredentialDefinitions(QuerySpec.none()).getContent()
                    .forEach(p -> service.deleteCredentialDefinition(p.getParticipantContextId(), p.getId()).getContent());

            pcService.query(QuerySpec.none()).getContent()
                    .forEach(pc -> pcService.deleteParticipantContext(pc.getParticipantContextId()).getContent());
        }

        @Test
        void createCredentialDefinition(IssuerService issuer, CredentialDefinitionService service, AttestationDefinitionStore store) {

            store.create(AttestationDefinition.Builder.newInstance().id("user-attestation").attestationType("type").participantContextId(user).build());

            Map<String, Object> credentialRuleConfiguration = Map.of(
                    "claim", "onboarding.signedDocuments",
                    "operator", "eq",
                    "value", true);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("https://example.org/membership-credential-schema.json")
                    .credentialType("MembershipCredential")
                    .mapping(new MappingDefinition("input", "output", true))
                    .validity(1000)
                    .rule(new CredentialRuleDefinition("expression", credentialRuleConfiguration))
                    .attestation("user-attestation")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .additionalContext(List.of("https://www.w3.org/2018/credentials/examples/v1"))
                    .build();

            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(definition)
                    .post("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(201)
                    .header("Location", Matchers.endsWith("/credentialdefinitions/test-definition-id"));

            assertThat(service.findCredentialDefinitionById(definition.getParticipantContextId(), definition.getId())).isSucceeded()
                    .usingRecursiveComparison()
                    .ignoringFields("createdAt")
                    .isEqualTo(definition);
        }

        @ParameterizedTest
        @ValueSource(strings = { "vc99-unknown/jwt", "" })
        void createCredentialDefinition_whenProfileNotSupported(String profile, IssuerService issuer, CredentialDefinitionService service) {
            var definition = minimalDefinition("test-definition-id")
                    .profile(profile)
                    .build();

            createRequest(issuer, definition)
                    .then()
                    .statusCode(400)
                    .body(Matchers.containsString("DCP profile"));

            assertThat(service.findCredentialDefinitionById(user, "test-definition-id")).isFailed();
        }

        @Test
        void createCredentialDefinition_withoutProfile_whenSeveralProfilesSupported(IssuerService issuer, CredentialDefinitionService service) {
            var definition = minimalDefinition("test-definition-id")
                    .build();

            createRequest(issuer, definition)
                    .then()
                    .statusCode(400)
                    .body(Matchers.containsString("vc20-bssl/jwt"), Matchers.containsString("vc11-sl2021/jwt"));

            assertThat(service.findCredentialDefinitionById(user, "test-definition-id")).isFailed();
        }

        @Test
        void updateCredentialDefinition_whenProfileChanged(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);
            service.createCredentialDefinition(minimalDefinition("test-definition-id").profile("vc11-sl2021/jwt").build());

            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(minimalDefinition("test-definition-id").profile("vc20-bssl/jwt").build())
                    .put("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(400);

            assertThat(service.findCredentialDefinitionById(user, "test-definition-id")).isSucceeded()
                    .satisfies(definition -> assertThat(definition.getProfile()).isEqualTo("vc11-sl2021/jwt"));
        }

        @Test
        void updateCredentialDefinition_withoutProfile_shouldKeepProfile(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);
            service.createCredentialDefinition(minimalDefinition("test-definition-id").profile("vc20-bssl/jwt").build());

            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(minimalDefinition("test-definition-id").credentialType("OtherCredential").build())
                    .put("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(200);

            assertThat(service.findCredentialDefinitionById(user, "test-definition-id")).isSucceeded()
                    .satisfies(definition -> {
                        assertThat(definition.getCredentialType()).isEqualTo("OtherCredential");
                        assertThat(definition.getProfile()).isEqualTo("vc20-bssl/jwt");
                    });
        }

        @Test
        void getDcpProfiles(IssuerService issuer) {
            issuer.createParticipant(user);

            issuer.getAdminEndpoint().baseRequest()
                    .header(authorizeUser(user, issuer))
                    .get("/v1/dcp-profiles")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .body("name", Matchers.contains("vc20-bssl/jwt", "vc11-sl2021/jwt"))
                    .body("format", Matchers.contains("VC2_0_JOSE", "VC1_0_JWT"))
                    .body("statusListType", Matchers.contains("BitstringStatusListEntry", "StatusList2021Entry"))
                    .body("enabled", Matchers.contains(true, true));
        }

        @Test
        void getDcpProfiles_whenNotAuthenticated(IssuerService issuer) {
            issuer.getAdminEndpoint().baseRequest()
                    .get("/v1/dcp-profiles")
                    .then()
                    .statusCode(401);
        }

        private CredentialDefinition.Builder minimalDefinition(String id) {
            return CredentialDefinition.Builder.newInstance()
                    .id(id)
                    .jsonSchema("{}")
                    .jsonSchemaUrl("https://example.org/membership-credential-schema.json")
                    .credentialType("MembershipCredential")
                    .participantContextId(user);
        }

        private Response createRequest(IssuerService issuer, CredentialDefinition definition) {
            return issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(definition)
                    .post("/v1/participants/%s/credentialdefinitions".formatted(user));
        }

        @Test
        void createCredentialDefinition_whenRuleValidationFails(IssuerService issuer, AttestationDefinitionStore store) {


            store.create(AttestationDefinition.Builder.newInstance().id("test-attestation").attestationType("type").participantContextId("participantContextId").build());

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("https://example.org/membership-credential-schema.json")
                    .credentialType("MembershipCredential")
                    .mapping(new MappingDefinition("input", "output", true))
                    .validity(1000)
                    .rule(new CredentialRuleDefinition("notFound", Map.of()))
                    .attestation("test-attestation")
                    .participantContextId("participantContextId")
                    .profile("vc11-sl2021/jwt")
                    .build();

            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(definition)
                    .post("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(400);

        }

        @Test
        void createCredentialDefinition_whenMappingOutputIsReserved(IssuerService issuer, CredentialDefinitionService service, AttestationDefinitionStore store) {

            store.create(AttestationDefinition.Builder.newInstance().id("user-attestation").attestationType("type").participantContextId(user).build());

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("https://example.org/membership-credential-schema.json")
                    .credentialType("MembershipCredential")
                    .mapping(new MappingDefinition("input", "credentialStatus", true))
                    .validity(1000)
                    .attestation("user-attestation")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();

            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(definition)
                    .post("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(400);

            assertThat(service.findCredentialDefinitionById(user, "test-definition-id")).isFailed();
        }

        @ParameterizedTest
        @ValueSource(strings = { "not a url", "", "example.org/context", "https://www.w3.org/2018/credentials/v1", "https://www.w3.org/ns/credentials/v2" })
        void createCredentialDefinition_whenAdditionalContextIsInvalid(String context, IssuerService issuer, CredentialDefinitionService service, AttestationDefinitionStore store) {

            store.create(AttestationDefinition.Builder.newInstance().id("user-attestation").attestationType("type").participantContextId(user).build());

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("https://example.org/membership-credential-schema.json")
                    .credentialType("MembershipCredential")
                    .additionalContext(List.of("https://www.w3.org/2018/credentials/examples/v1", context))
                    .validity(1000)
                    .attestation("user-attestation")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();

            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(definition)
                    .post("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(400)
                    .body(containsString("Additional contexts"));

            assertThat(service.findCredentialDefinitionById(user, "test-definition-id")).isFailed();
        }

        @Test
        void createCredentialDefinition_whenExists(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);
            service.createCredentialDefinition(credentialDefinition("test-definition-id", user));

            createCredentialDefinition(issuer, "test-definition-id")
                    .statusCode(409);
        }

        @Test
        void createCredentialDefinition_whenIdExistsInOtherParticipantContext(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);
            service.createCredentialDefinition(credentialDefinition("test-definition-id", "participantContextId"));

            // IDs are only unique within a participant context, so another participant context's ID can be used
            createCredentialDefinition(issuer, "test-definition-id")
                    .statusCode(201);

            assertThat(service.findCredentialDefinitionById(user, "test-definition-id")).isSucceeded()
                    .extracting(CredentialDefinition::getCredentialType).isEqualTo("MembershipCredential");
            assertThat(service.findCredentialDefinitionById("participantContextId", "test-definition-id")).isSucceeded()
                    .extracting(CredentialDefinition::getCredentialType).isEqualTo("MyType");
        }

        private CredentialDefinition credentialDefinition(String id, String participantContextId) {
            return CredentialDefinition.Builder.newInstance()
                    .id(id)
                    .jsonSchema("{}")
                    .jsonSchemaUrl("https://example.org/membership-credential-schema.json")
                    .credentialType("MyType")
                    .participantContextId(participantContextId)
                    .profile("vc11-sl2021/jwt")
                    .build();
        }

        private ValidatableResponse createCredentialDefinition(IssuerService issuer, String id) {
            return issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body("""
                            {
                              "id": "%s",
                              "credentialType": "MembershipCredential",
                              "jsonSchema": "{}",
                              "jsonSchemaUrl": "https://example.org/membership-credential-schema.json",
                              "profile": "vc11-sl2021/jwt"
                            }
                            """.formatted(id))
                    .post("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .log().ifValidationFails();
        }

        @Test
        void createCredentialDefinition_whenMissingFields(IssuerService issuer) {
            issuer.createParticipant(user);

            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body("""
                            {
                              "id": "test-definition-id"
                            }
                            """)
                    .post("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(400);
        }

        @Test
        void createCredentialDefinition_whenMissingAttestations(IssuerService issuer) {
            issuer.createParticipant(user);

            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body("""
                            {
                              "id": "test-definition-id",
                              "credentialType": "MembershipCredential",
                              "jsonSchema": "{}",
                              "jsonSchemaUrl": "https://example.org/membership-credential-schema.json",
                              "profile": "vc11-sl2021/jwt",
                              "attestations": ["notfound"]
                            }
                            """)
                    .post("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(400)
                    .body("[0].message", containsString("notfound"));
        }


        @Test
        void queryCredentialDefinitions(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();

            service.createCredentialDefinition(definition);

            var res = issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(QuerySpec.Builder.newInstance().filter(new Criterion("credentialType", "=", "MembershipCredential")).build())
                    .post("/v1/participants/%s/credentialdefinitions/query".formatted(user))
                    .then()
                    .statusCode(200)
                    .body(Matchers.notNullValue())
                    .extract().body().as(CredentialDefinition[].class);

            assertThat(res).hasSize(1).allSatisfy(d -> assertThat(definition).usingRecursiveComparison().isEqualTo(d));
        }

        @Test
        void queryCredentialDefinitions_noResult_whenNotAuthorized(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId("anotherUser")
                    .profile("vc11-sl2021/jwt")
                    .build();

            service.createCredentialDefinition(definition);

            var res = issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(QuerySpec.Builder.newInstance().filter(new Criterion("id", "=", definition.getId())).build())
                    .post("/v1/participants/%s/credentialdefinitions/query".formatted(user))
                    .then()
                    .statusCode(200)
                    .body(Matchers.notNullValue())
                    .extract().body().as(CredentialDefinition[].class);

            assertThat(res).isEmpty();
        }

        @Test
        void queryCredentialDefinitions_noResult(IssuerService issuer) {
            issuer.createParticipant(user);

            var res = issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(QuerySpec.Builder.newInstance().filter(new Criterion("id", "=", "test-credential-definition-id")).build())
                    .post("/v1/participants/%s/credentialdefinitions/query".formatted(user))
                    .then()
                    .statusCode(200)
                    .body(Matchers.notNullValue())
                    .extract().body().as(CredentialDefinition[].class);

            assertThat(res).isEmpty();
        }

        @Test
        void getById(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();

            service.createCredentialDefinition(definition);

            var res = issuer.getAdminEndpoint().baseRequest()
                    .header(authorizeUser(user, issuer))
                    .get("/v1/participants/%s/credentialdefinitions/test-credential-definition-id".formatted(user))
                    .then()
                    .statusCode(200)
                    .body(Matchers.notNullValue())
                    .extract().body().as(CredentialDefinition.class);

            assertThat(res).usingRecursiveComparison().isEqualTo(definition);
        }

        @Test
        void getById_whenWrongOwner(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId("anotherUser")
                    .profile("vc11-sl2021/jwt")
                    .build();

            service.createCredentialDefinition(definition);

            issuer.getAdminEndpoint().baseRequest()
                    .header(authorizeUser(user, issuer))
                    .get("/v1/participants/%s/credentialdefinitions/test-credential-definition-id".formatted(user))
                    .then()
                    .statusCode(404);

        }

        @Test
        void getById_whenNotAuthorized(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();

            service.createCredentialDefinition(definition);

            issuer.getAdminEndpoint().baseRequest()
                    .header(authorizeUser("anotherUser", issuer))
                    .get("/v1/participants/%s/credentialdefinitions/test-credential-definition-id".formatted(user))
                    .then()
                    .statusCode(403);

        }

        @Test
        void getById_whenNotFound(IssuerService issuer) {
            issuer.createParticipant(user);


            issuer.getAdminEndpoint().baseRequest()
                    .header(authorizeUser(user, issuer))
                    .get("/v1/participants/%s/credentialdefinitions/test-credential-definition-id".formatted(user))
                    .then()
                    .statusCode(404);
        }


        @Test
        void updateCredentialDefinition(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();

            service.createCredentialDefinition(definition);

            definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();

            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(definition)
                    .put("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(200);

            var updatedDefinition = service.findCredentialDefinitionById(definition.getParticipantContextId(), definition.getId()).getContent();

            assertThat(updatedDefinition).usingRecursiveComparison()
                    .ignoringFields("createdAt")
                    .isEqualTo(definition);
        }

        @Test
        void updateCredentialDefinition_whenNotFound(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();


            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(definition)
                    .put("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(404);

        }

        @Test
        void updateCredentialDefinition_whenParticipantDoesNotOwnResource(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId("participantContextId")
                    .profile("vc11-sl2021/jwt")
                    .build();

            service.createCredentialDefinition(definition);

            definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId("participantContextId")
                    .profile("vc11-sl2021/jwt")
                    .build();

            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser(user, issuer))
                    .body(definition)
                    .put("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(404);

        }


        @Test
        void updateCredentialDefinition_whenNotAuthorized(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();

            service.createCredentialDefinition(definition);

            definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();

            issuer.getAdminEndpoint().baseRequest()
                    .contentType(ContentType.JSON)
                    .header(authorizeUser("anotherUser", issuer))
                    .body(definition)
                    .put("/v1/participants/%s/credentialdefinitions".formatted(user))
                    .then()
                    .statusCode(403);

        }

        @Test
        void deleteCredentialDefinition(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();

            service.createCredentialDefinition(definition);

            issuer.getAdminEndpoint().baseRequest()
                    .header(authorizeUser(user, issuer))
                    .delete("/v1/participants/%s/credentialdefinitions/test-credential-definition-id".formatted(user))
                    .then()
                    .statusCode(204);

            assertThat(service.findCredentialDefinitionById(definition.getParticipantContextId(), definition.getId())).isFailed();

        }

        @Test
        void deleteCredentialDefinition_whenNotExists(IssuerService issuer) {
            issuer.createParticipant(user);


            issuer.getAdminEndpoint().baseRequest()
                    .header(authorizeUser(user, issuer))
                    .delete("/v1/participants/%s/credentialdefinitions/test-credential-definition-id".formatted(user))
                    .then()
                    .statusCode(404);

        }

        @Test
        void deleteCredentialDefinition_whenNotAuthorized(IssuerService issuer, CredentialDefinitionService service) {
            issuer.createParticipant(user);

            var definition = CredentialDefinition.Builder.newInstance()
                    .id("test-credential-definition-id")
                    .jsonSchema("{}")
                    .jsonSchemaUrl("http://example.com/schema")
                    .credentialType("MembershipCredential")
                    .participantContextId(user)
                    .profile("vc11-sl2021/jwt")
                    .build();

            service.createCredentialDefinition(definition);

            issuer.getAdminEndpoint().baseRequest()
                    .header(authorizeUser("another-user", issuer))
                    .delete("/v1/participants/%s/credentialdefinitions/test-credential-definition-id".formatted(user))
                    .then()
                    .statusCode(403);

        }

        protected abstract Header authorizeUser(String participantContextId, IssuerService issuerService);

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
