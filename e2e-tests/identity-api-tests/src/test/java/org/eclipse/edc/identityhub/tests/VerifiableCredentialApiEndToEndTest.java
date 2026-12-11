/*
 *  Copyright (c) 2024 Amadeus IT Group.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Amadeus IT Group - initial API and implementation
 *       Metaform Systems, Inc. - apply the migration scripts with Flyway
 *       Metaform Systems Inc. - authorize list requests once per participant context
 *
 */

package org.eclipse.edc.identityhub.tests;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.nimbusds.jwt.JWTClaimsSet;
import io.restassured.http.Header;
import org.eclipse.edc.api.authentication.OauthServerEndToEndExtension;
import org.eclipse.edc.iam.decentralizedclaims.sts.spi.store.StsAccountStore;
import org.eclipse.edc.iam.did.spi.document.DidDocument;
import org.eclipse.edc.iam.did.spi.document.Service;
import org.eclipse.edc.iam.did.spi.resolution.DidResolver;
import org.eclipse.edc.iam.did.spi.resolution.DidResolverRegistry;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderCredentialRequest;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState;
import org.eclipse.edc.identityhub.spi.credential.request.store.HolderCredentialRequestStore;
import org.eclipse.edc.identityhub.spi.did.store.DidResourceStore;
import org.eclipse.edc.identityhub.spi.keypair.store.KeyPairResourceStore;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.transformation.DiscriminatorMappingRegistry;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialManifest;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.tests.fixtures.DefaultRuntimes;
import org.eclipse.edc.identityhub.tests.fixtures.SharedPostgresqlEndToEndExtension;
import org.eclipse.edc.identityhub.tests.fixtures.credentialservice.IdentityHub;
import org.eclipse.edc.junit.annotations.EndToEndTest;
import org.eclipse.edc.junit.annotations.PostgresqlIntegrationTest;
import org.eclipse.edc.junit.extensions.ComponentRuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.policy.model.Policy;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.restassured.http.ContentType.JSON;
import static java.util.Optional.ofNullable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.eclipse.edc.identityhub.tests.fixtures.TestData.IH_RUNTIME_NAME;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeOauth2;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeTokenBased;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.createCredential;
import static org.eclipse.edc.identityhub.tests.fixtures.common.AbstractIdentityHub.SUPER_USER;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.VerifiableCredentialTestUtil.buildSignedJwt;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.VerifiableCredentialTestUtil.generateEcKey;
import static org.eclipse.edc.util.io.Ports.getFreePort;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;

public class VerifiableCredentialApiEndToEndTest {

    private static final String RAW_VC = buildSignedJwt(new JWTClaimsSet.Builder()
            .claim("vc", Map.of("@context", List.of("https://www.w3.org/2018/credentials/v1"), "type", List.of("VerifiableCredential")))
            .build(), generateEcKey("did:web:issuer#key1")).serialize();

    @SuppressWarnings("JUnitMalformedDeclaration")
    abstract static class Tests {
        protected static final Map<String, DidDocument> DID_DOCUMENTS = new ConcurrentHashMap<>();
        /**
         * Resolves the DID documents in {@link #DID_DOCUMENTS}. This is not a mock, because re-stubbing a mock while runtime threads call it is not thread-safe.
         */
        protected static final DidResolverRegistry DID_RESOLVER_REGISTRY = new DidResolverRegistry() {
            @Override
            public void register(DidResolver resolver) {
            }

            @Override
            public Result<DidDocument> resolve(String didKey) {
                return ofNullable(DID_DOCUMENTS.get(didKey))
                        .map(Result::success)
                        .orElseGet(() -> Result.failure("DID '%s' could not be resolved".formatted(didKey)));
            }

            @Override
            public boolean isSupported(String didKey) {
                return DID_DOCUMENTS.containsKey(didKey);
            }
        };

        @AfterEach
        void tearDown(IdentityHubParticipantContextService pcService, DidResourceStore didResourceStore, KeyPairResourceStore keyPairResourceStore, StsAccountStore stsAccountStore) {
            DID_DOCUMENTS.clear();

            // purge all users, dids, keypairs

            pcService.query(QuerySpec.none()).getContent()
                    .forEach(pc -> pcService.deleteParticipantContext(pc.getParticipantContextId()).getContent());

            didResourceStore.query(QuerySpec.none()).forEach(dr -> didResourceStore.deleteById(dr.getDid()).getContent());

            keyPairResourceStore.query(QuerySpec.none()).getContent()
                    .forEach(kpr -> keyPairResourceStore.deleteById(kpr.getId()).getContent());

            stsAccountStore.findAll(QuerySpec.none())
                    .forEach(sts -> stsAccountStore.deleteById(sts.getId()).getContent());

        }

        @Test
        void findById(IdentityHub identityHub) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            var user = "user1";
            var userAuth = authorizeUser(user, identityHub);

            var credential = createCredential();
            var resourceId = identityHub.storeCredential(credential, user);

            assertThat(Arrays.asList(userAuth, superUserAuth))
                    .allSatisfy(auth -> identityHub.getIdentityEndpoint().baseRequest()
                            .contentType(JSON)
                            .header(auth)
                            .get("/v1/participants/%s/credentials/%s".formatted(user, resourceId))
                            .then()
                            .log().ifValidationFails()
                            .statusCode(200)
                            .body(notNullValue()));
        }

        @Test
        void findById_doesNotBelongToParticipant(IdentityHub identityHub) {
            var user1 = "user1";
            identityHub.createParticipant(user1);

            var user2 = "user2";
            identityHub.createParticipant(user2);

            var credentialUser1 = createCredential();
            var credentialUser2 = createCredential();
            var resourceIdUser1 = identityHub.storeCredential(credentialUser1, user1);
            identityHub.storeCredential(credentialUser2, user1);

            // attempt to get credential1 for user2 -> should fail

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .get("/v1/participants/%s/credentials/%s".formatted(user2, resourceIdUser1))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(404)
                    .body(notNullValue());
        }

        @Test
        void create(IdentityHub identityHub) {
            var superUserKey = authorizeUser(SUPER_USER, identityHub);
            var user = "user1";
            var token = authorizeUser(user, identityHub);

            assertThat(Arrays.asList(token, superUserKey))
                    .allSatisfy(auth -> {
                        var vc = createCredential();
                        var resourceId = UUID.randomUUID().toString();
                        var manifest = createManifest(user, vc).id(resourceId).build();
                        identityHub.getIdentityEndpoint().baseRequest()
                                .contentType(JSON)
                                .header(auth)
                                .body(manifest)
                                .post("/v1/participants/%s/credentials".formatted(user))
                                .then()
                                .log().ifValidationFails()
                                .statusCode(204)
                                .body(notNullValue());

                        var resource = identityHub.getCredential(resourceId).orElseThrow(() -> new EdcException("Failed to credential with id %s".formatted(resourceId)));
                        assertThat(resource.getVerifiableCredential().credential()).usingRecursiveComparison().isEqualTo(vc);
                    });
        }

        @Test
        void update(IdentityHub identityHub) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            var user = "user1";
            var userAuth = authorizeUser(user, identityHub);

            assertThat(Arrays.asList(userAuth, superUserAuth))
                    .allSatisfy(auth -> {
                        var credential1 = createCredential();
                        var credential2 = createCredential();
                        var resourceId1 = identityHub.storeCredential(credential1, user);
                        var manifest = createManifest(user, credential2).id(resourceId1).build();
                        identityHub.getIdentityEndpoint().baseRequest()
                                .contentType(JSON)
                                .header(auth)
                                .body(manifest)
                                .put("/v1/participants/%s/credentials".formatted(user))
                                .then()
                                .log().ifValidationFails()
                                .statusCode(204)
                                .body(notNullValue());

                        var resource = identityHub.getCredential(resourceId1).orElseThrow(() -> new EdcException("Failed to retrieve credential with id %s".formatted(resourceId1)));
                        assertThat(resource.getVerifiableCredential().credential()).usingRecursiveComparison().isEqualTo(credential2);
                    });
        }

        @Test
        void update_credentialDoesNotBelongToParticipant(IdentityHub identityHub) {
            var owner = "owner";
            identityHub.createParticipant(owner);

            var otherUser = "other-user";
            identityHub.createParticipant(otherUser);

            // store credential for "owner"
            var credential = createCredential();
            var resourceId = identityHub.storeCredential(credential, owner);

            var updateManifest = createManifest(otherUser, credential)
                    .id(resourceId)
                    .reissuancePolicy(Policy.Builder.newInstance().build()) // update re-issuance policy
                    .build();

            // attempt to update the credential for "modifier", which actually belongs to "owner" -> should fail
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .body(updateManifest)
                    .put("/v1/participants/%s/credentials".formatted(otherUser))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(404)
                    .body(notNullValue());

            var resource = identityHub.getCredential(resourceId).orElseThrow(() -> new EdcException("Failed to retrieve credential with id %s".formatted(resourceId)));
        }

        @Test
        void create_whenBodyNamesOtherParticipant_expect400(IdentityHub identityHub) {
            var attacker = "attacker";
            var attackerAuth = authorizeUser(attacker, identityHub);
            var victim = "victim";
            identityHub.createParticipant(victim);

            var resourceId = UUID.randomUUID().toString();
            var manifest = createManifest(victim, createCredential()).id(resourceId).build();

            assertThat(Arrays.asList(attackerAuth, authorizeUser(SUPER_USER, identityHub)))
                    .allSatisfy(auth -> identityHub.getIdentityEndpoint().baseRequest()
                            .contentType(JSON)
                            .header(auth)
                            .body(manifest)
                            .post("/v1/participants/%s/credentials".formatted(attacker))
                            .then()
                            .log().ifValidationFails()
                            .statusCode(400));

            assertThat(identityHub.getCredential(resourceId)).isEmpty();
        }

        @Test
        void update_whenBodyNamesOtherParticipant_expect400(IdentityHub identityHub) {
            var attacker = "attacker";
            var attackerAuth = authorizeUser(attacker, identityHub);
            var victim = "victim";
            identityHub.createParticipant(victim);

            var credential = createCredential();
            var resourceId = identityHub.storeCredential(credential, attacker);
            var manifest = createManifest(victim, createCredential()).id(resourceId).build();

            assertThat(Arrays.asList(attackerAuth, authorizeUser(SUPER_USER, identityHub)))
                    .allSatisfy(auth -> identityHub.getIdentityEndpoint().baseRequest()
                            .contentType(JSON)
                            .header(auth)
                            .body(manifest)
                            .put("/v1/participants/%s/credentials".formatted(attacker))
                            .then()
                            .log().ifValidationFails()
                            .statusCode(400));

            var resource = identityHub.getCredential(resourceId).orElseThrow(() -> new EdcException("Failed to retrieve credential with id %s".formatted(resourceId)));
            assertThat(resource.getParticipantContextId()).isEqualTo(attacker);
            assertThat(resource.getVerifiableCredential().credential()).usingRecursiveComparison().isEqualTo(credential);
        }

        @Test
        void delete(IdentityHub identityHub) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            var user = "user1";
            var userAuth = authorizeUser(user, identityHub);

            assertThat(Arrays.asList(userAuth, superUserAuth))
                    .allSatisfy(auth -> {
                        var credential = createCredential();
                        var resourceId = identityHub.storeCredential(credential, user);
                        identityHub.getIdentityEndpoint().baseRequest()
                                .contentType(JSON)
                                .header(auth)
                                .delete("/v1/participants/%s/credentials/%s".formatted(user, resourceId))
                                .then()
                                .log().ifValidationFails()
                                .statusCode(204)
                                .body(notNullValue());

                        var resource = identityHub.getCredential(resourceId);
                        assertThat(resource.isEmpty()).isTrue();
                    });
        }

        @Test
        void queryByType(IdentityHub identityHub) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            var user = "user1";
            var userAuth = authorizeUser(user, identityHub);
            var credential = createCredential();
            identityHub.storeCredential(credential, user);

            assertThat(Arrays.asList(superUserAuth, userAuth))
                    .allSatisfy(auth -> identityHub.getIdentityEndpoint().baseRequest()
                            .contentType(JSON)
                            .header(auth)
                            .get("/v1/participants/%s/credentials?type=%s".formatted(user, credential.getType().get(0)))
                            .then()
                            .log().ifValidationFails()
                            .statusCode(200)
                            .body(notNullValue()));
        }

        @Test
        void queryByType_noTypeSpecified(IdentityHub identityHub) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            var user = "user1";
            var userAuth = authorizeUser(user, identityHub);

            var credential = createCredential();
            identityHub.storeCredential(credential, user);

            assertThat(Arrays.asList(superUserAuth, userAuth))
                    .allSatisfy(t -> identityHub.getIdentityEndpoint().baseRequest()
                            .contentType(JSON)
                            .header(t)
                            .get("/v1/participants/%s/credentials".formatted(user))
                            .then()
                            .log().ifValidationFails()
                            .statusCode(200)
                            .body(notNullValue()));
        }

        @Test
        void queryByType_withOffsetAndLimit(IdentityHub identityHub) {
            var user = "user1";
            var userAuth = authorizeUser(user, identityHub);
            var resourceIds = IntStream.range(0, 3)
                    .mapToObj(i -> identityHub.storeCredential(createCredential(), user))
                    .sorted()
                    .toList();

            var page = identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(userAuth)
                    .get("/v1/participants/%s/credentials?offset=1&limit=1".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .extract().body().as(VerifiableCredentialResource[].class);

            assertThat(page).extracting(VerifiableCredentialResource::getId).containsExactly(resourceIds.get(1));
        }

        @Test
        void queryByType_notAuthorized(IdentityHub identityHub) {
            var user = "user1";
            identityHub.createParticipant(user);
            var attackerAuth = authorizeUser("attacker", identityHub);

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(attackerAuth)
                    .get("/v1/participants/%s/credentials".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);
        }

        @DisplayName("CS-REQ-01: the holder initiates a credential request against the addressed issuer")
        @Test
        void createCredentialRequest(IdentityHub identityHub, HolderCredentialRequestStore store) {
            var port = getFreePort();
            var mockedIssuer = new WireMockServer(port);
            mockedIssuer.start();
            try {
                var issuerPid = "dummy-issuance-id";
                // prepare DCP credential requests
                mockedIssuer.stubFor(post(urlPathEqualTo("/api/issuance/credentials"))
                        .willReturn(aResponse()
                                .withBody(issuerPid)
                                .withStatus(201)));

                // prepare DCP credential status requests. The state machine is so fast that it may tick over
                mockedIssuer.stubFor(get(urlPathEqualTo("/api/issuance/request/" + issuerPid))
                        .willReturn(aResponse()
                                .withBody("""
                                        {
                                          "@context": [
                                            "https://w3id.org/dspace-dcp/v1.0/dcp.jsonld"
                                          ],
                                          "type": "CredentialStatus",
                                          "holderPid": "holderPid",
                                          "status": "RECEIVED"
                                        }
                                        """)
                                .withStatus(200)));


                DID_DOCUMENTS.put("did:web:issuer", DidDocument.Builder.newInstance()
                        .service(List.of(new Service(UUID.randomUUID().toString(),
                                "IssuerService",
                                "http://localhost:%s/api/issuance".formatted(port)))).build());
                identityHub.createSuperUser();
                var user = "user1";
                var auth = authorizeUser(user, identityHub);
                var request =
                        """
                                {
                                  "issuerDid": "did:web:issuer",
                                  "credentials": [{ "format": "VC1_0_JWT", "id": "TestCredential-id"}]
                                }
                                """;
                var location = identityHub.getIdentityEndpoint().baseRequest()
                        .contentType(JSON)
                        .header(auth)
                        .body(request)
                        .post("/v1/participants/%s/credentials/request".formatted(user))
                        .then()
                        .log().ifValidationFails()
                        .statusCode(201)
                        .header("Location", containsString("/v1/participants/%s/credentials/request/".formatted(user)))
                        .extract().header("Location");
                // the holderPid is assigned by IdentityHub
                var holderPid = location.substring(location.lastIndexOf('/') + 1);

                // wait until the state machine has progress to the REQUESTED state
                await().atMost(Duration.ofSeconds(10))
                        .untilAsserted(() -> {
                            var result = store.findById(holderPid);
                            assertThat(result).isNotNull();
                            assertThat(result.getState()).isEqualTo(HolderRequestState.REQUESTED.code());
                            assertThat(result.getIssuerPid()).isEqualTo(issuerPid);
                            assertThat(result.getHolderPid()).isEqualTo(holderPid);
                        });
            } finally {
                mockedIssuer.stop();
            }
        }

        @Test
        void getRequest_success(IdentityHub identityHub, TransactionContext trx, HolderCredentialRequestStore store) {
            var userId = "user1";
            var header = authorizeUser(userId, identityHub);

            var holderPid = UUID.randomUUID().toString();
            // not CREATED, which the state machine would move on before the request is read
            var holderRequest = HolderCredentialRequest.Builder.newInstance()
                    .id(holderPid)
                    .participantContextId(userId)
                    .issuerDid("did:web:issuer")
                    .issuerPid("dummy-issuance-id")
                    .requestedCredential("test-credential-id", "TestCredential", CredentialFormat.VC2_0_JOSE.toString())
                    .state(HolderRequestState.REQUESTED.code())
                    .build();

            trx.execute(() -> store.save(holderRequest));

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(header)
                    .get("/v1/participants/%s/credentials/request/%s".formatted(userId, holderPid))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .body("holderPid", equalTo(holderPid))
                    .body("issuerDid", equalTo("did:web:issuer"))
                    .body("issuerPid", equalTo("dummy-issuance-id"))
                    .body("status", equalTo("REQUESTED"));
        }

        @Test
        void getRequest_notAuthorized_returns403(IdentityHub identityHub, HolderCredentialRequestStore store, TransactionContext trx) {
            var user1 = "user1";
            var user2 = "user2";
            identityHub.createParticipant(user1);
            var auth2 = authorizeUser(user2, identityHub);

            var holderPid = UUID.randomUUID().toString();
            var holderRequest = HolderCredentialRequest.Builder.newInstance()
                    .id(holderPid)
                    .participantContextId(user1)
                    .issuerDid("did:web:issuer")
                    .issuerPid("dummy-issuance-id")
                    .requestedCredential("test-credential-id", "TestCredential", CredentialFormat.VC2_0_JOSE.toString())
                    .build();

            trx.execute(() -> store.save(holderRequest));

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(auth2) // user 2 tries to access credential request status for user 1 -> not allowed!
                    .get("/v1/participants/%s/credentials/request/%s".formatted(user1, holderPid))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);
        }

        // CS-REQ-06: credential request referencing a credentialObjectId unknown to the issuer -> API returns 201 (by design), the request then transitions to
        // ERROR with the issuer's error in errorDetail, observable via GET credentials/request/{holderPid}
        @DisplayName("CS-REQ-06: a credentialObjectId unknown to the issuer is accepted with 201, then transitions to ERROR carrying the issuer's error")
        @Test
        void createCredentialRequest_unknownCredentialObjectId_transitionsToError(IdentityHub identityHub, HolderCredentialRequestStore store) {
            var port = getFreePort();
            var mockedIssuer = new WireMockServer(port);
            mockedIssuer.start();
            try {
                // the issuer rejects the request, because the credentialObjectId is unknown
                mockedIssuer.stubFor(post(urlPathEqualTo("/api/issuance/credentials"))
                        .willReturn(aResponse()
                                .withBody("Invalid credentialObjectId")
                                .withStatus(400)));

                DID_DOCUMENTS.put("did:web:issuer", DidDocument.Builder.newInstance()
                        .service(List.of(new Service(UUID.randomUUID().toString(),
                                "IssuerService",
                                "http://localhost:%s/api/issuance".formatted(port)))).build());
                identityHub.createSuperUser();
                var user = "user1";
                var auth = authorizeUser(user, identityHub);
                var request =
                        """
                                {
                                  "issuerDid": "did:web:issuer",
                                  "credentials": [{ "format": "VC1_0_JWT", "id": "unknown-credential-object-id"}]
                                }
                                """;

                // the API accepts the request with 201 - it only means the request was received, validation happens downstream
                var location = identityHub.getIdentityEndpoint().baseRequest()
                        .contentType(JSON)
                        .header(auth)
                        .body(request)
                        .post("/v1/participants/%s/credentials/request".formatted(user))
                        .then()
                        .log().ifValidationFails()
                        .statusCode(201)
                        .header("Location", containsString("/v1/participants/%s/credentials/request/".formatted(user)))
                        .extract().header("Location");
                // the holderPid is assigned by IdentityHub
                var holderPid = location.substring(location.lastIndexOf('/') + 1);

                // the request transitions to ERROR asynchronously, carrying the issuer's error in errorDetail
                await().atMost(Duration.ofSeconds(15))
                        .untilAsserted(() -> {
                            var result = store.findById(holderPid);
                            assertThat(result).isNotNull();
                            assertThat(result.getState()).isEqualTo(HolderRequestState.ERROR.code());
                            assertThat(result.getErrorDetail())
                                    .contains("400")
                                    .contains("Invalid credentialObjectId");
                        });

                // the error state is observable via the request status endpoint
                identityHub.getIdentityEndpoint().baseRequest()
                        .contentType(JSON)
                        .header(auth)
                        .get("/v1/participants/%s/credentials/request/%s".formatted(user, holderPid))
                        .then()
                        .log().ifValidationFails()
                        .statusCode(200)
                        .body("status", equalTo("ERROR"));
            } finally {
                mockedIssuer.stop();
            }
        }

        @Test
        void getRequest_whenNotFound_shouldReturn404(IdentityHub identityHub) {
            var userId = "user1";
            var auth = authorizeUser(userId, identityHub);

            var holderPid = UUID.randomUUID().toString();

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(auth)
                    .get("/v1/participants/%s/credentials/request/%s".formatted(userId, holderPid))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(404);
        }

        // A6.4: cross-tenant status read - participant A (authorized for A) requests a holderPid belonging to participant B via A's path -> 404 (currently the lookup is not scoped to the participant context and leaks B's request)
        @DisplayName("A6.4: A cross-tenant status read of another participant's holderPid returns 404")
        @Test
        void getRequest_crossTenant_shouldReturn404(IdentityHub identityHub, HolderCredentialRequestStore store, TransactionContext trx) {
            var participantA = "user1";
            var participantB = "user2";
            var authA = authorizeUser(participantA, identityHub);
            identityHub.createParticipant(participantB);

            // a holder request that belongs to participant B
            var holderPidOfB = UUID.randomUUID().toString();
            var holderRequest = HolderCredentialRequest.Builder.newInstance()
                    .id(holderPidOfB)
                    .participantContextId(participantB)
                    .issuerDid("did:web:issuer")
                    .issuerPid("dummy-issuance-id")
                    .requestedCredential("test-credential-id", "TestCredential", CredentialFormat.VC2_0_JOSE.toString())
                    .build();
            trx.execute(() -> store.save(holderRequest));

            // participant A reads B's holderPid through A's path -> the lookup must be scoped
            // to participant context A and thus return 404, not leak B's request
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(authA)
                    .get("/v1/participants/%s/credentials/request/%s".formatted(participantA, holderPidOfB))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(404);
        }

        @Test
        void getAll_whenAdmin(IdentityHub identityHub) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            var user1 = "user1";
            var user2 = "user2";
            identityHub.createParticipant(user1);
            identityHub.createParticipant(user2);

            var credential1 = createCredential();
            var credential2 = createCredential();
            identityHub.storeCredential(credential1, user1);
            identityHub.storeCredential(credential2, user2);

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(superUserAuth)
                    .get("/v1/credentials")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .body(notNullValue());
        }

        @Test
        void getAll_whenNotAdmin_expect403(IdentityHub identityHub) {
            var user = "user1";
            var userAuth = authorizeUser(user, identityHub);

            var credential = createCredential();
            identityHub.storeCredential(credential, user);

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(userAuth)
                    .get("/v1/credentials")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);
        }

        @Test
        void addDiscriminatorMapping(IdentityHub identityHub, DiscriminatorMappingRegistry mappingRegistry, IdentityHubParticipantContextService participantContextService) {
            var user = "user1";
            var userAuth = authorizeUser(user, identityHub);
            var otherUser = "user2";
            identityHub.createParticipant(otherUser);
            // the registry is shared by all tests of a runtime, so aliases and discriminators must be unique
            var alias = "UserAlias-" + UUID.randomUUID();
            var discriminator = "https://example.com/credentials/v1#" + UUID.randomUUID();

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(userAuth)
                    .body(Map.of(alias, discriminator))
                    .post("/v1/participants/%s/credentials/discriminator".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204);

            assertThat(mappingRegistry.getMapping(user, alias)).isEqualTo(discriminator);
            // the mapping must not leak into other participant contexts, nor into the runtime-wide mappings
            assertThat(mappingRegistry.getMapping(otherUser, alias)).isEqualTo(alias);
            assertThat(mappingRegistry.getMapping(alias)).isEqualTo(alias);

            // deleting the participant context removes its mappings
            participantContextService.deleteParticipantContext(user).orElseThrow(f -> new AssertionError(f.getFailureDetail()));

            assertThat(mappingRegistry.getMapping(user, alias)).isEqualTo(alias);
        }

        @Test
        void addDiscriminatorMapping_whenSuperUser(IdentityHub identityHub, DiscriminatorMappingRegistry mappingRegistry) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            var user = "user1";
            identityHub.createParticipant(user);
            var alias = "SuperUserAlias-" + UUID.randomUUID();
            var discriminator = "https://example.com/credentials/v1#" + UUID.randomUUID();

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(superUserAuth)
                    .body(Map.of(alias, discriminator))
                    .post("/v1/participants/%s/credentials/discriminator".formatted(user))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204);

            assertThat(mappingRegistry.getMapping(user, alias)).isEqualTo(discriminator);
            assertThat(mappingRegistry.getMapping(SUPER_USER, alias)).isEqualTo(alias);
        }

        @Test
        void addDiscriminatorMapping_forOtherParticipant_expect403(IdentityHub identityHub, DiscriminatorMappingRegistry mappingRegistry) {
            var user1 = "user1";
            identityHub.createParticipant(user1);
            var auth2 = authorizeUser("user2", identityHub);
            var alias = "OtherAlias-" + UUID.randomUUID();

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(auth2) // user 2 tries to define a mapping for user 1 -> not allowed!
                    .body(Map.of(alias, "https://example.com/credentials/v1#" + UUID.randomUUID()))
                    .post("/v1/participants/%s/credentials/discriminator".formatted(user1))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);

            assertThat(mappingRegistry.getMapping(user1, alias)).isEqualTo(alias);
            assertThat(mappingRegistry.getMapping("user2", alias)).isEqualTo(alias);
        }

        protected abstract Header authorizeUser(String participantContextId, IdentityHub identityHub);

        private VerifiableCredentialManifest.Builder createManifest(String participantContextId, VerifiableCredential vc) {
            return VerifiableCredentialManifest.Builder.newInstance()
                    .verifiableCredentialContainer(new VerifiableCredentialContainer(RAW_VC, CredentialFormat.VC1_0_JWT, vc))
                    .participantContextId(participantContextId);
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
                .registerServiceMock(DidResolverRegistry.class, DID_RESOLVER_REGISTRY);

        @Override
        protected Header authorizeUser(String participantContextId, IdentityHub identityHub) {
            return authorizeTokenBased(participantContextId, identityHub);
        }
    }

    @Nested
    @PostgresqlIntegrationTest
    class Postgres extends Tests {
        static final String DB_NAME = "runtime";
        @Order(0)
        @RegisterExtension
        static final SharedPostgresqlEndToEndExtension POSTGRESQL_EXTENSION = new SharedPostgresqlEndToEndExtension();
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
                .registerServiceMock(DidResolverRegistry.class, DID_RESOLVER_REGISTRY);


        @Override
        protected Header authorizeUser(String participantContextId, IdentityHub identityHub) {
            return authorizeTokenBased(participantContextId, identityHub);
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
                .build();

        @Order(1)
        @RegisterExtension
        static final RuntimeExtension IDENTITY_HUB_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
                .name(IH_RUNTIME_NAME)
                .modules(DefaultRuntimes.IdentityHub.MODULES_OAUTH2)
                .endpoints(DefaultRuntimes.IdentityHub.ENDPOINTS.build())
                .configurationProvider(DefaultRuntimes.IdentityHub::config)
                .configurationProvider(OAUTH_2_EXTENSION::getConfig)
                .paramProvider(IdentityHub.class, IdentityHub::forContext)
                .build()
                .registerServiceMock(DidResolverRegistry.class, DID_RESOLVER_REGISTRY);


        @Override
        protected Header authorizeUser(String participantContextId, IdentityHub identityHub) {
            return authorizeOauth2(participantContextId, identityHub, OAUTH_2_EXTENSION.getAuthServer());
        }
    }

    @Nested
    @EndToEndTest
    class PostgresOauth2 extends Tests {
        static final String ISSUER = "issuer";
        static final String DB_NAME = "runtime";

        @Order(0)
        @RegisterExtension
        static final OauthServerEndToEndExtension OAUTH_2_EXTENSION = OauthServerEndToEndExtension.Builder.newInstance()
                .issuer(ISSUER)
                .build();
        @Order(0)
        @RegisterExtension
        static final SharedPostgresqlEndToEndExtension POSTGRESQL_EXTENSION = new SharedPostgresqlEndToEndExtension();
        @Order(1)
        @RegisterExtension
        static final BeforeAllCallback POSTGRES_CONTAINER_STARTER = context -> {
            POSTGRESQL_EXTENSION.createDatabase(DB_NAME, "identityhub");
        };
        @Order(2)
        @RegisterExtension
        static final RuntimeExtension IDENTITY_HUB_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
                .name(IH_RUNTIME_NAME)
                .modules(DefaultRuntimes.IdentityHub.SQL_OAUTH2_MODULES)
                .endpoints(DefaultRuntimes.IdentityHub.ENDPOINTS.build())
                .configurationProvider(DefaultRuntimes.IdentityHub::config)
                .configurationProvider(() -> POSTGRESQL_EXTENSION.configFor(DB_NAME))
                .configurationProvider(OAUTH_2_EXTENSION::getConfig)
                .paramProvider(IdentityHub.class, IdentityHub::forContext)
                .build()
                .registerServiceMock(DidResolverRegistry.class, DID_RESOLVER_REGISTRY);


        @Override
        protected Header authorizeUser(String participantContextId, IdentityHub identityHub) {
            return authorizeOauth2(participantContextId, identityHub, OAUTH_2_EXTENSION.getAuthServer());
        }
    }
}
