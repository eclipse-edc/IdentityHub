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

package org.eclipse.edc.identityhub.tests;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import io.restassured.http.Header;
import io.restassured.response.ValidatableResponse;
import org.eclipse.edc.api.authentication.OauthServerEndToEndExtension;
import org.eclipse.edc.iam.decentralizedclaims.sts.spi.store.StsAccountStore;
import org.eclipse.edc.iam.did.spi.document.VerificationMethod;
import org.eclipse.edc.identityhub.spi.did.events.DidDocumentPublished;
import org.eclipse.edc.identityhub.spi.did.model.DidState;
import org.eclipse.edc.identityhub.spi.did.store.DidResourceStore;
import org.eclipse.edc.identityhub.spi.keypair.KeyPairFeature;
import org.eclipse.edc.identityhub.spi.keypair.KeyPairService;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairActivated;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairAdded;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairDeactivated;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairRevoked;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairRotated;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState;
import org.eclipse.edc.identityhub.spi.keypair.store.KeyPairResourceStore;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.identityhub.tests.fixtures.DefaultRuntimes;
import org.eclipse.edc.identityhub.tests.fixtures.SharedPostgresqlEndToEndExtension;
import org.eclipse.edc.identityhub.tests.fixtures.credentialservice.IdentityHub;
import org.eclipse.edc.junit.annotations.EndToEndTest;
import org.eclipse.edc.junit.annotations.PostgresqlIntegrationTest;
import org.eclipse.edc.junit.extensions.ComponentRuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.event.EventRouter;
import org.eclipse.edc.spi.event.EventSubscriber;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.security.Vault;
import org.eclipse.edc.spi.system.configuration.ConfigFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.vault.VaultContainer;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.restassured.http.ContentType.JSON;
import static java.util.stream.IntStream.range;
import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.identityhub.tests.fixtures.TestData.IH_RUNTIME_NAME;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeOauth2;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeTokenBased;
import static org.eclipse.edc.identityhub.tests.fixtures.common.AbstractIdentityHub.SUPER_USER;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@SuppressWarnings("JUnitMalformedDeclaration")
public class KeyPairResourceApiEndToEndTest {

    private static final String PARTICIPANT_CONTEXT_ID = "user1";
    private static final String PARTICIPANT_DID = "did:web:" + PARTICIPANT_CONTEXT_ID;
    private static final String GENERATE_NEW_KEY = "{\"keyGeneratorParams\": {\"algorithm\": \"EC\"}}";

    abstract static class Tests {

        @AfterEach
        void tearDown(IdentityHubParticipantContextService pcService, DidResourceStore didResourceStore, KeyPairResourceStore keyPairResourceStore, StsAccountStore accountStore) {
            // purge all users, dids, keypairs

            pcService.query(QuerySpec.none()).getContent()
                    .forEach(pc -> pcService.deleteParticipantContext(pc.getParticipantContextId()).orElseThrow(f -> new RuntimeException(f.getFailureDetail())));

            didResourceStore.query(QuerySpec.none()).forEach(dr -> didResourceStore.deleteById(dr.getDid()).orElseThrow(f -> new RuntimeException(f.getFailureDetail())));

            keyPairResourceStore.query(QuerySpec.none()).getContent()
                    .forEach(kpr -> keyPairResourceStore.deleteById(kpr.getId()).orElseThrow(f -> new RuntimeException(f.getFailureDetail())));

            accountStore.findAll(QuerySpec.none())
                    .forEach(sts -> accountStore.deleteById(sts.getId()).orElseThrow(f -> new RuntimeException(f.getFailureDetail())));
        }

        @Test
        void findById_notAuthorized(IdentityHub identityHub) {

            identityHub.createParticipant(PARTICIPANT_CONTEXT_ID);

            // create a second user
            var authHeader = authorizeUser("user2", identityHub);

            var key = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();

            // attempt to publish user1's DID document, which should fail
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(authHeader)
                    .get("/v1/participants/%s/keypairs/%s".formatted(PARTICIPANT_CONTEXT_ID, key))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403)
                    .body(notNullValue());
        }

        @Test
        void findById(IdentityHub identityHub) {
            var superUserKey = authorizeUser(SUPER_USER, identityHub);
            var token = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);

            var key = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();

            assertThat(Arrays.asList(token, superUserKey))
                    .allSatisfy(t -> identityHub.getIdentityEndpoint().baseRequest()
                            .contentType(JSON)
                            .header(t)
                            .get("/v1/participants/%s/keypairs/%s".formatted(PARTICIPANT_CONTEXT_ID, key))
                            .then()
                            .log().ifValidationFails()
                            .statusCode(200)
                            .body(notNullValue()));
        }

        @Test
        void findForParticipant_notAuthorized(IdentityHub identityHub) {

            identityHub.createParticipant(PARTICIPANT_CONTEXT_ID);

            // create second user
            var user2Auth = authorizeUser("user2", identityHub);

            identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID);

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(user2Auth)
                    .get("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);
        }

        @Test
        void findForParticipant(IdentityHub identityHub) {
            var superUserKey = authorizeUser(SUPER_USER, identityHub);
            var token = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID);

            assertThat(Arrays.asList(token, superUserKey))
                    .allSatisfy(authHeader -> identityHub.getIdentityEndpoint().baseRequest()
                            .contentType(JSON)
                            .header(authHeader)
                            .get("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                            .then()
                            .log().ifValidationFails()
                            .statusCode(200)
                            .body(notNullValue()));

        }

        @Test
        void addKeyPair(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairAdded.class, subscriber);

            var superUserKey = authorizeUser(SUPER_USER, identityHub);
            var token = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);

            assertThat(Arrays.asList(token, superUserKey))
                    .allSatisfy(authHeader -> {
                        var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID)
                                .build();
                        identityHub.getIdentityEndpoint().baseRequest()
                                .contentType(JSON)
                                .header(authHeader)
                                .body(keyDesc)
                                .put("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                                .then()
                                .log().ifValidationFails()
                                .statusCode(204)
                                .body(notNullValue());

                        assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID))
                                .hasSizeGreaterThanOrEqualTo(2)
                                .anyMatch(kpr -> kpr.getKeyId().equals(keyDesc.getKeyId()));
                        verify(subscriber).on(argThat(env -> {
                            var evt = (KeyPairAdded) env.getPayload();
                            return evt.getParticipantContextId().equals(PARTICIPANT_CONTEXT_ID) &&
                                    evt.getKeyPairResource().getId().equals(keyDesc.getResourceId()) &&
                                    evt.getKeyId().equals(keyDesc.getKeyId());
                        }));
                    });
        }

        @Test
        void addKeyPair_withPrivateJwk_shouldFail(IdentityHub identityHub, EventRouter router) throws JOSEException {
            var token = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            // registered once the participant context and its initial key pair exist
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairAdded.class, subscriber);

            // a full key pair, pasted by mistake, must not end up in the DID document
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID)
                    .keyGeneratorParams(null)
                    .publicKeyJwk(new ECKeyGenerator(Curve.P_256).generate().toJSONObject())
                    .build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(token)
                    .body(keyDesc)
                    .put("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(containsString("must not contain private key material"));

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID))
                    .noneMatch(kpr -> kpr.getKeyId().equals(keyDesc.getKeyId()));
            verifyNoInteractions(subscriber);
        }

        @Test
        void addKeyPair_notAuthorized(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairAdded.class, subscriber);

            identityHub.createParticipant(PARTICIPANT_CONTEXT_ID);

            var header = authorizeUser("user2", identityHub);

            // attempt to publish user1's DID document, which should fail
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(header)
                    .body(keyDesc)
                    .put("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403)
                    .body(notNullValue());

            verify(subscriber, never()).on(argThat(env -> {
                if (env.getPayload() instanceof KeyPairAdded evt) {
                    return evt.getKeyPairResource().getKeyId().equals(keyDesc.getKeyId());
                }
                return false;
            }));
        }

        @ParameterizedTest(name = "key ID: {0}")
        @ValueSource(strings = {"new-key-id", "did:web:user2#new-key-id", "did:web:user1", "did:web:user1#"})
        void addKeyPair_whenKeyIdNotDidUrlOfParticipant_expect400(String keyId, IdentityHub identityHub, Vault vault) {
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);

            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).keyId(keyId).build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(auth)
                    .body(keyDesc)
                    .put("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(containsString("must be a DID URL of the participant's DID"));

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).noneMatch(kp -> kp.getKeyId().equals(keyId));
            assertThat(vault.resolveSecret(PARTICIPANT_CONTEXT_ID, keyDesc.getPrivateKeyAlias())).isNull();
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"rotate", "revoke"})
        void replaceKeyPair_whenSuccessorKeyIdNotDidUrlOfParticipant_expect400(String operation, IdentityHub identityHub) {
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyPairId = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();

            var successor = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).keyId("successor-key").build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(auth)
                    .body(successor)
                    .post("/v1/participants/%s/keypairs/%s/%s".formatted(PARTICIPANT_CONTEXT_ID, keyPairId, operation))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(containsString("must be a DID URL of the participant's DID"));

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).noneMatch(kp -> kp.getKeyId().equals("successor-key"));
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"rotate", "revoke"})
        void replaceKeyPair_whenSuccessorHasOtherUsages_expect400(String operation, IdentityHub identityHub) {
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            // the initial key pair has all usages
            var keyPairId = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).iterator().next().getId();

            var successor = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).usage(Set.of(KeyPairUsage.PRESENTATION_SIGNING)).active(true).build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(auth)
                    .body(successor)
                    .post("/v1/participants/%s/keypairs/%s/%s".formatted(PARTICIPANT_CONTEXT_ID, keyPairId, operation))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(containsString("must have the same usages"));

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(1)
                    .allMatch(kpr -> kpr.getState() == KeyPairState.ACTIVATED.code());
        }

        @Test
        void addKeyPair_participantNotFound(IdentityHub identityHub, EventRouter router) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairAdded.class, subscriber);


            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).keyId(PARTICIPANT_DID + "#new-key-id").build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(superUserAuth)
                    .body(keyDesc)
                    .put("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(404)
                    .body(notNullValue());

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).isEmpty();
            verifyNoInteractions(subscriber);
        }

        @Test
        void addKeyPair_participantDeactivated(IdentityHub identityHub, EventRouter router) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairAdded.class, subscriber);


            identityHub.createParticipant(PARTICIPANT_CONTEXT_ID);

            // deactivate participant
            identityHub.getIdentityEndpoint().baseRequest()
                    .header(superUserAuth)
                    .contentType(JSON)
                    .post("/v1/participants/%s/state?isActive=false".formatted(PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204);


            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).keyId(PARTICIPANT_DID + "#new-key-id").build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(superUserAuth)
                    .body(keyDesc)
                    .put("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(containsString("To add a key pair, the ParticipantContext with ID 'user1' must be in state"));

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(1)
                    .noneMatch(kpr -> kpr.getKeyId().equals(keyDesc.getKeyId()));
            verify(subscriber, never()).on(argThat(e -> e.getPayload() instanceof KeyPairAdded evt && evt.getKeyId().equals(keyDesc.getKeyId())));
        }

        @Test
        void addKeyPair_withoutActivate(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairActivated.class, subscriber);


            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);

            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID)
                    .active(false)
                    .build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(auth)
                    .body(keyDesc)
                    .put("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID))
                    .hasSizeGreaterThanOrEqualTo(2)
                    .anyMatch(kpr -> kpr.getState() == KeyPairState.CREATED.code());
            verify(subscriber, never()).on(argThat(evt -> evt.getPayload() instanceof KeyPairActivated kpa && kpa.getKeyId().equals(keyDesc.getKeyId())));
        }

        @Test
        void rotate_withSuperUserToken(IdentityHub identityHub, EventRouter router) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairRotated.class, subscriber);
            router.registerSync(KeyPairAdded.class, subscriber);


            identityHub.createParticipant(PARTICIPANT_CONTEXT_ID);

            var keyPairId = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();

            // attempt to publish user1's DID document, which should fail
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(superUserAuth)
                    .body(keyDesc)
                    .post("/v1/participants/%s/keypairs/%s/rotate".formatted(PARTICIPANT_CONTEXT_ID, keyPairId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            // verify that the "rotated" event fired once
            verify(subscriber).on(argThat(env -> {
                if (env.getPayload() instanceof KeyPairRotated evt) {
                    return evt.getParticipantContextId().equals(PARTICIPANT_CONTEXT_ID);
                }
                return false;
            }));
            // verify that the correct "added" event fired
            verify(subscriber).on(argThat(env -> {
                if (env.getPayload() instanceof KeyPairAdded evt) {
                    return evt.getKeyPairResource().getId().equals(keyDesc.getResourceId()) &&
                            evt.getKeyId().equals(keyDesc.getKeyId());
                }
                return false;
            }));
        }

        @ParameterizedTest(name = "New KeyID {0}")
        @ValueSource(strings = {"did:web:user1#new-key-id"})
        void rotate_withUserToken(String keyId, IdentityHub identityHub, EventRouter router, StsAccountStore accountStore) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairRotated.class, subscriber);
            router.registerSync(KeyPairAdded.class, subscriber);


            var userAuth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);

            var keyPairId = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();

            // attempt to publish user1's DID document, which should fail
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID)
                    .privateKeyAlias("new-key-alias")
                    .keyId(keyId)
                    .build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(userAuth)
                    .body(keyDesc)
                    .post("/v1/participants/%s/keypairs/%s/rotate".formatted(PARTICIPANT_CONTEXT_ID, keyPairId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            // verify that the "rotated" event fired once
            verify(subscriber).on(argThat(env -> {
                if (env.getPayload() instanceof KeyPairRotated evt) {
                    return evt.getParticipantContextId().equals(PARTICIPANT_CONTEXT_ID);
                }
                return false;
            }));
            // verify that the correct "added" event fired
            verify(subscriber).on(argThat(env -> {
                if (env.getPayload() instanceof KeyPairAdded evt) {
                    return evt.getKeyPairResource().getId().equals(keyDesc.getResourceId()) &&
                            evt.getKeyId().equals(keyDesc.getKeyId());
                }
                return false;
            }));

        }

        @Test
        void rotate_withoutNewKey(IdentityHub identityHub, EventRouter router, StsAccountStore accountStore) {

            var userAuth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);

            var keyPairId = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();

            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairRotated.class, subscriber);
            router.registerSync(KeyPairAdded.class, subscriber);


            // attempt to publish user1's DID document, which should fail
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(userAuth)
                    .post("/v1/participants/%s/keypairs/%s/rotate".formatted(PARTICIPANT_CONTEXT_ID, keyPairId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            // verify that the "rotated" event fired once
            verify(subscriber).on(argThat(env -> {
                if (env.getPayload() instanceof KeyPairRotated evt) {
                    return evt.getParticipantContextId().equals(PARTICIPANT_CONTEXT_ID);
                }
                return false;
            }));

            assertNothingAddedWithoutRequest(identityHub, keyPairId, KeyPairState.ROTATED);
        }

        @Test
        void rotate_notAuthorized(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairRotated.class, subscriber);


            identityHub.createParticipant(PARTICIPANT_CONTEXT_ID);

            var user2 = "user2";
            var invalidAuth = authorizeUser(user2, identityHub);

            var keyId = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();

            // attempt to publish user1's DID document, which should fail
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(invalidAuth)
                    .body(keyDesc)
                    .post("/v1/participants/%s/keypairs/%s/rotate".formatted(PARTICIPANT_CONTEXT_ID, keyId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403)
                    .body(notNullValue());

            // make sure that the event to add the _new_ keypair was never fired
            verify(subscriber, never()).on(argThat(env -> {
                if (env.getPayload() instanceof KeyPairRotated evt) {
                    return evt.getParticipantContextId().equals(PARTICIPANT_CONTEXT_ID) && evt.getKeyPairResource().getKeyId().equals(keyDesc.getKeyId());
                }
                return false;
            }));
        }

        @Test
        void rotate_withNewKey_shouldUpdateDidDocument(IdentityHub identityHub, EventRouter router, Vault vault) {

            var userAuth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyPair = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).stream().findFirst().orElseThrow();

            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairRotated.class, subscriber);
            router.registerSync(KeyPairAdded.class, subscriber);

            var originalAlias = PARTICIPANT_CONTEXT_ID + "-alias";
            var originalKeyId = PARTICIPANT_DID + "#" + PARTICIPANT_CONTEXT_ID + "-key";
            var newPrivateKeyAlias = "new-alias";
            var newKeyId = PARTICIPANT_DID + "#new-keyId";
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID)
                    .active(true)
                    .usage(Set.of(KeyPairUsage.values()))
                    .privateKeyAlias(newPrivateKeyAlias)
                    .keyId(newKeyId)
                    .build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(userAuth)
                    .body(keyDesc)
                    .post("/v1/participants/%s/keypairs/%s/rotate".formatted(PARTICIPANT_CONTEXT_ID, keyPair.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            verify(subscriber).on(argThat(evt -> evt.getPayload() instanceof KeyPairRotated));
            verify(subscriber).on(argThat(evt -> evt.getPayload() instanceof KeyPairAdded));
            var didDoc = identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID);
            assertThat(didDoc).isNotEmpty()
                    .allSatisfy(doc -> assertThat(doc.getVerificationMethod()).hasSize(2)
                            .anyMatch(vm -> vm.getId().equals(originalKeyId)) // the original (now-rotated) key
                            .anyMatch(vm -> vm.getId().equals(newKeyId))); // the new key
            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).stream().filter(kpr -> kpr.getKeyId().equals(originalKeyId)))
                    .allMatch(kpr -> kpr.getState() == KeyPairState.ROTATED.code());
            assertThat(vault.resolveSecret(PARTICIPANT_CONTEXT_ID, originalAlias)).isNull();
            assertThat(vault.resolveSecret(PARTICIPANT_CONTEXT_ID, newPrivateKeyAlias)).isNotNull();

        }

        @Test
        void rotate_withNewKey_whenDidNotPublished_shouldNotUpdate(IdentityHub identityHub, EventRouter router, IdentityHubParticipantContextService service) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairRotated.class, subscriber);
            router.registerSync(KeyPairAdded.class, subscriber);
            router.registerSync(DidDocumentPublished.class, subscriber);

            var originalKeyId = PARTICIPANT_DID + "#" + PARTICIPANT_CONTEXT_ID + "-key";

            var p = identityHub.buildParticipantManifest(PARTICIPANT_CONTEXT_ID, originalKeyId)
                    .active(false)
                    .did("did:web:" + PARTICIPANT_CONTEXT_ID)
                    .build();
            service.createParticipantContext(p).orElseThrow(f -> new EdcException(f.getFailureDetail()));

            var userAuth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyPair = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).stream().findFirst().orElseThrow();

            var newPrivateKeyAlias = "new-alias";
            var newKeyId = PARTICIPANT_DID + "#new-keyId";
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID)
                    .active(true)
                    .usage(Set.of(KeyPairUsage.values()))
                    .privateKeyAlias(newPrivateKeyAlias)
                    .keyId(newKeyId)
                    .build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(userAuth)
                    .body(keyDesc)
                    .post("/v1/participants/%s/keypairs/%s/rotate".formatted(PARTICIPANT_CONTEXT_ID, keyPair.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            var didDoc = identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID);
            assertThat(didDoc).isNotEmpty()
                    .allSatisfy(doc -> assertThat(doc.getVerificationMethod()).hasSize(2)
                            .anyMatch(vm -> vm.getId().equals(originalKeyId)) // the original (now-rotated) key
                            .anyMatch(vm -> vm.getId().equals(newKeyId))); // the new key
            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).stream().filter(kpr -> kpr.getKeyId().equals(originalKeyId)))
                    .allMatch(kpr -> kpr.getState() == KeyPairState.ROTATED.code());
            verify(subscriber, never()).on(argThat(evt -> evt.getPayload() instanceof DidDocumentPublished));
        }

        @ParameterizedTest(name = "New Key-ID: {0}")
        @ValueSource(strings = {"did:web:user1#new-keyId"})
        void revoke(String newKeyId, IdentityHub identityHub) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);

            var userAuth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var successors = new AtomicInteger();

            assertThat(Arrays.asList(userAuth, superUserAuth))
                    .allSatisfy(header -> {
                        // each user revokes a key pair of its own, and adds a successor with a key ID of its own: key IDs
                        // identify verification methods in the DID document, so they cannot be shared
                        var keyId = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();
                        var successor = successors.incrementAndGet();
                        var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID)
                                .privateKeyAlias("new-alias-" + successor)
                                .keyId(newKeyId + "-" + successor)
                                .build();

                        identityHub.getIdentityEndpoint().baseRequest()
                                .contentType(JSON)
                                .header(header)
                                .body(keyDesc)
                                .post("/v1/participants/%s/keypairs/%s/revoke".formatted(PARTICIPANT_CONTEXT_ID, keyId))
                                .then()
                                .log().ifValidationFails()
                                .statusCode(204)
                                .body(notNullValue());

                        assertThat(identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(1)
                                .allSatisfy(dd -> {
                                    assertThat(dd.getVerificationMethod()).noneMatch(vm -> vm.getId().equals(keyId));
                                    assertThat(dd.getVerificationMethod()).extracting(VerificationMethod::getId).doesNotHaveDuplicates();
                                });

                    });
        }

        @Test
        void revoke_withoutNewKey(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairRotated.class, subscriber);
            router.registerSync(KeyPairRevoked.class, subscriber);


            var userAuth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);

            var keyPairId = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();
            router.registerSync(KeyPairAdded.class, subscriber);

            // attempt to publish user1's DID document, which should fail
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(userAuth)
                    .post("/v1/participants/%s/keypairs/%s/revoke".formatted(PARTICIPANT_CONTEXT_ID, keyPairId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            // verify that the "rotated" event fired once
            verify(subscriber).on(argThat(env -> {
                if (env.getPayload() instanceof KeyPairRevoked evt) {
                    return evt.getParticipantContextId().equals(PARTICIPANT_CONTEXT_ID);
                }
                return false;
            }));
            assertNothingAddedWithoutRequest(identityHub, keyPairId, KeyPairState.REVOKED);

        }

        @Test
        void revoke_notAuthorized(IdentityHub identityHub) {
            identityHub.createParticipant(PARTICIPANT_CONTEXT_ID);

            var invalidAuth = authorizeUser("user2", identityHub);

            var keyId = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();

            // attempt to publish user1's DID document, which should fail
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(invalidAuth)
                    .body(keyDesc)
                    .post("/v1/participants/%s/keypairs/%s/revoke".formatted(PARTICIPANT_CONTEXT_ID, keyId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403)
                    .body(notNullValue());
        }

        @Test
        void getAll(IdentityHub identityHub) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            range(0, 10)
                    .forEach(i -> {
                        var participantId = "user" + i;
                        identityHub.createParticipant(participantId); // implicitly creates a keypair
                    });
            var found = identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(superUserAuth)
                    .get("/v1/keypairs")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .extract().body().as(KeyPairResource[].class);
            assertThat(found).hasSize(11); //10 + 1 for the super user
        }

        @Test
        void getAll_withPaging(IdentityHub identityHub) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            range(0, 10)
                    .forEach(i -> {
                        var participantId = "user" + i;
                        identityHub.createParticipant(participantId); // implicitly creates a keypair
                    });
            var found = identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(superUserAuth)
                    .get("/v1/keypairs?offset=2&limit=4")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .extract().body().as(KeyPairResource[].class);
            assertThat(found).hasSize(4);
        }

        @Test
        void getAll_withDefaultPaging(IdentityHub identityHub) {
            var superUserAuth = authorizeUser(SUPER_USER, identityHub);
            range(0, 70)
                    .forEach(i -> {
                        var participantId = "user" + i;
                        identityHub.createParticipant(participantId); // implicitly creates a keypair
                    });
            var found = identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(superUserAuth)
                    .get("/v1/keypairs")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .extract().body().as(KeyPairResource[].class);
            assertThat(found).hasSize(50);
        }

        @Test
        void getAll_notAuthorized(IdentityHub identityHub) {

            range(0, 10)
                    .forEach(i -> {
                        var participantId = "user" + i;
                        identityHub.createParticipant(participantId); // implicitly creates a keypair
                    });
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .get("/v1/keypairs")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(401);
        }

        @Test
        void getAll_notAdmin(IdentityHub identityHub) {
            var userAuth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(userAuth)
                    .get("/v1/keypairs")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);
        }

        @Test
        void activate_superUserToken(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairActivated.class, subscriber);

            var superUserAuth = authorizeUser(SUPER_USER, identityHub);

            identityHub.createParticipant(PARTICIPANT_CONTEXT_ID);
            var keyDescriptor = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID);
            var keyPairId = keyDescriptor.getResourceId();

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(superUserAuth)
                    .post("/v1/participants/%s/keypairs/%s/activate".formatted(PARTICIPANT_CONTEXT_ID, keyPairId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            assertThat(identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID))
                    .hasSize(1)
                    .anySatisfy(dd -> assertThat(dd.getVerificationMethod()).hasSize(2).anyMatch(vm -> vm.getId().equals(keyDescriptor.getKeyId())));

            assertThat(identityHub.getDidResourceForParticipant("did:web:" + PARTICIPANT_CONTEXT_ID).getState()).isEqualTo(DidState.PUBLISHED.code());
            verify(subscriber).on(argThat(e -> e.getPayload() instanceof KeyPairActivated kpa && kpa.getKeyPairResource().getId().equals(keyPairId)));
        }

        @Test
        void activate_userToken(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairActivated.class, subscriber);
            router.registerSync(DidDocumentPublished.class, subscriber);


            var userAuth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            assertThat(identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID))
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).hasSize(1));

            var keyDescriptor = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).active(false).build();
            identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID, keyDescriptor);
            var keyPairId = keyDescriptor.getResourceId();

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(userAuth)
                    .post("/v1/participants/%s/keypairs/%s/activate".formatted(PARTICIPANT_CONTEXT_ID, keyPairId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            assertThat(identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID))
                    .hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod())
                            .hasSize(2)
                            .anyMatch(vm -> vm.getId().equals(keyDescriptor.getKeyId())));

            assertThat(identityHub.getDidResourceForParticipant("did:web:" + PARTICIPANT_CONTEXT_ID).getState()).isEqualTo(DidState.PUBLISHED.code());
            verify(subscriber).on(argThat(e -> e.getPayload() instanceof KeyPairActivated kpa && kpa.getKeyPairResource().getId().equals(keyPairId)));
            // publishes did when creating the user, and when activating
            verify(subscriber, atLeast(2)).on(argThat(e -> e.getPayload() instanceof DidDocumentPublished));
        }

        @Test
        void activate_whenParticipantNotActive_shouldNotPublishDid(IdentityHub identityHub, EventRouter router, IdentityHubParticipantContextService service) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairActivated.class, subscriber);

            var p = identityHub.buildParticipantManifest(PARTICIPANT_CONTEXT_ID, PARTICIPANT_DID + "#" + PARTICIPANT_CONTEXT_ID + "-key")
                    .active(false)
                    .did("did:web:" + PARTICIPANT_CONTEXT_ID)
                    .build();
            service.createParticipantContext(p).orElseThrow(f -> new EdcException(f.getFailureDetail()));

            var header = authorizeUser(p.getParticipantContextId(), identityHub);

            var keyDescriptor = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID);
            var keyPairId = keyDescriptor.getResourceId();

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(header)
                    .post("/v1/participants/%s/keypairs/%s/activate".formatted(PARTICIPANT_CONTEXT_ID, keyPairId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            // DID should contain 2 VerificationMethods, one of with should be the newly activated one
            assertThat(identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID))
                    .hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod())
                            .hasSize(2)
                            .anyMatch(vm -> vm.getId().equals(keyDescriptor.getKeyId())));

            assertThat(identityHub.getDidResourceForParticipant("did:web:" + PARTICIPANT_CONTEXT_ID).getState()).isNotEqualTo(DidState.PUBLISHED.code());
            // all key pairs should be ACTIVATED
            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID))
                    .allMatch(kpr -> kpr.getState() == KeyPairState.ACTIVATED.code());

            verify(subscriber).on(argThat(e -> e.getPayload() instanceof KeyPairActivated kpa && kpa.getKeyPairResource().getId().equals(keyPairId)));
        }

        @Test
        void activate_notExists(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairActivated.class, subscriber);

            var superUserAuth = authorizeUser(SUPER_USER, identityHub);

            var userAuth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyPairId = "non-exist-keypair-id";

            assertThat(Arrays.asList(userAuth, superUserAuth))
                    .allSatisfy(auth -> {
                        reset(subscriber);
                        identityHub.getIdentityEndpoint().baseRequest()
                                .contentType(JSON)
                                .header(auth)
                                .post("/v1/participants/%s/keypairs/%s/activate".formatted(PARTICIPANT_CONTEXT_ID, keyPairId))
                                .then()
                                .log().ifError()
                                .statusCode(404)
                                .body(notNullValue());

                        assertThat(identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID))
                                .hasSize(1)
                                .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).noneMatch(vm -> vm.getId().equals(keyPairId)));

                        verifyNoInteractions(subscriber);
                    });
        }

        @Test
        void activate_notAuthorized(IdentityHub identityHub) {

            identityHub.createParticipant(PARTICIPANT_CONTEXT_ID);
            var keyId = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();
            var attackerToken = authorizeUser("attacker", identityHub);

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(attackerToken)
                    .post("/v1/participants/%s/keypairs/%s/activate".formatted(PARTICIPANT_CONTEXT_ID, keyId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403)
                    .body(notNullValue());

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID))
                    .hasSize(2)
                    .anyMatch(keyPairResource -> keyPairResource.getId().equals(keyId) && keyPairResource.getState() != KeyPairState.ACTIVATED.code());
        }

        @Test
        void activate_illegalState(IdentityHub identityHub) {

            var token = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyPairId = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();

            // first revoke the key, which puts it in the REVOKED state
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(token)
                    .post("/v1/participants/%s/keypairs/%s/revoke".formatted(PARTICIPANT_CONTEXT_ID, keyPairId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            // now attempt to activate
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(token)
                    .post("/v1/participants/%s/keypairs/%s/activate".formatted(PARTICIPANT_CONTEXT_ID, keyPairId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(notNullValue());
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"rotate", "revoke"})
        void replaceKeyPair_withGeneratorParams_shouldCompleteNewKey(String operation, IdentityHub identityHub) {
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyPair = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).iterator().next();

            changeKeyPair(identityHub, auth, keyPair.getId(), operation, GENERATE_NEW_KEY).statusCode(204);

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID))
                    .filteredOn(kpr -> !kpr.getId().equals(keyPair.getId()))
                    .hasSize(1)
                    .allMatch(kpr -> kpr.getKeyId().startsWith(PARTICIPANT_DID + "#") && !kpr.getKeyId().equals(keyPair.getKeyId()) &&
                            kpr.getState() == KeyPairState.ACTIVATED.code() && kpr.isDefaultPair() && kpr.getUsage().equals(keyPair.getUsage()));
        }

        @Test
        void rotateAndRevoke_withNewKey_shouldAddOneEach(IdentityHub identityHub) {
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyPairId = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).iterator().next().getId();

            changeKeyPair(identityHub, auth, keyPairId, "rotate", GENERATE_NEW_KEY).statusCode(204);
            // a rotated key pair cannot be rotated again
            changeKeyPair(identityHub, auth, keyPairId, "rotate", GENERATE_NEW_KEY).statusCode(400);
            changeKeyPair(identityHub, auth, keyPairId, "revoke", GENERATE_NEW_KEY).statusCode(204);
            // revoking it again has no effect
            changeKeyPair(identityHub, auth, keyPairId, "revoke", GENERATE_NEW_KEY).statusCode(204);

            assertConsistent(identityHub, keyPairId, 2);
        }

        @Test
        void revoke_withNewKey_shouldEqualSeparateRequests(IdentityHub identityHub) {
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var oldKey1 = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();
            var oldKey2 = identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID).getResourceId();
            changeKeyPair(identityHub, auth, oldKey1, "rotate").statusCode(204);
            changeKeyPair(identityHub, auth, oldKey2, "rotate").statusCode(204);
            var newKey1 = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).active(true).build();
            var newKey2 = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).active(true).build();

            // one request
            identityHub.getIdentityEndpoint().baseRequest().contentType(JSON).header(auth).body(newKey1)
                    .post("/v1/participants/%s/keypairs/%s/revoke".formatted(PARTICIPANT_CONTEXT_ID, oldKey1))
                    .then().log().ifValidationFails().statusCode(204);
            // two requests
            changeKeyPair(identityHub, auth, oldKey2, "revoke").statusCode(204);
            identityHub.getIdentityEndpoint().baseRequest().contentType(JSON).header(auth).body(newKey2)
                    .put("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                    .then().log().ifValidationFails().statusCode(204);

            var keyPairs = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).stream().collect(Collectors.toMap(KeyPairResource::getId, Function.identity()));
            assertThat(keyPairs.get(oldKey1).getState()).isEqualTo(keyPairs.get(oldKey2).getState()).isEqualTo(KeyPairState.REVOKED.code());
            assertThat(keyPairs.get(newKey1.getResourceId())).usingRecursiveComparison()
                    .comparingOnlyFields("state", "usage", "defaultPair", "keyContext", "privateKeyManaged")
                    .isEqualTo(keyPairs.get(newKey2.getResourceId()));
            assertThat(identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).extracting(VerificationMethod::getId)
                            .contains(newKey1.getKeyId(), newKey2.getKeyId()).doesNotHaveDuplicates());
        }

        @Test
        void addKeyPair_makeDefault_shouldReplaceDefault(IdentityHub identityHub) {
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).usage(Set.of(KeyPairUsage.values())).active(true).build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(auth)
                    .body(keyDesc)
                    .put("/v1/participants/%s/keypairs?makeDefault=true".formatted(PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204);

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(2)
                    .allSatisfy(kpr -> assertThat(kpr.isDefaultPair()).isEqualTo(kpr.getId().equals(keyDesc.getResourceId())));
        }

        @Test
        void addKeyPair_makeDefault_whenInactive_expect400(IdentityHub identityHub) {
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);

            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(auth)
                    .body(identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).active(false).build())
                    .put("/v1/participants/%s/keypairs?makeDefault=true".formatted(PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400);

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(1);
        }

        @Test
        void deactivateAndReactivate(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairDeactivated.class, subscriber);
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).active(true).build();
            identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID, keyDesc);

            changeKeyPair(identityHub, auth, keyDesc.getResourceId(), "deactivate").statusCode(204);

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID))
                    .anyMatch(kpr -> kpr.getId().equals(keyDesc.getResourceId()) && kpr.getState() == KeyPairState.CREATED.code() && !kpr.isDefaultPair());
            assertThat(identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(1).allSatisfy(dd -> {
                assertThat(dd.getVerificationMethod()).hasSize(1).noneMatch(vm -> vm.getId().equals(keyDesc.getKeyId()));
                assertThat(dd.getAuthentication()).doesNotContain(keyDesc.getKeyId());
            });
            assertThat(identityHub.getDidResourceForParticipant(PARTICIPANT_DID).getState()).isEqualTo(DidState.PUBLISHED.code());
            verify(subscriber).on(argThat(env -> env.getPayload() instanceof KeyPairDeactivated evt && evt.getKeyId().equals(keyDesc.getKeyId())));

            changeKeyPair(identityHub, auth, keyDesc.getResourceId(), "activate").statusCode(204);

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).allMatch(kpr -> kpr.getState() == KeyPairState.ACTIVATED.code());
            assertThat(identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).hasSize(2).anyMatch(vm -> vm.getId().equals(keyDesc.getKeyId())));
        }

        @Test
        void deactivate_whenLastActiveForUsage_expect400(IdentityHub identityHub) {
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyPair = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).iterator().next();
            // covers only one of the usages
            identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID, identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).active(true).build());

            changeKeyPair(identityHub, auth, keyPair.getId(), "deactivate").statusCode(400)
                    .body(containsString("sign_credentials"))
                    .body(containsString("sign_token"))
                    .body(not(containsString("sign_presentation")));

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).allMatch(kpr -> kpr.getState() == KeyPairState.ACTIVATED.code());
            assertThat(identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).hasSize(2));
        }

        @Test
        void deactivate_notAuthorized(IdentityHub identityHub) {
            identityHub.createParticipant(PARTICIPANT_CONTEXT_ID);
            var keyPairId = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).iterator().next().getId();

            changeKeyPair(identityHub, authorizeUser("attacker", identityHub), keyPairId, "deactivate").statusCode(403);
        }

        protected abstract Header authorizeUser(String participantContextId, IdentityHub identityHub);

        protected ValidatableResponse changeKeyPair(IdentityHub identityHub, Header auth, String keyPairId, String operation) {
            return changeKeyPair(identityHub, auth, keyPairId, operation, "");
        }

        protected ValidatableResponse changeKeyPair(IdentityHub identityHub, Header auth, String keyPairId, String operation, String body) {
            return identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(auth)
                    .body(body)
                    .post("/v1/participants/%s/keypairs/%s/%s".formatted(PARTICIPANT_CONTEXT_ID, keyPairId, operation))
                    .then()
                    .log().ifValidationFails();
        }

        /**
         * Asserts that the old key pair is revoked, and that the given number of active key pairs is in the store and in the DID document.
         */
        protected void assertConsistent(IdentityHub identityHub, String revokedId, int expectedActive) {
            var keyPairs = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID);
            assertThat(keyPairs).hasSize(expectedActive + 1).anyMatch(kpr -> kpr.getId().equals(revokedId) && kpr.getState() == KeyPairState.REVOKED.code());
            var activeKeyIds = keyPairs.stream().filter(kpr -> kpr.getState() == KeyPairState.ACTIVATED.code()).map(KeyPairResource::getKeyId).toList();
            assertThat(activeKeyIds).hasSize(expectedActive).doesNotHaveDuplicates();
            assertThat(keyPairs).filteredOn(KeyPairResource::isDefaultPair).hasSize(1);
            assertThat(identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).extracting(VerificationMethod::getId).containsExactlyInAnyOrderElementsOf(activeKeyIds));
        }

        /**
         * Asserts that no key pair was added, because none was requested. The initial key pair of the participant is not affected.
         */
        protected void assertNothingAddedWithoutRequest(IdentityHub identityHub, String keyPairId, KeyPairState expectedState) {
            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(2)
                    .anyMatch(kpr -> kpr.getId().equals(keyPairId) && kpr.getState() == expectedState.code());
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
                .build();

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
                .build();

        @RepeatedTest(20)
        void rotateAndRevoke_concurrently_shouldBeConsistent(IdentityHub identityHub) {
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyPairId = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).iterator().next().getId();

            var statusCodes = Stream.of("rotate", "revoke")
                    .map(operation -> CompletableFuture.supplyAsync(() -> changeKeyPair(identityHub, auth, keyPairId, operation, GENERATE_NEW_KEY).extract().statusCode()))
                    .toList().stream()
                    .map(CompletableFuture::join)
                    .toList();

            // revoking always succeeds, but a revoked key pair cannot be rotated anymore. Each successful request adds its key pair
            assertThat(statusCodes.get(1)).isEqualTo(204);
            assertConsistent(identityHub, keyPairId, statusCodes.get(0) == 204 ? 2 : 1);
        }

        @RepeatedTest(10)
        void deactivate_concurrently_shouldLeaveOneActive(IdentityHub identityHub) {
            var auth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            identityHub.createKeyPair(PARTICIPANT_CONTEXT_ID, identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID).usage(Set.of(KeyPairUsage.values())).active(true).build());

            // without the lock, each request sees the key pair that the other one deactivates as still active
            var statusCodes = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).stream()
                    .map(keyPair -> CompletableFuture.supplyAsync(() -> changeKeyPair(identityHub, auth, keyPair.getId(), "deactivate").extract().statusCode()))
                    .toList().stream()
                    .map(CompletableFuture::join)
                    .toList();

            assertThat(statusCodes).containsExactlyInAnyOrder(204, 400);
            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(2)
                    .filteredOn(kpr -> kpr.getState() == KeyPairState.ACTIVATED.code()).hasSize(1);
        }

        @Override
        protected Header authorizeUser(String participantContextId, IdentityHub identityHub) {
            return authorizeTokenBased(participantContextId, identityHub);
        }
    }

    @Nested
    @Testcontainers
    @EndToEndTest
    class InMemoryWithTransit extends Tests {
        public static final String VAULT_TOKEN = "root";
        @Container
        static final VaultContainer<?> VAULT = new VaultContainer<>("hashicorp/vault")
                .withVaultToken(VAULT_TOKEN)
                .withEnv("SKIP_SETCAP", "true")
                .withEnv("VAULT_DEV_ROOT_TOKEN_ID", VAULT_TOKEN)
                .withExposedPorts(8200);
        @RegisterExtension
        static final RuntimeExtension IDENTITY_HUB_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
                .name(IH_RUNTIME_NAME)
                .modules(":dist:bom:identityhub-bom", ":core:identity-hub-keypairs-transit")
                .endpoints(DefaultRuntimes.IdentityHub.ENDPOINTS.build())
                .configurationProvider(() -> {
                    var config = DefaultRuntimes.IdentityHub.config();
                    var vaultUrl = String.format("http://localhost:%d", VAULT.getMappedPort(8200));
                    // the transit extensions are only loaded if their feature is selected. They need the HashiCorp Vault
                    // extensions, which are bound to a feature of their own
                    var additionalConfig = Map.of(
                            KeyPairFeature.FEATURE_KEY, KeyPairFeature.TRANSIT,
                            "edc.feature.vault", "hashicorp",
                            "edc.vault.hashicorp.url", vaultUrl,
                            "edc.vault.hashicorp.token", VAULT_TOKEN);

                    return config.merge(ConfigFactory.fromMap(additionalConfig));
                })
                .paramProvider(IdentityHub.class, IdentityHub::forContext)
                .build();

        @BeforeAll
        static void prepare() throws IOException, InterruptedException {
            VAULT.execInContainer("vault", "secrets", "enable", "transit");
        }

        // Transit creates a new version of the key, so a key pair is always added
        @Override
        protected void assertNothingAddedWithoutRequest(IdentityHub identityHub, String keyPairId, KeyPairState expectedState) {
            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID)).hasSize(3)
                    .anyMatch(kpr -> kpr.getId().equals(keyPairId) && kpr.getState() == expectedState.code());
        }

        @Test
        void shouldUseTransitKeyPairService(KeyPairService keyPairService) {
            assertThat(keyPairService.getClass().getSimpleName()).isEqualTo("TransitKeyPairService");
        }

        // we need to override this test and drop the validation of the secret being in the vault, because the Transit-based
        // impl does not store secrets in the vault.
        @Test
        void rotate_withNewKey_shouldUpdateDidDocument(IdentityHub identityHub, EventRouter router, Vault vault) {

            var userAuth = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            var keyPair = identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).stream().findFirst().orElseThrow();

            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairRotated.class, subscriber);
            router.registerSync(KeyPairAdded.class, subscriber);

            var originalAlias = PARTICIPANT_CONTEXT_ID + "-alias";
            var originalKeyId = PARTICIPANT_DID + "#" + PARTICIPANT_CONTEXT_ID + "-key";
            var newPrivateKeyAlias = "new-alias";
            var newKeyId = PARTICIPANT_DID + "#new-keyId";
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID)
                    .active(true)
                    .usage(Set.of(KeyPairUsage.values()))
                    .privateKeyAlias(newPrivateKeyAlias)
                    .keyId(newKeyId)
                    .build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(userAuth)
                    .body(keyDesc)
                    .post("/v1/participants/%s/keypairs/%s/rotate".formatted(PARTICIPANT_CONTEXT_ID, keyPair.getId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204)
                    .body(notNullValue());

            verify(subscriber).on(argThat(evt -> evt.getPayload() instanceof KeyPairRotated));
            verify(subscriber).on(argThat(evt -> evt.getPayload() instanceof KeyPairAdded));
            var didDoc = identityHub.getDidForParticipant(PARTICIPANT_CONTEXT_ID);
            assertThat(didDoc).isNotEmpty()
                    .allSatisfy(doc -> assertThat(doc.getVerificationMethod()).hasSize(2)
                            .anyMatch(vm -> vm.getId().equals(originalKeyId)) // the original (now-rotated) key
                            .anyMatch(vm -> vm.getId().equals(newKeyId))); // the new key
            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID).stream().filter(kpr -> kpr.getKeyId().equals(originalKeyId)))
                    .allMatch(kpr -> kpr.getState() == KeyPairState.ROTATED.code());
        }

        @Override
        protected Header authorizeUser(String participantContextId, IdentityHub identityHub) {
            return authorizeTokenBased(participantContextId, identityHub);
        }

        @ParameterizedTest(name = "with algorithm {0}")
        @ValueSource(strings = {"ed25519", "rsa-2048", "rsa-3072", "rsa-4096", "ecdsa-p256", "ecdsa-p384", "ecdsa-p521"})
        void addKeyPair_withSupportedType(String keyType, IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairAdded.class, subscriber);

            var superUserKey = authorizeUser(SUPER_USER, identityHub);
            var token = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);

            assertThat(Arrays.asList(token, superUserKey))
                    .allSatisfy(authHeader -> {
                        var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID)
                                .keyGeneratorParams(Map.of("type", keyType))
                                .build();
                        identityHub.getIdentityEndpoint().baseRequest()
                                .contentType(JSON)
                                .header(authHeader)
                                .body(keyDesc)
                                .put("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                                .then()
                                .log().ifValidationFails()
                                .statusCode(204)
                                .body(notNullValue());

                        assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID))
                                .hasSizeGreaterThanOrEqualTo(2)
                                .anyMatch(kpr -> kpr.getKeyId().equals(keyDesc.getKeyId()));
                        verify(subscriber).on(argThat(env -> {
                            var evt = (KeyPairAdded) env.getPayload();
                            return evt.getParticipantContextId().equals(PARTICIPANT_CONTEXT_ID) &&
                                    evt.getKeyPairResource().getId().equals(keyDesc.getResourceId()) &&
                                    evt.getKeyId().equals(keyDesc.getKeyId());
                        }));
                    });
        }

        @Test
        void addKeyPair_withAliasContainingSeparator_shouldFail(IdentityHub identityHub, EventRouter router) {
            var token = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);
            // registered once the participant context and its initial key pair exist
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairAdded.class, subscriber);

            // the alias is the last segment of the Transit key name
            var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID)
                    .privateKeyAlias("signing_1")
                    .build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(token)
                    .body(keyDesc)
                    .put("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(containsString("must not contain '_'"));

            assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID))
                    .noneMatch(kpr -> kpr.getKeyId().equals(keyDesc.getKeyId()));
            verifyNoInteractions(subscriber);
        }

        @ParameterizedTest(name = "with algorithm {0}")
        @ValueSource(strings = {"aes128-gcm96", "aes256-gcm96", "chacha20-poly1305", "hmac"})
        void addKeyPair_withUnsupportedType(String keyType, IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(KeyPairAdded.class, subscriber);

            var superUserKey = authorizeUser(SUPER_USER, identityHub);
            var token = authorizeUser(PARTICIPANT_CONTEXT_ID, identityHub);

            assertThat(Arrays.asList(token, superUserKey))
                    .allSatisfy(authHeader -> {
                        var keyDesc = identityHub.createKeyDescriptor(PARTICIPANT_CONTEXT_ID)
                                .keyGeneratorParams(Map.of("type", keyType))
                                .build();
                        identityHub.getIdentityEndpoint().baseRequest()
                                .contentType(JSON)
                                .header(authHeader)
                                .body(keyDesc)
                                .put("/v1/participants/%s/keypairs".formatted(PARTICIPANT_CONTEXT_ID))
                                .then()
                                .log().ifValidationFails()
                                .statusCode(400)
                                .body(notNullValue());

                        assertThat(identityHub.getKeyPairsForParticipant(PARTICIPANT_CONTEXT_ID))
                                .hasSize(1)
                                .noneMatch(kpr -> kpr.getKeyId().equals(keyDesc.getKeyId()));
                        verify(subscriber, never()).on(argThat(env -> {
                            var evt = (KeyPairAdded) env.getPayload();
                            return evt.getParticipantContextId().equals(PARTICIPANT_CONTEXT_ID) &&
                                    evt.getKeyPairResource().getId().equals(keyDesc.getResourceId()) &&
                                    evt.getKeyId().equals(keyDesc.getKeyId());
                        }));
                    });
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
                .build();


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
                .build();

        @Override
        protected Header authorizeUser(String participantContextId, IdentityHub identityHub) {
            return authorizeOauth2(participantContextId, identityHub, OAUTH_2_EXTENSION.getAuthServer());
        }
    }
}
