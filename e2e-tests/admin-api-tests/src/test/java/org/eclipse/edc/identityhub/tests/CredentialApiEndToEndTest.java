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
 *       Metaform Systems Inc. - authorize list requests once per participant context
 *
 */

package org.eclipse.edc.identityhub.tests;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import io.restassured.http.Header;
import org.eclipse.edc.api.authentication.OauthServerEndToEndExtension;
import org.eclipse.edc.iam.did.spi.document.DidDocument;
import org.eclipse.edc.iam.did.spi.document.Service;
import org.eclipse.edc.iam.did.spi.resolution.DidResolverRegistry;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialStatus;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialSubject;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.Issuer;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VcStatus;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.identityhub.tests.fixtures.DefaultRuntimes;
import org.eclipse.edc.identityhub.tests.fixtures.SharedPostgresqlEndToEndExtension;
import org.eclipse.edc.identityhub.tests.fixtures.issuerservice.IssuerService;
import org.eclipse.edc.issuerservice.spi.holder.model.Holder;
import org.eclipse.edc.issuerservice.spi.holder.store.HolderStore;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.store.CredentialDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialDefinition;
import org.eclipse.edc.json.JacksonTypeManager;
import org.eclipse.edc.junit.annotations.EndToEndTest;
import org.eclipse.edc.junit.annotations.PostgresqlIntegrationTest;
import org.eclipse.edc.junit.extensions.ComponentRuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.security.Vault;
import org.hamcrest.Matchers;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.RegisterExtension;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.restassured.http.ContentType.JSON;
import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.identityhub.tests.TestData.EXAMPLE_REVOCATION_CREDENTIAL_JWT;
import static org.eclipse.edc.identityhub.tests.TestData.EXAMPLE_REVOCATION_CREDENTIAL_JWT_WITH_STATUS_BIT_SET;
import static org.eclipse.edc.identityhub.tests.TestData.ISSUER_RUNTIME_NAME;
import static org.eclipse.edc.identityhub.tests.TestData.exampleRevocationCredential;
import static org.eclipse.edc.identityhub.tests.TestData.exampleRevocationCredentialWithStatusBitSet;
import static org.eclipse.edc.identityhub.tests.fixtures.RawCredentials.rawCredential;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeOauth2;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeTokenBased;
import static org.eclipse.edc.util.io.Ports.getFreePort;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SuppressWarnings("JUnitMalformedDeclaration")
public class CredentialApiEndToEndTest {
    public static final String SIGNING_KEY_ALIAS = "signing-key";
    public static final int STATUS_LIST_INDEX = 94567;
    private final String user = "user-" + UUID.randomUUID();
    protected static final DidResolverRegistry DID_RESOLVER_REGISTRY = mock();
    private static final String STATUS_LIST_CREDENTIAL_URL = "https://example.com/credentials/status/" + UUID.randomUUID();
    private final ObjectMapper objectMapper = new JacksonTypeManager().getMapper().rebuild()
            .enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private @NotNull VerifiableCredentialResource createCredential(String credentialId) {
        return createCredential(credentialId, user);
    }

    private @NotNull VerifiableCredentialResource createCredential(String credentialId, String participantContextId) {
        var cred = VerifiableCredential.Builder.newInstance()
                .issuanceDate(Instant.now())
                .id(credentialId)
                .type("VerifiableCredential")
                .type("TestCredential")
                .credentialSubject(CredentialSubject.Builder.newInstance().id(UUID.randomUUID().toString()).claim("foo", "bar").build())
                .credentialStatus(new CredentialStatus(credentialId + "#status", "BitstringStatusListEntry", Map.of(
                        "statusListIndex", STATUS_LIST_INDEX,
                        "statusPurpose", "revocation",
                        "statusListCredential", STATUS_LIST_CREDENTIAL_URL
                )))
                .issuer(new Issuer(UUID.randomUUID().toString()))
                .build();
        return VerifiableCredentialResource.Builder.newHolder()
                .state(VcStatus.ISSUED)
                .issuerId("issuer-id")
                .holderId("holder-id")
                .id(credentialId)
                .credential(new VerifiableCredentialContainer(rawCredential(cred, CredentialFormat.VC1_0_JWT), CredentialFormat.VC1_0_JWT, cred))
                .participantContextId(participantContextId)
                .build();
    }

    private VerifiableCredentialResource createRevocationCredential(String credentialJson, String credentialJwt) {
        try {
            var credential = objectMapper.readValue(credentialJson, VerifiableCredential.class);
            return VerifiableCredentialResource.Builder.newIssuanceTracker()
                    .state(VcStatus.ISSUED)
                    .issuerId("issuer-id")
                    .holderId("holder-id")
                    .id(UUID.randomUUID().toString())
                    .participantContextId(user)
                    .credential(new VerifiableCredentialContainer(credentialJwt, CredentialFormat.VC2_0_JOSE, credential))
                    .build();
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
    }

    abstract class Tests {

        @BeforeEach
        void prepare(Vault vault, IssuerService issuer) throws JOSEException {
            // put signing key in vault
            vault.storeSecret(SIGNING_KEY_ALIAS, new ECKeyGenerator(Curve.P_256).generate().toJSONString());
            // the participant context must exist before any issuer data is stored for it
            issuer.createParticipant(user);

        }

        @AfterEach
        void teardown(CredentialStore credentialStore, IdentityHubParticipantContextService pcService, HolderStore holderStore) {
            credentialStore.query(QuerySpec.none()).getContent()
                    .forEach(vcr -> credentialStore.deleteById(vcr.getParticipantContextId(), vcr.getId()));

            pcService.query(QuerySpec.none()).getContent()
                    .forEach(pc -> pcService.deleteParticipantContext(pc.getParticipantContextId()).getContent());

            holderStore.query(QuerySpec.none()).getContent()
                    .forEach(holder -> holderStore.deleteById(holder.getParticipantContextId(), holder.getHolderId()).getContent());
        }

        @Test
        void revoke_whenNotYetRevoked(IssuerService issuer, CredentialStore credentialStore) {
            var statusListCredential = createRevocationCredential(exampleRevocationCredential(STATUS_LIST_CREDENTIAL_URL), EXAMPLE_REVOCATION_CREDENTIAL_JWT);
            // track the original bitstring
            var originalBitstring = statusListCredential.getVerifiableCredential().credential().getCredentialSubject().get(0).getClaim("", "encodedList");
            credentialStore.create(statusListCredential).orElseThrow(f -> new RuntimeException("Failed to create credential: " + f.getFailureDetail()));
            credentialStore.create(createCredential("test-cred"));

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(user, issuer))
                    .post("/v1/participants/%s/credentials/test-cred/revoke".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204);

            // verify that the status list credential's bitstring has changed
            var updatedBitstring = credentialStore.findById(statusListCredential.getParticipantContextId(), statusListCredential.getId()).getContent()
                    .getVerifiableCredential().credential().getCredentialSubject().get(0).getClaim("", "encodedList");
            assertThat(updatedBitstring).isNotEqualTo(originalBitstring);
        }

        @Test
        void revoke_whenAlreadyRevoked(IssuerService issuer, CredentialStore credentialStore) {
            var statusListCredential = createRevocationCredential(exampleRevocationCredentialWithStatusBitSet(STATUS_LIST_CREDENTIAL_URL), EXAMPLE_REVOCATION_CREDENTIAL_JWT_WITH_STATUS_BIT_SET);
            // track the original bitstring
            var originalBitstring = statusListCredential.getVerifiableCredential().credential().getCredentialSubject().get(0).getClaim("", "encodedList");
            credentialStore.create(statusListCredential).orElseThrow(f -> new RuntimeException("Failed to create credential: " + f.getFailureDetail()));
            credentialStore.create(createCredential("test-cred"));

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(user, issuer))
                    .post("/v1/participants/%s/credentials/test-cred/revoke".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204);

            // verify that the status list credential's bitstring has NOT changed
            var updatedBitstring = credentialStore.findById(statusListCredential.getParticipantContextId(), statusListCredential.getId()).getContent()
                    .getVerifiableCredential().credential().getCredentialSubject().get(0).getClaim("", "encodedList");
            assertThat(updatedBitstring).isEqualTo(originalBitstring);
        }

        @Test
        void revoke_whenCredentialNotFound(IssuerService issuer) {
            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(user, issuer))
                    .post("/v1/participants/%s/credentials/test-cred/revoke".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(404)
                    .body(containsString("was not found"));
        }

        @Test
        void revoke_whenNotAuthorized(IssuerService issuer, CredentialStore credentialStore) {
            issuer.createParticipant(user);
            var token = issuer.createParticipant("anotherUser").apiKey();

            // create revocation credential
            var res = createRevocationCredential(exampleRevocationCredential(STATUS_LIST_CREDENTIAL_URL), EXAMPLE_REVOCATION_CREDENTIAL_JWT);

            credentialStore.create(res).orElseThrow(f -> new RuntimeException("Failed to create credential: " + f.getFailureDetail()));

            credentialStore.create(createCredential("test-cred"));

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser("anotherUser", issuer))
                    .post("/v1/participants/%s/credentials/test-cred/revoke".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);
        }

        @Test
        void revoke_whenStatusListCredentialNotFound(IssuerService issuer, CredentialStore credentialStore) {
            //missing: create status list credential

            credentialStore.create(createCredential("test-cred"));

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(user, issuer))
                    .post("/v1/participants/%s/credentials/test-cred/revoke".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(404)
                    .body(containsString("was not found"));
        }

        @Test
        void revoke_whenWrongStatusListType(IssuerService issuer, CredentialStore credentialStore) {

            // create a statuslist credential which has the "revocation" bit set
            var res = createRevocationCredential(exampleRevocationCredential(STATUS_LIST_CREDENTIAL_URL), EXAMPLE_REVOCATION_CREDENTIAL_JWT);

            // track the original bitstring
            credentialStore.create(res).orElseThrow(f -> new RuntimeException("Failed to create credential: " + f.getFailureDetail()));

            // create credential with invalid status type
            var credential = createCredential("test-cred");
            var status = credential.getVerifiableCredential().credential().getCredentialStatus();
            status.clear();
            status.add(new CredentialStatus("test-cred#status", "InvalidStatusListType", Map.of(
                    "statusListIndex", STATUS_LIST_INDEX,
                    "statusPurpose", "revocation",
                    "statusListCredential", STATUS_LIST_CREDENTIAL_URL
            )));
            credentialStore.create(credential);

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(user, issuer))
                    .post("/v1/participants/%s/credentials/test-cred/revoke".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(containsString("No StatusList implementation for type 'InvalidStatusListType' found."));

        }

        @Test
        void queryCredentials(IssuerService issuer, CredentialStore credentialStore) {

            credentialStore.create(createCredential("test-cred"));
            credentialStore.create(createCredential("test-cred-1", "another-user"));

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(user, issuer))
                    .body(QuerySpec.Builder.newInstance()
                            .filter(new Criterion("issuerId", "=", "issuer-id"))
                            .build())
                    .post("/v1/participants/%s/credentials/query".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .body("size()", equalTo(1));

        }

        @Test
        void queryCredentials_byTypeAndParticipant(IssuerService issuer, CredentialStore credentialStore) {

            var credential1 = createCredential("test-cred");
            var credential2 = createCredential("test-cred-1", "another-user");
            var participantContextId = credential1.getHolderId();
            var type = "TestCredential";

            credentialStore.create(credential1);
            credentialStore.create(credential2);


            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(user, issuer))
                    .body(QuerySpec.Builder.newInstance()
                            .filter(new Criterion("holderId", "=", participantContextId))
                            .filter(new Criterion("verifiableCredential.credential.type", "contains", type))
                            .build())
                    .post("/v1/participants/%s/credentials/query".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .body("size()", equalTo(1));

        }

        @Test
        void queryCredentials_notAuthorized(IssuerService issuer, CredentialStore credentialStore) {
            issuer.createParticipant(user);

            credentialStore.create(createCredential("test-cred"));

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser("anotherUser", issuer))
                    .body(QuerySpec.Builder.newInstance()
                            .filter(new Criterion("issuerId", "=", "issuer-id"))
                            .build())
                    .post("/v1/participants/%s/credentials/query".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);

        }

        @Test
        void checkStatus(IssuerService issuer, CredentialStore credentialStore) {

            // create revocation credential
            var res = createRevocationCredential(exampleRevocationCredential(STATUS_LIST_CREDENTIAL_URL), EXAMPLE_REVOCATION_CREDENTIAL_JWT);

            credentialStore.create(res).orElseThrow(f -> new RuntimeException("Failed to create credential: " + f.getFailureDetail()));

            credentialStore.create(createCredential("test-cred"));

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .header(authorizeUser(user, issuer))
                    .get("/v1/participants/%s/credentials/test-cred/status".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .body(Matchers.notNullValue());
        }

        @Test
        void checkStatus_notAuthorized(IssuerService issuer, CredentialStore credentialStore) {
            issuer.createParticipant(user);

            // create revocation credential
            var res = createRevocationCredential(exampleRevocationCredential(STATUS_LIST_CREDENTIAL_URL), EXAMPLE_REVOCATION_CREDENTIAL_JWT);

            credentialStore.create(res).orElseThrow(f -> new RuntimeException("Failed to create credential: " + f.getFailureDetail()));

            credentialStore.create(createCredential("test-cred"));

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .header(authorizeUser("anotherUser", issuer))
                    .get("/v1/participants/%s/credentials/test-cred/status".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);
        }

        @Test
        @DisplayName("IS-OFF-01: the issuer POSTs a well-formed CredentialOfferMessage to the holder's offers endpoint")
        void sendCredentialOffer(IssuerService issuer, HolderStore holderStore, CredentialDefinitionStore definitionStore) {
            issuer.createParticipant(user);
            definitionStore.create(CredentialDefinition.Builder.newInstance()
                            .id("test-credential-id")
                            .credentialType("TestCredential")
                            .profile("vc11-sl2021/jwt")
                            .jsonSchemaUrl("https://example.com/schemas/test-credential.json")
                            .participantContextId(user)
                            .build())
                    .orElseThrow(AssertionError::new);


            var port = getFreePort();
            var mockedHolderEndpoint = new WireMockServer(port);
            mockedHolderEndpoint.start();
            try {

                mockedHolderEndpoint.stubFor(post(urlPathEqualTo("/api/holder/offers"))
                        .willReturn(aResponse()
                                .withBody("foobar")
                                .withStatus(200)));


                holderStore.create(Holder.Builder.newInstance()
                        .holderId("test-holder-id")
                        .participantContextId(user)
                        .did("did:web:holder")
                        .build());

                when(DID_RESOLVER_REGISTRY.resolve(eq("did:web:holder")))
                        .thenReturn(Result.success(DidDocument.Builder.newInstance()
                                .service(List.of(new Service(UUID.randomUUID().toString(),
                                        "CredentialService",
                                        "http://localhost:%s/api/holder".formatted(port)))).build()));

                issuer.getAdminEndpoint()
                        .baseRequest()
                        .contentType(JSON)
                        .header(authorizeUser(user, issuer))
                        .body(getOfferRequestBody())
                        .post("/v1/participants/%s/credentials/offer".formatted(user))
                        .then()
                        .log().ifValidationFails()
                        .statusCode(204);

                mockedHolderEndpoint.verify(exactly(1), postRequestedFor(urlPathEqualTo("/api/holder/offers"))
                        .withRequestBody(containing("issuer"))
                        .withRequestBody(containing("credentials"))
                        .withRequestBody(containing("TestCredential")));
            } finally {
                mockedHolderEndpoint.stop();
            }
        }

        @Test
        void sendCredentialOffer_offerMessageFailure(IssuerService issuer, HolderStore holderStore) {

            var port = getFreePort();
            var mockedHolderDidServer = new WireMockServer(port);
            mockedHolderDidServer.start();
            try {

                mockedHolderDidServer.stubFor(post(urlPathEqualTo("/api/holder/offers"))
                        .willReturn(aResponse()
                                .withBody("foobar")
                                .withStatus(404)));


                holderStore.create(Holder.Builder.newInstance()
                        .holderId("test-holder-id")
                        .participantContextId(user)
                        .did("did:web:holder")
                        .build());

                when(DID_RESOLVER_REGISTRY.resolve(eq("did:web:holder")))
                        .thenReturn(Result.success(DidDocument.Builder.newInstance()
                                .service(List.of(new Service(UUID.randomUUID().toString(),
                                        "CredentialService",
                                        "http://localhost:%s/api/holder".formatted(port)))).build()));

                issuer.getAdminEndpoint()
                        .baseRequest()
                        .contentType(JSON)
                        .header(authorizeUser(user, issuer))
                        .body(getOfferRequestBody())
                        .post("/v1/participants/%s/credentials/offer".formatted(user))
                        .then()
                        .log().ifValidationFails()
                        .statusCode(400);
            } finally {
                mockedHolderDidServer.stop();
            }
        }

        @Test
        void sendCredentialOffer_holderDidResolutionFailure(IssuerService issuer, HolderStore holderStore) {

            when(DID_RESOLVER_REGISTRY.resolve(eq("did:web:holder")))
                    .thenReturn(Result.failure("did not found"));

            holderStore.create(Holder.Builder.newInstance()
                    .holderId("test-holder-id")
                    .participantContextId(user)
                    .did("did:web:holder")
                    .build());

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(user, issuer))
                    .body(getOfferRequestBody())
                    .post("/v1/participants/%s/credentials/offer".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400);
        }

        @Test
        void sendCredentialOffer_holderNotFound(IssuerService issuer) {
            // missing: holder

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(user, issuer))
                    .body(getOfferRequestBody())
                    .post("/v1/participants/%s/credentials/offer".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(404)
                    .body(containsString("Object of type Holder with ID=test-holder-id was not found"));
        }

        @Test
        void sendCredentialOffer_participantNotAuthorized(IssuerService issuer, HolderStore holderStore) {
            issuer.createParticipant(user);

            holderStore.create(Holder.Builder.newInstance()
                    .holderId("test-holder-id")
                    .participantContextId(user)
                    .did("did:web:holder")
                    .build());

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser("another-issuer", issuer))
                    .body(getOfferRequestBody())
                    .post("/v1/participants/%s/credentials/offer".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);
        }

        @Test
        void sendCredentialOffer_participantDoesNotOwnResource(IssuerService issuer, HolderStore holderStore) {
            issuer.createParticipant(user);

            holderStore.create(Holder.Builder.newInstance()
                    .holderId("test-holder-id")
                    .participantContextId("another-issuer")
                    .did("did:web:holder")
                    .build());

            issuer.getAdminEndpoint()
                    .baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser("anotherIssuer", issuer))
                    .body(getOfferRequestBody())
                    .post("/v1/participants/%s/credentials/offer".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(404);
        }

        protected abstract Header authorizeUser(String participantContextId, IssuerService issuerService);

        private @NotNull String getOfferRequestBody() {
            return """
                    {
                      "holderId": "test-holder-id",
                      "credentials": [
                        "test-credential-id"
                      ]
                    }
                    """;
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
                .registerServiceMock(DidResolverRegistry.class, DID_RESOLVER_REGISTRY);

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
                .build()
                .registerServiceMock(DidResolverRegistry.class, DID_RESOLVER_REGISTRY);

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
                .build()
                .registerServiceMock(DidResolverRegistry.class, DID_RESOLVER_REGISTRY);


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
        @RegisterExtension
        static final RuntimeExtension ISSUER_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
                .name(ISSUER_RUNTIME_NAME)
                .modules(DefaultRuntimes.Issuer.SQL_OAUTH2_MODULES)
                .endpoints(DefaultRuntimes.Issuer.ENDPOINTS.build())
                .configurationProvider(DefaultRuntimes.Issuer::config)
                .configurationProvider(OAUTH_2_EXTENSION::getConfig)
                .configurationProvider(() -> POSTGRESQL_EXTENSION.configFor(ISSUER))
                .paramProvider(IssuerService.class, IssuerService::forContext)
                .build()
                .registerServiceMock(DidResolverRegistry.class, DID_RESOLVER_REGISTRY);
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
