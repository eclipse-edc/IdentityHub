/*
 *  Copyright (c) 2023 Bayerische Motoren Werke Aktiengesellschaft (BMW AG)
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Bayerische Motoren Werke Aktiengesellschaft (BMW AG) - initial API and implementation
 *       Cofinity-X - Improvements for VC DataModel 2.0
 *       Metaform Systems, Inc. - apply the migration scripts with Flyway
 *
 */

package org.eclipse.edc.identityhub.tests;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.SignedJWT;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.eclipse.edc.iam.decentralizedclaims.sts.spi.store.StsAccountStore;
import org.eclipse.edc.iam.did.spi.resolution.DidPublicKeyResolver;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialStatus;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.RevocationServiceRegistry;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.spi.did.store.DidResourceStore;
import org.eclipse.edc.identityhub.spi.keypair.KeyPairService;
import org.eclipse.edc.identityhub.spi.keypair.store.KeyPairResourceStore;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.identityhub.spi.transformation.DiscriminatorMappingRegistry;
import org.eclipse.edc.identityhub.spi.transformation.ScopeMappingRegistry;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VcStatus;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.identityhub.tests.fixtures.DefaultRuntimes;
import org.eclipse.edc.identityhub.tests.fixtures.SharedPostgresqlEndToEndExtension;
import org.eclipse.edc.identityhub.tests.fixtures.TestData;
import org.eclipse.edc.identityhub.tests.fixtures.credentialservice.IdentityHub;
import org.eclipse.edc.jsonld.util.JacksonJsonLd;
import org.eclipse.edc.junit.annotations.EndToEndTest;
import org.eclipse.edc.junit.annotations.PostgresqlIntegrationTest;
import org.eclipse.edc.junit.extensions.ComponentRuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.security.Vault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static io.restassured.http.ContentType.JSON;
import static jakarta.ws.rs.core.HttpHeaders.AUTHORIZATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.iam.decentralizedclaims.spi.DcpConstants.DSPACE_DCP_V_1_0_CONTEXT;
import static org.eclipse.edc.iam.did.spi.document.VerificationRelationship.CAPABILITY_INVOCATION;
import static org.eclipse.edc.identityhub.tests.fixtures.RawCredentials.rawCredential;
import static org.eclipse.edc.identityhub.tests.fixtures.TestData.IH_RUNTIME_NAME;
import static org.eclipse.edc.identityhub.tests.fixtures.TestData.VC_EXAMPLE;
import static org.eclipse.edc.identityhub.tests.fixtures.TestData.VC_EXAMPLE_2;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.JwtCreationUtil.CONSUMER_DID;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.JwtCreationUtil.CONSUMER_KEY;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.JwtCreationUtil.PROVIDER_DID;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.JwtCreationUtil.PROVIDER_KEY;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.JwtCreationUtil.TEST_SCOPE;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.JwtCreationUtil.generateJwt;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.JwtCreationUtil.generateSiToken;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.VerifiableCredentialTestUtil.generateEcKey;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SuppressWarnings("JUnitMalformedDeclaration")
public class PresentationApiEndToEndTest {

    abstract static class Tests {

        protected static final DidPublicKeyResolver DID_PUBLIC_KEY_RESOLVER = mock();
        protected static final RevocationServiceRegistry REVOCATION_LIST_REGISTRY = mock();
        private static final String VALID_QUERY_WITH_SCOPE_TEMPLATE = """
                {
                  "@context": [
                    "https://identity.foundation/presentation-exchange/submission/v1",
                     "%s"
                  ],
                  "@type": "PresentationQueryMessage",
                  "scope":[
                    "org.eclipse.dspace.dcp.vc.type:AlumniCredential:read"
                  ]
                }
                """;
        private static final String VALID_QUERY_WITH_FQCT_SCOPE_TEMPLATE = """
                {
                  "@context": [
                    "https://identity.foundation/presentation-exchange/submission/v1",
                     "%s"
                  ],
                  "@type": "PresentationQueryMessage",
                  "scope":[
                    "%s"
                  ]
                }
                """;
        private static final String VALID_QUERY_WITH_SCOPE = VALID_QUERY_WITH_SCOPE_TEMPLATE.formatted("https://w3id.org/dspace-dcp/v1.0/dcp.jsonld");
        private static final String VALID_QUERY_WITH_ADDITIONAL_SCOPE = """
                {
                  "@context": [
                    "https://identity.foundation/presentation-exchange/submission/v1",
                    "https://w3id.org/dspace-dcp/v1.0/dcp.jsonld"
                  ],
                  "@type": "PresentationQueryMessage",
                  "scope":[
                    "org.eclipse.dspace.dcp.vc.type:AlumniCredential:read",
                    "org.eclipse.dspace.dcp.vc.type:SuperSecretCredential:*"
                  ]
                }
                """;
        private static final String TEST_PARTICIPANT_CONTEXT_ID = "consumer";
        private static final ObjectMapper OBJECT_MAPPER = JacksonJsonLd.createObjectMapper().rebuild()
                .enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
                .enable(DeserializationFeature.ACCEPT_EMPTY_ARRAY_AS_NULL_OBJECT)
                .build();


        @BeforeEach
        void setup(IdentityHub identityHub) {
            createParticipant(identityHub);
        }

        @AfterEach
        void teardown(IdentityHubParticipantContextService contextService, DidResourceStore didResourceStore, KeyPairResourceStore keyPairResourceStore, CredentialStore store, StsAccountStore accountStore) {
            // purge all participant contexts

            contextService.query(QuerySpec.none()).getContent()
                    .forEach(pc -> contextService.deleteParticipantContext(pc.getParticipantContextId()).getContent());

            didResourceStore.query(QuerySpec.none()).forEach(dr -> didResourceStore.deleteById(dr.getDid()).getContent());

            keyPairResourceStore.query(QuerySpec.none()).getContent()
                    .forEach(kpr -> keyPairResourceStore.deleteById(kpr.getId()).getContent());

            // purge all VCs
            store.query(QuerySpec.none())
                    .map(creds -> creds.stream().map(cred -> store.deleteById(cred.getParticipantContextId(), cred.getId())).toList())
                    .orElseThrow(f -> new RuntimeException(f.getFailureDetail()));

            accountStore.findAll(QuerySpec.none())
                    .forEach(sts -> accountStore.deleteById(sts.getId()).getContent());
        }

        @Test
        void query_tokenNotPresent_shouldReturn401(IdentityHub identityHub) {

            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType("application/json")
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(401)
                    .extract().body().asString();
        }

        @Test
        void query_bodyTooLarge_shouldReturn413(IdentityHub identityHub) {
            var body = "{\"key\":\"%s\"}".formatted("x".repeat(6 * 1024 * 1024));

            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType("application/json")
                    .header(AUTHORIZATION, "Bearer token")
                    // let the server reject the request before the body is sent, otherwise the client sees a connection reset
                    .header("Expect", "100-continue")
                    .body(body)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(413);
        }

        @Test
        void query_chunkedBodyTooLarge_shouldReturn413(IdentityHub identityHub) throws Exception {
            var body = "{\"key\":\"%s\"}".formatted("x".repeat(5 * 1024 * 1024 + 1024)).getBytes(StandardCharsets.UTF_8);
            var request = HttpRequest.newBuilder(URI.create("%s/v1/participants/%s/presentations/query".formatted(identityHub.getCredentialsEndpoint().getUrl(), TEST_PARTICIPANT_CONTEXT_ID)))
                    .header("Content-Type", "application/json")
                    .header(AUTHORIZATION, "Bearer token")
                    // no Content-Length header, the body is sent chunked
                    .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)))
                    .build();

            var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(413);
        }

        @Test
        void query_validationError_shouldReturn400(IdentityHub identityHub) throws JOSEException {
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var query = """
                    {
                      "@context": [
                        "https://identity.foundation/participants/test-participant/presentation-exchange/submission/v1",
                        "https://w3id.org/dspace-dcp/v1.0/dcp.jsonld"
                      ],
                      "@type": "PresentationQueryMessage"
                    }
                    """;
            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + generateSiToken())
                    .body(query)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(400)
                    .extract().body().asString();

        }

        @Test
        void query_unsupportedContext_shouldReturn400(IdentityHub identityHub) throws JOSEException {
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var query = """
                    {
                      "@context": [
                        "https://example.com/unknown-context.jsonld",
                        "https://w3id.org/dspace-dcp/v1.0/dcp.jsonld"
                      ],
                      "@type": "PresentationQueryMessage",
                      "scope": ["org.eclipse.edc.vc.type:SomeCredential:read"]
                    }
                    """;
            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + generateSiToken())
                    .body(query)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body("[0].message", equalTo("Invalid JSON-LD"));
        }

        @Test
        void query_tooManyScopes_shouldReturn400(IdentityHub identityHub) throws JOSEException {
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var scopes = IntStream.rangeClosed(1, 101)
                    .mapToObj("\"org.eclipse.dspace.dcp.vc.type:Credential%d:read\""::formatted)
                    .collect(Collectors.joining(","));
            var query = """
                    {
                      "@context": [
                        "https://w3id.org/dspace-dcp/v1.0/dcp.jsonld"
                      ],
                      "@type": "PresentationQueryMessage",
                      "scope": [%s]
                    }
                    """.formatted(scopes);
            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + generateSiToken())
                    .body(query)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body("[0].message", containsString("Must not contain more than 100 scopes, but contained 101."));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "[{ \"@id\": \"urn:x\" }]",
                "[\"org.eclipse.dspace.dcp.vc.type:AlumniCredential:read\", { \"@id\": \"urn:x\" }]",
                "[{ \"@value\": \"org.eclipse.dspace.dcp.vc.type:AlumniCredential:read\", \"@type\": \"urn:x\" }, { \"@id\": \"urn:x\" }]",
                "[{}]",
                "[null]",
                "[1]",
                "[true]",
                "[\"\"]",
                "[\" \"]",
                "[\"   \"]",
                "[\"org.eclipse.dspace.dcp.vc.type:AlumniCredential:read\", \" \"]",
                "[]",
                "[\" org.eclipse.dspace.dcp.vc.type:AlumniCredential:read\"]",
                "[\"org.eclipse.dspace.dcp.vc.type:AlumniCredential:read \"]",
                "[\"org.eclipse.dspace.dcp.vc.type:AlumniCredential:read  org.eclipse.dspace.dcp.vc.type:AlumniCredential:read\"]"
        })
        void query_invalidScope_shouldReturn400(String scope, IdentityHub identityHub, CredentialStore store) throws JOSEException, JacksonException {
            storeCredential(TestData.VC_EXAMPLE, CredentialFormat.VC1_0_JWT, store);
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var query = """
                    {
                      "@context": [
                        "https://w3id.org/dspace-dcp/v1.0/dcp.jsonld"
                      ],
                      "@type": "PresentationQueryMessage",
                      "scope": %s
                    }
                    """.formatted(scope);
            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + generateSiToken())
                    .body(query)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400);
        }

        @Test
        void query_withPresentationDefinition_shouldReturn501(IdentityHub identityHub) throws JOSEException {
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var query = """
                    {
                      "@context": [
                        "https://identity.foundation/presentation-exchange/submission/v1",
                        "https://w3id.org/dspace-dcp/v1.0/dcp.jsonld"
                      ],
                      "@type": "PresentationQueryMessage",
                      "presentationDefinition":{
                        "id": "presentation1",
                            "input_descriptors": [
                            ]
                      }
                    }
                    """;
            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + generateSiToken())
                    .body(query)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(501)
                    .extract().body().asString();
        }

        @Test
        void query_tokenVerificationFails_shouldReturn401(IdentityHub identityHub) throws JOSEException {


            var spoofedKey = new ECKeyGenerator(Curve.P_256).keyID("did:web:provider#key1").generate();
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(spoofedKey.toPublicKey()));

            var token = generateSiToken();
            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(401)
                    .log().ifValidationFails()
                    .body("[0].type", equalTo("AuthenticationFailed"))
                    .body("[0].message", equalTo("ID token verification failed"));
        }

        @Test
        void query_participantNotFound_shouldReturn401(IdentityHub identityHub) throws JOSEException {
            var token = generateSiToken();
            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE)
                    .post("/v1/participants/%s/presentations/query".formatted("unknown-participant"))
                    .then()
                    .log().ifValidationFails()
                    // answered like a failed token verification, so the participant's existence cannot be told
                    .statusCode(401)
                    .body("[0].type", equalTo("AuthenticationFailed"))
                    .body("[0].message", equalTo("ID token verification failed"));
        }

        @Test
        void query_spoofedKeyId_shouldReturn401(IdentityHub identityHub) throws JOSEException {
            var spoofedKey = generateEcKey("did:web:spoofed#key1");

            var accessToken = generateJwt(CONSUMER_DID, CONSUMER_DID, PROVIDER_DID, Map.of("scope", TEST_SCOPE), CONSUMER_KEY);
            var token = generateJwt(CONSUMER_DID, PROVIDER_DID, PROVIDER_DID, Map.of("client_id", PROVIDER_DID, "token", accessToken), spoofedKey);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:spoofed#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(spoofedKey.toPublicKey()));

            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(401)
                    .log().ifValidationFails()
                    .body("[0].type", equalTo("AuthenticationFailed"))
                    .body("[0].message", equalTo("ID token verification failed"));

        }

        @Test
        void query_proofOfPossessionFails_shouldReturn401(IdentityHub identityHub) throws JOSEException {

            var accessToken = generateJwt(CONSUMER_DID, CONSUMER_DID, "mismatching", Map.of("scope", TEST_SCOPE), CONSUMER_KEY);
            var token = generateJwt(CONSUMER_DID, PROVIDER_DID, PROVIDER_DID, Map.of("client_id", PROVIDER_DID, "token", accessToken), PROVIDER_KEY);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(401)
                    .log().ifValidationFails()
                    .body("[0].type", equalTo("AuthenticationFailed"))
                    .body("[0].message", equalTo("ID token verification failed"));

        }

        @Test
        void query_moreScopesThanAccessToken_shouldOnlyReturnPermittedCreds(IdentityHub identityHub, CredentialStore store) throws JOSEException, JacksonException {

            var token = generateSiToken();

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            storeCredential(VC_EXAMPLE, CredentialFormat.VC1_0_JWT, store);

            // create another credential in the store
            storeCredential(VC_EXAMPLE_2, CredentialFormat.VC1_0_JWT, store);


            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_ADDITIONAL_SCOPE)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifError()
                    .statusCode(200)
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("type", jsonValue -> assertThat(jsonValue.toString()).contains("PresentationResponseMessage"))
                    .hasEntrySatisfying("@context", jsonValue -> assertThat(jsonValue.asJsonArray()).hasSize(1))
                    .hasEntrySatisfying("presentation", jsonValue -> {
                        assertThat(vpTokensExtractor(jsonValue)).hasSize(1)
                                .first()
                                .satisfies(vpToken -> {
                                    assertThat(vpToken).isNotNull();
                                    assertThat(extractCredentials(vpToken)).hasSize(1).allSatisfy(vc -> assertThat(vc.getType()).contains("VerifiableCredential", "AlumniCredential"));
                                });
                    });
        }

        @Test
        void query_success_noCredentials(IdentityHub identityHub) throws JOSEException {

            var token = generateSiToken();

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("type", jsonValue -> assertThat(jsonValue.toString()).contains("PresentationResponseMessage"))
                    .hasEntrySatisfying("@context", jsonValue -> assertThat(jsonValue.asJsonArray()).hasSize(1));


            assertThat(vpTokensExtractor(response)).hasSize(0);
        }

        // test with both the fully-qualified-credential-type and the compact credential type
        @ParameterizedTest
        @ValueSource(strings = { "org.eclipse.dspace.dcp.vc.type:AlumniCredential:read", "org.eclipse.dspace.dcp.vc.type:https://example.org/2026/foo/bar#AlumniCredential:read" })
        void query_success_containsCredential(String scope, IdentityHub identityHub, CredentialStore store) throws JOSEException, JacksonException {

            storeCredential(VC_EXAMPLE, CredentialFormat.VC1_0_JWT, store);

            var token = generateSiToken(scope);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_FQCT_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT, scope))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("type", jsonValue -> assertThat(jsonValue.toString()).contains("PresentationResponseMessage"))
                    .hasEntrySatisfying("@context", jsonValue -> assertThat(jsonValue.asJsonArray()).hasSize(1))
                    .hasEntrySatisfying("presentation", jsonValue -> {
                        assertThat(vpTokensExtractor(jsonValue)).hasSize(1)
                                .first()
                                .satisfies(vpToken -> {
                                    assertThat(vpToken).isNotNull();
                                    assertThat(extractCredentials(vpToken)).isNotEmpty();
                                });
                    });

        }

        @Test
        void query_success_containsMultiplePresentations(IdentityHub identityHub, CredentialStore store) throws JOSEException, JacksonException {

            var cred = OBJECT_MAPPER.readValue(TestData.VC_EXAMPLE, VerifiableCredential.class);
            var res = VerifiableCredentialResource.Builder.newHolder()
                    .state(VcStatus.ISSUED)
                    .credential(new VerifiableCredentialContainer(rawCredential(TestData.VC_EXAMPLE, CredentialFormat.VC1_0_JWT), CredentialFormat.VC1_0_JWT, cred))
                    .issuerId("https://example.edu/issuers/565049")
                    .holderId("did:example:ebfeb1f712ebc6f1c276e12ec21")
                    .participantContextId(TEST_PARTICIPANT_CONTEXT_ID)
                    .build();
            store.create(res);

            var res1 = VerifiableCredentialResource.Builder.newHolder()
                    .state(VcStatus.ISSUED)
                    .credential(new VerifiableCredentialContainer(rawCredential(TestData.VC_EXAMPLE, CredentialFormat.VC2_0_JOSE), CredentialFormat.VC2_0_JOSE, cred))
                    .issuerId("https://example.edu/issuers/565049")
                    .holderId("did:example:ebfeb1f712ebc6f1c276e12ec21")
                    .participantContextId(TEST_PARTICIPANT_CONTEXT_ID)
                    .build();

            store.create(res1);

            var token = generateSiToken();

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("type", jsonValue -> assertThat(jsonValue.toString()).contains("PresentationResponseMessage"))
                    .hasEntrySatisfying("@context", jsonValue -> assertThat(jsonValue.asJsonArray()).hasSize(1))
                    .hasEntrySatisfying("presentation", jsonValue -> {
                        assertThat(jsonValue.getValueType()).isEqualTo(JsonValue.ValueType.ARRAY);
                        assertThat(jsonValue.asJsonArray()).hasSize(2);
                    });

        }

        @Test
        void query_success_containsEnvelopedCredential(IdentityHub identityHub, CredentialStore store) throws JOSEException, JacksonException {

            var cred = OBJECT_MAPPER.readValue(TestData.VC_EXAMPLE, VerifiableCredential.class);
            var res = VerifiableCredentialResource.Builder.newHolder()
                    .state(VcStatus.ISSUED)
                    .credential(new VerifiableCredentialContainer(TestData.JWT_VC_EXAMPLE, CredentialFormat.VC2_0_JOSE, cred))
                    .issuerId("https://example.edu/issuers/565049")
                    .holderId("did:example:ebfeb1f712ebc6f1c276e12ec21")
                    .participantContextId(TEST_PARTICIPANT_CONTEXT_ID)
                    .build();

            store.create(res);
            var token = generateSiToken();

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("type", jsonValue -> assertThat(jsonValue.toString()).contains("PresentationResponseMessage"))
                    .hasEntrySatisfying("@context", jsonValue -> assertThat(jsonValue.asJsonArray()).hasSize(1))
                    .hasEntrySatisfying("presentation", jsonValue -> {
                        assertThat(jsonValue.getValueType()).isEqualTo(JsonValue.ValueType.ARRAY);
                        var vpToken = jsonValue.asJsonArray().get(0).toString();
                        assertThat(vpToken).isNotNull();
                    });
        }

        @ParameterizedTest(name = "VcState code: {0}")
        @ValueSource(ints = { 600, 700, 800, 900 })
        void query_shouldFilterOutInvalidCreds(int vcStateCode, IdentityHub identityHub, CredentialStore store) throws JOSEException, JacksonException {

            // modify VC content, so that it becomes either not-yet-valid or expired
            var vcContent = TestData.VC_EXAMPLE;
            if (vcStateCode == VcStatus.EXPIRED.code()) {
                var expirationInPast = Instant.now().minus(1, ChronoUnit.DAYS).toString();
                vcContent = vcContent.replaceAll("\"expirationDate\": \"2999-01-01T19:23:24Z\",", "\"expirationDate\": \"" + expirationInPast + "\",");
            } else if (vcStateCode == VcStatus.NOT_YET_VALID.code()) {
                var futureIssuance = Instant.now().plus(1, ChronoUnit.DAYS).toString();
                vcContent = vcContent.replaceAll("\"issuanceDate\": \".*\",", "\"issuanceDate\": \"" + futureIssuance + "\",");
            }


            var cred = OBJECT_MAPPER.readValue(vcContent, VerifiableCredential.class);
            // inject a CredentialStatus object, that triggers the revocation check
            if (vcStateCode == VcStatus.SUSPENDED.code()) {
                cred.getCredentialStatus().add(new CredentialStatus("test-cred-stat-id", "StatusList2021Entry",
                        Map.of("statusListCredential", "https://university.example/credentials/status/3",
                                "statusPurpose", "suspension",
                                "statusListIndex", 69)));
                when(REVOCATION_LIST_REGISTRY.checkValidity(any(VerifiableCredential.class)))
                        .thenReturn(Result.failure("suspended"));
            }
            // create the credential in the store
            var res = VerifiableCredentialResource.Builder.newHolder()
                    .state(VcStatus.from(vcStateCode))
                    .credential(new VerifiableCredentialContainer(rawCredential(vcContent, CredentialFormat.VC1_0_JWT), CredentialFormat.VC1_0_JWT, cred))
                    .issuerId("https://example.edu/issuers/565049")
                    .holderId("did:example:ebfeb1f712ebc6f1c276e12ec21")
                    .participantContextId(TEST_PARTICIPANT_CONTEXT_ID)
                    .build();
            store.create(res);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var token = generateSiToken();

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifError()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("type", jsonValue -> assertThat(jsonValue.toString()).contains("PresentationResponseMessage"))
                    .hasEntrySatisfying("@context", jsonValue -> assertThat(jsonValue.asJsonArray()).hasSize(1));

            assertThat(vpTokensExtractor(response)).hasSize(0);
        }

        @Test
        void query_accessTokenKeyIdDoesNotBelongToParticipant_shouldReturn401(IdentityHub identityHub, CredentialStore store) throws JacksonException, JOSEException {

            createParticipant(identityHub, "attacker", generateEcKey("did:web:attacker#key-1"));

            storeCredential(VC_EXAMPLE, CredentialFormat.VC1_0_JWT, store);

            var token = generateSiToken();
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE)
                    // attempt to request the presentation for a different participant than the one who issued the access token
                    .post("/v1/participants/%s/presentations/query".formatted("attacker"))
                    .then()
                    .statusCode(401)
                    .log().ifValidationFails();

        }

        @Test
        void query_accessTokenSignedWithRevokedKey_shouldReturn401(IdentityHub identityHub, KeyPairService keyPairService, KeyPairResourceStore keyPairResourceStore, CredentialStore store) throws JacksonException, JOSEException {

            storeCredential(VC_EXAMPLE, CredentialFormat.VC1_0_JWT, store);

            var keyPair = keyPairResourceStore.query(QuerySpec.Builder.newInstance()
                            .filter(new Criterion("keyId", "=", CONSUMER_KEY.getKeyID()))
                            .build())
                    .orElseThrow(f -> new AssertionError(f.getFailureDetail()))
                    .stream().findFirst().orElseThrow();
            keyPairService.revokeKey(keyPair.getId(), null).orElseThrow(f -> new AssertionError(f.getFailureDetail()));

            var token = generateSiToken();
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE)
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(401)
                    .log().ifValidationFails();
        }

        @Test
        void query_accessTokenAudienceDoesNotBelongToParticipant_shouldReturn401(IdentityHub identityHub, CredentialStore store) throws JacksonException, JOSEException {

            var cred = OBJECT_MAPPER.readValue(TestData.VC_EXAMPLE, VerifiableCredential.class);
            var res = VerifiableCredentialResource.Builder.newHolder()
                    .state(VcStatus.ISSUED)
                    .credential(new VerifiableCredentialContainer(rawCredential(TestData.VC_EXAMPLE, CredentialFormat.VC1_0_JWT), CredentialFormat.VC1_0_JWT, cred))
                    .issuerId("https://example.edu/issuers/565049")
                    .holderId("did:example:ebfeb1f712ebc6f1c276e12ec21")
                    .participantContextId(TEST_PARTICIPANT_CONTEXT_ID)
                    .build();

            store.create(res);

            var accessToken = generateJwt("did:web:someone_else", "did:web:someone_else", PROVIDER_DID, Map.of("scope", TEST_SCOPE), CONSUMER_KEY);
            var token = generateJwt(CONSUMER_DID, PROVIDER_DID, PROVIDER_DID, Map.of("client_id", PROVIDER_DID, "token", accessToken), PROVIDER_KEY);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE)
                    // attempt to request the presentation for a different participant than the one who issued the access token
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(401)
                    .log().ifValidationFails()
                    .body("[0].message", equalTo("ID token verification failed"));
        }

        // test with both the fully-qualified-credential-type and the compact credential type
        @ParameterizedTest
        @ValueSource(strings = { "org.eclipse.dspace.dcp.vc.type:AlumniCredential:read", "org.eclipse.dspace.dcp.vc.type:https://example.org/2026/foo/bar#AlumniCredential:read" })
        void query_filterCredentialWithWrongUsage(String scope, IdentityHub identityHub, CredentialStore store) throws JacksonException, JOSEException {

            var cred = OBJECT_MAPPER.readValue(TestData.VC_EXAMPLE, VerifiableCredential.class);
            var res = VerifiableCredentialResource.Builder.newHolder()
                    .state(VcStatus.ISSUED)
                    .credential(new VerifiableCredentialContainer(rawCredential(TestData.VC_EXAMPLE, CredentialFormat.VC1_0_JWT), CredentialFormat.VC1_0_JWT, cred))
                    .issuerId("https://example.edu/issuers/565049")
                    .holderId("did:example:ebfeb1f712ebc6f1c276e12ec21")
                    .participantContextId(TEST_PARTICIPANT_CONTEXT_ID)
                    .build();

            store.create(res);


            var issuedCred = OBJECT_MAPPER.readValue(TestData.VC_EXAMPLE_2, VerifiableCredential.class);
            var resIssuanceTracker = VerifiableCredentialResource.Builder.newIssuanceTracker()
                    .state(VcStatus.ISSUED)
                    .credential(new VerifiableCredentialContainer(rawCredential(TestData.VC_EXAMPLE_2, CredentialFormat.VC1_0_JWT), CredentialFormat.VC1_0_JWT, issuedCred))
                    .issuerId("https://example.edu/issuers/565049")
                    .holderId("did:example:ebfeb1f712ebc6f1c276e12ec21")
                    .participantContextId(TEST_PARTICIPANT_CONTEXT_ID)
                    .build();
            store.create(resIssuanceTracker);

            var token = generateSiToken(scope);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("type", jsonValue -> assertThat(jsonValue.toString()).contains("PresentationResponseMessage"))
                    .hasEntrySatisfying("@context", jsonValue -> assertThat(jsonValue.asJsonArray()).hasSize(1))
                    .hasEntrySatisfying("presentation", jsonValue -> {
                        assertThat(vpTokensExtractor(jsonValue)).hasSize(1)
                                .first()
                                .satisfies(vpToken -> {
                                    assertThat(vpToken).isNotNull();
                                    assertThat(extractCredentials(vpToken)).hasSize(1);
                                });
                    });

        }

        @Test
        void query_whenTypeClash(IdentityHub identityHub, CredentialStore store) throws JacksonException, JOSEException {

            // both these credentials have the same type, but difference namespaces/contexts
            storeCredential(TestData.VC_EXAMPLE, CredentialFormat.VC1_0_JWT, store);
            storeCredential(TestData.VC_EXAMPLE_OTHER_NAMESPACE, CredentialFormat.VC1_0_JWT, store);

            var token = generateSiToken();

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("type", jsonValue -> assertThat(jsonValue.toString()).contains("PresentationResponseMessage"))
                    .hasEntrySatisfying("@context", jsonValue -> assertThat(jsonValue.asJsonArray()).hasSize(1))
                    .hasEntrySatisfying("presentation", jsonValue ->
                            assertThat(vpTokensExtractor(jsonValue)).hasSize(1)
                                    .first()
                                    .satisfies(vpToken -> {
                                        assertThat(vpToken).isNotNull();
                                        var credentials = extractCredentials(vpToken);
                                        assertThat(credentials).hasSize(2);
                                    }));
        }

        @Test
        void query_whenUsingFullyQualifiedType(IdentityHub identityHub, CredentialStore store) throws JacksonException, JOSEException {
            // both these credentials have the same type, but difference namespaces/contexts
            storeCredential(TestData.VC_EXAMPLE, CredentialFormat.VC1_0_JWT, store);
            storeCredential(TestData.VC_EXAMPLE_OTHER_NAMESPACE, CredentialFormat.VC1_0_JWT, store);

            var token = generateSiToken("org.eclipse.dspace.dcp.vc.type:https://example.org/2026/foo/bar#AlumniCredential:read");

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_FQCT_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT, "org.eclipse.dspace.dcp.vc.type:https://example.org/2026/foo/bar#AlumniCredential:read"))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("type", jsonValue -> assertThat(jsonValue.toString()).contains("PresentationResponseMessage"))
                    .hasEntrySatisfying("@context", jsonValue -> assertThat(jsonValue.asJsonArray()).hasSize(1))
                    .hasEntrySatisfying("presentation", jsonValue ->
                            assertThat(vpTokensExtractor(jsonValue)).hasSize(1)
                                    .first()
                                    .satisfies(vpToken -> {
                                        assertThat(vpToken).isNotNull();
                                        var credentials = extractCredentials(vpToken);
                                        assertThat(credentials).hasSize(1);
                                    }));
        }

        // tests that both the fully qualified and the compact credential type work
        @ParameterizedTest
        @ValueSource(strings = { "org.eclipse.dspace.dcp.vc.type:AlumniCredential:read", "org.eclipse.dspace.dcp.vc.type:https://example.org/2026/foo/bar#AlumniCredential:read" })
        void query_testScopesWithSingleCredential(String scope, IdentityHub identityHub, CredentialStore store) throws JacksonException, JOSEException {
            // both these credentials have the same type, but difference namespaces/contexts
            storeCredential(TestData.VC_EXAMPLE, CredentialFormat.VC1_0_JWT, store);

            var token = generateSiToken(scope);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_FQCT_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT, scope))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("type", jsonValue -> assertThat(jsonValue.toString()).contains("PresentationResponseMessage"))
                    .hasEntrySatisfying("@context", jsonValue -> assertThat(jsonValue.asJsonArray()).hasSize(1))
                    .hasEntrySatisfying("presentation", jsonValue ->
                            assertThat(vpTokensExtractor(jsonValue)).hasSize(1)
                                    .first()
                                    .satisfies(vpToken -> {
                                        assertThat(vpToken).isNotNull();
                                        var credentials = extractCredentials(vpToken);
                                        assertThat(credentials).hasSize(1);
                                    }));
        }

        // a type scope without an operation grants read access, so it is interchangeable with the forms that name one
        @ParameterizedTest(name = "access token scope {0}, requested scope {1}")
        @CsvSource({
                "org.eclipse.dspace.dcp.vc.type:AlumniCredential, org.eclipse.dspace.dcp.vc.type:AlumniCredential",
                "org.eclipse.dspace.dcp.vc.type:AlumniCredential, org.eclipse.dspace.dcp.vc.type:AlumniCredential:read",
                "org.eclipse.dspace.dcp.vc.type:AlumniCredential:read, org.eclipse.dspace.dcp.vc.type:AlumniCredential",
                "org.eclipse.dspace.dcp.vc.type:AlumniCredential:*, org.eclipse.dspace.dcp.vc.type:https://example.org/2026/foo/bar#AlumniCredential",
                "org.eclipse.dspace.dcp.vc.type:https://example.org/2026/foo/bar#AlumniCredential, org.eclipse.dspace.dcp.vc.type:AlumniCredential:all"
        })
        void query_typeScopeWithoutOperation(String accessTokenScope, String requestedScope, IdentityHub identityHub, CredentialStore store) throws JacksonException, JOSEException {
            storeCredential(TestData.VC_EXAMPLE, CredentialFormat.VC1_0_JWT, store);

            var token = generateSiToken(accessTokenScope);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_FQCT_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT, requestedScope))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("presentation", jsonValue ->
                            assertThat(vpTokensExtractor(jsonValue)).hasSize(1)
                                    .first()
                                    .satisfies(vpToken -> assertThat(extractCredentials(vpToken)).hasSize(1)));
        }

        // without an operation the scope still only covers its own credential type
        @Test
        void query_typeScopeWithoutOperation_ofOtherType_shouldNotReturnCredential(IdentityHub identityHub, CredentialStore store) throws JacksonException, JOSEException {
            storeCredential(TestData.VC_EXAMPLE, CredentialFormat.VC1_0_JWT, store);

            var token = generateSiToken("org.eclipse.dspace.dcp.vc.type:SuperSecretCredential");

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_FQCT_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT, "org.eclipse.dspace.dcp.vc.type:AlumniCredential"))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .extract().body().as(JsonObject.class);

            assertThat(vpTokensExtractor(response)).allSatisfy(vpToken -> assertThat(extractCredentials(vpToken)).isEmpty());
        }

        @Test
        void query_withDiscriminatorAlias(IdentityHub identityHub, CredentialStore store, DiscriminatorMappingRegistry mappingRegistry) throws JacksonException, JOSEException {
            // both these credentials have the same type, but difference namespaces/contexts
            var credResource = storeCredential(TestData.VC_EXAMPLE_OTHER_NAMESPACE, CredentialFormat.VC1_0_JWT, store);


            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var credential = credResource.getVerifiableCredential().credential();
            var context = credential.getContext().get(0);
            var type = credential.getType().get(0);
            var fqct = context + "#" + type;
            var alias = "MyCred";

            mappingRegistry.addMapping(alias, fqct);
            var token = generateSiToken("org.eclipse.dspace.dcp.vc.type:%s:read".formatted(alias));


            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_FQCT_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT, "org.eclipse.dspace.dcp.vc.type:%s:read".formatted(alias)))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("type", jsonValue -> assertThat(jsonValue.toString()).contains("PresentationResponseMessage"))
                    .hasEntrySatisfying("@context", jsonValue -> assertThat(jsonValue.asJsonArray()).hasSize(1))
                    .hasEntrySatisfying("presentation", jsonValue ->
                            assertThat(vpTokensExtractor(jsonValue)).hasSize(1)
                                    .first()
                                    .satisfies(vpToken -> {
                                        assertThat(vpToken).isNotNull();
                                        var credentials = extractCredentials(vpToken);
                                        assertThat(credentials).hasSize(1);
                                    }));
        }

        @Test
        void query_withDiscriminatorAlias_ofParticipant(IdentityHub identityHub, CredentialStore store, DiscriminatorMappingRegistry mappingRegistry) throws JacksonException, JOSEException {
            var credResource = storeCredential(TestData.VC_EXAMPLE_OTHER_NAMESPACE, CredentialFormat.VC1_0_JWT, store);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var credential = credResource.getVerifiableCredential().credential();
            var fqct = credential.getContext().get(0) + "#" + credential.getType().get(0);
            var alias = "MyParticipantCred";

            // the alias is only defined for the participant context that is queried
            mappingRegistry.addMapping(TEST_PARTICIPANT_CONTEXT_ID, alias, fqct);
            var scope = "org.eclipse.dspace.dcp.vc.type:%s:read".formatted(alias);
            var token = generateSiToken(scope);

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_FQCT_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT, scope))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("presentation", jsonValue ->
                            assertThat(vpTokensExtractor(jsonValue)).hasSize(1)
                                    .first()
                                    .satisfies(vpToken -> assertThat(extractCredentials(vpToken)).hasSize(1)));
        }

        @Test
        void query_withDiscriminatorAlias_ofOtherParticipant_shouldNotResolve(IdentityHub identityHub, CredentialStore store, DiscriminatorMappingRegistry mappingRegistry) throws JacksonException, JOSEException {
            var credResource = storeCredential(TestData.VC_EXAMPLE_OTHER_NAMESPACE, CredentialFormat.VC1_0_JWT, store);

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            var credential = credResource.getVerifiableCredential().credential();
            var fqct = credential.getContext().get(0) + "#" + credential.getType().get(0);
            var alias = "OtherParticipantCred";

            // the alias is defined by a different participant context, so it must not apply to the queried one
            mappingRegistry.addMapping("some-other-participant", alias, fqct);
            var scope = "org.eclipse.dspace.dcp.vc.type:%s:read".formatted(alias);
            var token = generateSiToken(scope);

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_FQCT_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT, scope))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(vpTokensExtractor(response)).hasSize(0);
        }

        /**
         * extracts a (potentially empty) list of verifiable credentials from a JWT-VP
         */
        @SuppressWarnings("unchecked")
        // a dataspace-specific discriminator of the DCP type alias, and a scope alias of the dataspace's own
        @ParameterizedTest
        @CsvSource({
                "'org\\.eclipse\\.dspace\\.dcp\\.vc\\.type:aurora\\.(.+):read', org.eclipse.dspace.dcp.vc.type:aurora.AlumniCredential:read",
                "'org\\.aurora\\.vc\\.type:(.+):read', org.aurora.vc.type:AlumniCredential:read"
        })
        void query_withScopeMapping_shouldSelectCredentialsOfIssuer(String pattern, String scope, IdentityHub identityHub, CredentialStore store, ScopeMappingRegistry scopeMappingRegistry)
                throws JacksonException, JOSEException {
            // two credentials of the same type from different issuers, e.g. the membership credentials of two dataspaces
            storeCredential(TestData.VC_EXAMPLE, CredentialFormat.VC1_0_JWT, store, "did:web:issuer.aurora.example");
            storeCredential(TestData.VC_EXAMPLE_OTHER_NAMESPACE, CredentialFormat.VC1_0_JWT, store, "did:web:issuer.borealis.example");

            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:consumer#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(CONSUMER_KEY.toPublicKey()));
            when(DID_PUBLIC_KEY_RESOLVER.resolveKey(eq("did:web:provider#key1"), eq(CAPABILITY_INVOCATION))).thenReturn(Result.success(PROVIDER_KEY.toPublicKey()));

            // the scopes of one dataspace select its credential type from its issuer only
            scopeMappingRegistry.addMapping(pattern, new Criterion("verifiableCredential.credential.type", "contains", "$1"));
            scopeMappingRegistry.addMapping(pattern, new Criterion("issuerId", "=", "did:web:issuer.aurora.example"));
            var token = generateSiToken(scope);

            var response = identityHub.getCredentialsEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(AUTHORIZATION, "Bearer " + token)
                    .body(VALID_QUERY_WITH_FQCT_SCOPE_TEMPLATE.formatted(DSPACE_DCP_V_1_0_CONTEXT, scope))
                    .post("/v1/participants/%s/presentations/query".formatted(TEST_PARTICIPANT_CONTEXT_ID))
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .extract().body().as(JsonObject.class);

            assertThat(response)
                    .hasEntrySatisfying("presentation", jsonValue ->
                            assertThat(vpTokensExtractor(jsonValue)).hasSize(1)
                                    .first()
                                    .satisfies(vpToken -> assertThat(extractCredentials(vpToken)).singleElement()
                                            .satisfies(credential -> assertThat(credential.getContext()).contains("https://example.org/2026/foo/bar"))));
        }

        private List<VerifiableCredential> extractCredentials(String vpToken) {
            try {
                var jwt = SignedJWT.parse(vpToken);
                var vpClaim = jwt.getJWTClaimsSet().getClaim("vp");
                if (vpClaim == null) return List.of();

                Map<String, Object> map = (Map<String, Object>) OBJECT_MAPPER.convertValue(vpClaim, Map.class);

                var credentials = (List<Object>) map.get("verifiableCredential");
                return credentials.stream().map(s -> {
                    if (s instanceof String vcJwt) {
                        // VCDM 1.1 JWT credentials carry the credential in their "vc" claim
                        try {
                            return OBJECT_MAPPER.convertValue(SignedJWT.parse(vcJwt).getJWTClaimsSet().getClaim("vc"), VerifiableCredential.class);
                        } catch (ParseException e) {
                            throw new RuntimeException(e);
                        }
                    } else {
                        return OBJECT_MAPPER.convertValue(s, VerifiableCredential.class);
                    }
                }).toList();

            } catch (ParseException e) {
                throw new RuntimeException(e);
            }
        }

        private void createParticipant(IdentityHub identityHub) {
            createParticipant(identityHub, TEST_PARTICIPANT_CONTEXT_ID, CONSUMER_KEY);
        }

        private void createParticipant(IdentityHub identityHub, String participantContextId, ECKey participantKey) {
            var service = identityHub.getService(IdentityHubParticipantContextService.class);
            var vault = identityHub.getService(Vault.class);

            var privateKeyAlias = "%s-privatekey-alias".formatted(participantContextId);
            vault.storeSecret(participantContextId, privateKeyAlias, participantKey.toJSONString());
            var manifest = ParticipantManifest.Builder.newInstance()
                    .participantContextId(participantContextId)
                    .did("did:web:%s".formatted(participantContextId.replace("did:web:", "")))
                    .active(true)
                    .key(KeyDescriptor.Builder.newInstance()
                            .publicKeyJwk(participantKey.toPublicJWK().toJSONObject())
                            .privateKeyAlias(privateKeyAlias)
                            .keyId(participantKey.getKeyID())
                            .usage(Set.of(KeyPairUsage.PRESENTATION_SIGNING, KeyPairUsage.TOKEN_SIGNING))
                            .build())
                    .build();
            service.createParticipantContext(manifest)
                    .orElseThrow(f -> new RuntimeException(f.getFailureDetail()));
        }

        private List<String> vpTokensExtractor(JsonObject response) {
            if (!response.containsKey("presentation")) {
                return List.of();
            }

            var value = response.get("presentation");
            return vpTokensExtractor(value);
        }

        private List<String> vpTokensExtractor(JsonValue jsonValue) {
            if (jsonValue.getValueType() == JsonValue.ValueType.ARRAY) {
                return ((JsonArray) jsonValue).stream()
                        .map(JsonString.class::cast)
                        .map(JsonString::getString)
                        .toList();
            } else {
                return List.of(((JsonString) jsonValue).getString());
            }

        }

        private VerifiableCredentialResource storeCredential(String jsonContent, CredentialFormat format, CredentialStore store) throws JacksonException {
            return storeCredential(jsonContent, format, store, "https://example.edu/issuers/565049");
        }

        private VerifiableCredentialResource storeCredential(String jsonContent, CredentialFormat format, CredentialStore store, String issuerId) throws JacksonException {
            var cred = OBJECT_MAPPER.readValue(jsonContent, VerifiableCredential.class);
            var res = VerifiableCredentialResource.Builder.newHolder()
                    .state(VcStatus.ISSUED)
                    .credential(new VerifiableCredentialContainer(rawCredential(jsonContent, format), format, cred))
                    .issuerId(issuerId)
                    .holderId("did:example:ebfeb1f712ebc6f1c276e12ec21")
                    .participantContextId(TEST_PARTICIPANT_CONTEXT_ID)
                    .build();

            store.create(res).orElseThrow(f -> new AssertionError("Failed to store credential: " + f.getFailureDetail()));
            return res;
        }

    }

    @Nested
    @EndToEndTest
    class InMemory extends Tests {

        @RegisterExtension
        static final RuntimeExtension IDENTITY_HUB_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
                .name(IH_RUNTIME_NAME)
                .modules(DefaultRuntimes.IdentityHub.MODULES)
                .endpoints(DefaultRuntimes.IdentityHub.ENDPOINTS.build())
                .configurationProvider(DefaultRuntimes.IdentityHub::config)
                .paramProvider(IdentityHub.class, IdentityHub::forContext)
                .build()
                .registerServiceMock(DidPublicKeyResolver.class, DID_PUBLIC_KEY_RESOLVER)
                .registerServiceMock(RevocationServiceRegistry.class, REVOCATION_LIST_REGISTRY);
    }

    @Nested
    @PostgresqlIntegrationTest
    class Postgres extends Tests {

        @Order(0)
        @RegisterExtension
        static final SharedPostgresqlEndToEndExtension POSTGRESQL_EXTENSION = new SharedPostgresqlEndToEndExtension();
        private static final String DB_NAME = "runtime";

        @Order(1)
        @RegisterExtension
        static final BeforeAllCallback POSTGRES_CONTAINER_STARTER = context -> {
            POSTGRESQL_EXTENSION.createDatabase(DB_NAME, "identityhub");
        };

        @Order(2)
        @RegisterExtension
        static final RuntimeExtension IDENTITY_HUB_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
                .name(IH_RUNTIME_NAME)
                .modules(DefaultRuntimes.IdentityHub.SQL_MODULES)
                .endpoints(DefaultRuntimes.IdentityHub.ENDPOINTS.build())
                .configurationProvider(DefaultRuntimes.IdentityHub::config)
                .configurationProvider(() -> POSTGRESQL_EXTENSION.configFor(DB_NAME))
                .paramProvider(IdentityHub.class, IdentityHub::forContext)
                .build()
                .registerServiceMock(DidPublicKeyResolver.class, DID_PUBLIC_KEY_RESOLVER)
                .registerServiceMock(RevocationServiceRegistry.class, REVOCATION_LIST_REGISTRY);


    }
}
