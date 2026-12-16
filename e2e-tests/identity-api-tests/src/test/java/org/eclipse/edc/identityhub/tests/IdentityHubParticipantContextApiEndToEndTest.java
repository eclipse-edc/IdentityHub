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

import io.restassured.http.ContentType;
import io.restassured.http.Header;
import io.restassured.response.ValidatableResponse;
import org.eclipse.edc.api.authentication.OauthServerEndToEndExtension;
import org.eclipse.edc.iam.decentralizedclaims.sts.spi.store.StsAccountStore;
import org.eclipse.edc.iam.did.spi.document.DidDocument;
import org.eclipse.edc.iam.did.spi.document.Service;
import org.eclipse.edc.iam.did.spi.document.VerificationMethod;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderCredentialRequest;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState;
import org.eclipse.edc.identityhub.spi.credential.request.store.HolderCredentialRequestStore;
import org.eclipse.edc.identityhub.spi.did.DidConstants;
import org.eclipse.edc.identityhub.spi.did.DidDocumentPublisher;
import org.eclipse.edc.identityhub.spi.did.DidDocumentPublisherRegistry;
import org.eclipse.edc.identityhub.spi.did.events.DidDocumentPublished;
import org.eclipse.edc.identityhub.spi.did.model.DidResource;
import org.eclipse.edc.identityhub.spi.did.model.DidState;
import org.eclipse.edc.identityhub.spi.did.store.DidResourceStore;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState;
import org.eclipse.edc.identityhub.spi.keypair.store.KeyPairResourceStore;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextCreated;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextUpdated;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialOffer;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialOfferStatus;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialOfferStore;
import org.eclipse.edc.identityhub.tests.fixtures.DefaultRuntimes;
import org.eclipse.edc.identityhub.tests.fixtures.SharedPostgresqlEndToEndExtension;
import org.eclipse.edc.identityhub.tests.fixtures.credentialservice.IdentityHub;
import org.eclipse.edc.junit.annotations.EndToEndTest;
import org.eclipse.edc.junit.annotations.PostgresqlIntegrationTest;
import org.eclipse.edc.junit.extensions.ComponentRuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContextState;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.event.EventRouter;
import org.eclipse.edc.spi.event.EventSubscriber;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.security.Vault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static io.restassured.http.ContentType.JSON;
import static java.util.stream.IntStream.range;
import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.identityhub.spi.participantcontext.StsAccountProvisioner.CLIENT_SECRET_PROPERTY;
import static org.eclipse.edc.identityhub.tests.fixtures.TestData.IH_RUNTIME_NAME;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeOauth2;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.authorizeTokenBased;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.createCredential;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.createKeyDescriptor;
import static org.eclipse.edc.identityhub.tests.fixtures.TestFunctions.createNewParticipant;
import static org.eclipse.edc.identityhub.tests.fixtures.common.AbstractIdentityHub.SUPER_USER;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@SuppressWarnings("JUnitMalformedDeclaration")
public class IdentityHubParticipantContextApiEndToEndTest {

    abstract static class Tests {

        @AfterEach
        void tearDown(IdentityHubParticipantContextService pcService, DidResourceStore didResourceStore, KeyPairResourceStore keyPairResourceStore, StsAccountStore accountStore) {
            // purge all users, dids, keypairs

            pcService.query(QuerySpec.none()).getContent()
                    .forEach(pc -> pcService.deleteParticipantContext(pc.getParticipantContextId()).getContent());

            didResourceStore.query(QuerySpec.none()).forEach(dr -> didResourceStore.deleteById(dr.getDid()).getContent());

            keyPairResourceStore.query(QuerySpec.none()).getContent()
                    .forEach(kpr -> keyPairResourceStore.deleteById(kpr.getId()).getContent());

            accountStore.findAll(QuerySpec.none())
                    .forEach(sts -> accountStore.deleteById(sts.getId()).getContent());
        }

        @Test
        void getUserById(IdentityHub identityHub) {
            var apikey = authorizeUser(SUPER_USER, identityHub);

            var su = identityHub.getIdentityEndpoint().baseRequest()
                    .header(apikey)
                    .get("/v1/participants/" + SUPER_USER)
                    .then()
                    .statusCode(200)
                    .extract().body().as(IdentityHubParticipantContext.class);
            assertThat(su.getParticipantContextId()).isEqualTo(SUPER_USER);
        }

        @Test
        void getUserById_notOwner_expect403(IdentityHub identityHub) {
            var user1 = "user1";
            var user1Context = IdentityHubParticipantContext.Builder.newInstance()
                    .participantContextId(user1)
                    .did("did:web:" + user1)
                    .apiTokenAlias(user1 + "-alias")
                    .build();
            identityHub.storeParticipant(user1Context);
            var userAuth = authorizeUser(user1, identityHub);

            var user2 = "user2";
            var user2Context = IdentityHubParticipantContext.Builder.newInstance()
                    .participantContextId(user2)
                    .did("did:web:" + user2)
                    .apiTokenAlias(user2 + "-alias")
                    .build();
            identityHub.storeParticipant(user2Context);

            //user1 attempts to read user2 -> fail
            identityHub.getIdentityEndpoint().baseRequest()
                    .header(userAuth)
                    .contentType(ContentType.JSON)
                    .get("/v1/participants/" + user2)
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);
        }

        @Test
        void createNewUser_principalIsSuperuser(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(ParticipantContextCreated.class, subscriber);

            var manifest = createNewParticipant().build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifError()
                    .statusCode(anyOf(equalTo(200), equalTo(204)))
                    .body("clientId", notNullValue())
                    .body("apiKey", notNullValue())
                    .body("clientSecret", notNullValue());

            verify(subscriber).on(argThat(env -> ((ParticipantContextCreated) env.getPayload()).getParticipantContextId().equals(manifest.getParticipantContextId())));

            assertThat(identityHub.getKeyPairsForParticipant(manifest.getParticipantContextId())).hasSize(1);
            assertThat(identityHub.getDidForParticipant(manifest.getParticipantContextId())).hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).hasSize(1));
        }


        @ParameterizedTest(name = "key ID: {0}")
        @ValueSource(strings = {"key-1", "did:web:someone-else#key-1", "did:web:key-id-check", "did:web:key-id-check#", "did:web:key-id-check#key 1"})
        void createNewUser_whenKeyIdNotDidUrlOfParticipant_expect400(String keyId, IdentityHub identityHub) {
            var did = "did:web:key-id-check";
            var manifest = createNewParticipant(did)
                    .keys(Set.of(createKeyDescriptor(did).keyId(keyId).build()))
                    .build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(containsString("must be a DID URL of the participant's DID"));
        }

        @Test
        void createNewUser_whenServiceEndpointIdNotUri_expect400(IdentityHub identityHub) {
            var manifest = createNewParticipant()
                    .serviceEndpoints(Set.of(new Service("credential-service", "CredentialService", "https://test.com/credentials")))
                    .build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(containsString("must be a URI"));
        }

        @Test
        void createNewUser_whenServiceEndpointIdsNotUnique_expect400(IdentityHub identityHub) {
            var did = "did:web:duplicate-services";
            var manifest = createNewParticipant(did)
                    .serviceEndpoints(Set.of(
                            new Service(did + "#service", "CredentialService", "https://test.com/credentials"),
                            new Service(did + "#service", "IssuerService", "https://test.com/issuance")))
                    .build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(containsString("is used by more than one service endpoint"));
        }

        @Test
        void createNewUser_skipStsClientProvisioning(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(ParticipantContextCreated.class, subscriber);

            var manifest = createNewParticipant().provisionStsAccount(false).build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifError()
                    .statusCode(anyOf(equalTo(200), equalTo(204)))
                    .body("clientId", nullValue())
                    .body("apiKey", notNullValue())
                    .body("clientSecret", nullValue());

            verify(subscriber).on(argThat(env -> ((ParticipantContextCreated) env.getPayload()).getParticipantContextId().equals(manifest.getParticipantContextId())));

            assertThat(identityHub.getKeyPairsForParticipant(manifest.getParticipantContextId())).hasSize(1);
            assertThat(identityHub.getDidForParticipant(manifest.getParticipantContextId())).hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).hasSize(1));
        }


        @Test
        void createNewUser_skipApiKeyProvisioning(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(ParticipantContextCreated.class, subscriber);

            var manifest = createNewParticipant().provisionApiKey(false).build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifError()
                    .statusCode(anyOf(equalTo(200), equalTo(204)))
                    .body("apiKey", nullValue());

            verify(subscriber).on(argThat(env -> ((ParticipantContextCreated) env.getPayload()).getParticipantContextId().equals(manifest.getParticipantContextId())));

            assertThat(identityHub.getKeyPairsForParticipant(manifest.getParticipantContextId())).hasSize(1);
            assertThat(identityHub.getDidForParticipant(manifest.getParticipantContextId())).hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).hasSize(1));
        }


        @Test
        void createNewUser_whenKeyPairActive(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(ParticipantContextCreated.class, subscriber);

            var participantId = UUID.randomUUID().toString();
            var manifest = createNewParticipant("did:web:" + participantId)
                    .participantContextId(participantId)
                    .active(true)
                    .keys(Set.of(createKeyDescriptor("did:web:" + participantId).active(true).build()))
                    .build();

            router.registerSync(DidDocumentPublished.class, subscriber);

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifError()
                    .statusCode(anyOf(equalTo(200), equalTo(204)))
                    .body(notNullValue());

            verify(subscriber)
                    .on(argThat(env -> env.getPayload() instanceof ParticipantContextCreated created && created.getParticipantContextId().equals(manifest.getParticipantContextId())));
            verify(subscriber)
                    .on(argThat(evt -> evt.getPayload() instanceof DidDocumentPublished dpe && dpe.getDid().equals(manifest.getDid())));

            assertThat(identityHub.getKeyPairsForParticipant(manifest.getParticipantContextId()))
                    .hasSize(1)
                    .allSatisfy(kpr -> assertThat(kpr.getState()).isEqualTo(KeyPairState.ACTIVATED.code()));
            assertThat(identityHub.getDidForParticipant(manifest.getParticipantContextId()))
                    .hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).hasSize(1));

        }

        @Test
        void createNewUser_withCustomSecretAlias(IdentityHub identityHub, Vault vault) {

            var participantId = UUID.randomUUID().toString();
            var manifest = createNewParticipant("did:web:" + participantId)
                    .participantContextId(participantId)
                    .active(true)
                    .apiKeyAlias("test-apikey-alias")
                    .keys(Set.of(createKeyDescriptor("did:web:" + participantId).privateKeyAlias("test-privatekey-alias").active(true).build()))
                    .property(CLIENT_SECRET_PROPERTY, "test-clientsecret-alias")
                    .build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifError()
                    .statusCode(anyOf(equalTo(200), equalTo(204)))
                    .body(notNullValue());

            assertThat(vault.resolveSecret(participantId, "test-clientsecret-alias")).isNotNull();
            assertThat(vault.resolveSecret(participantId, "test-apikey-alias")).isNotNull();
            assertThat(vault.resolveSecret(participantId, "test-privatekey-alias")).isNotNull();
        }

        @Test
        void createNewUser_whenNoKeyPairActive_expect400(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(ParticipantContextCreated.class, subscriber);

            var participantId = UUID.randomUUID().toString();
            var manifest = createNewParticipant("did:web:" + participantId)
                    .active(true)
                    .participantContextId(participantId)
                    .keys(Set.of(createKeyDescriptor("did:web:" + participantId).active(false).build()))
                    .build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400)
                    .body(containsString("sign_presentation"));

            verify(subscriber, never()).on(argThat(env -> ((ParticipantContextCreated) env.getPayload()).getParticipantContextId().equals(participantId)));
            assertThat(identityHub.getKeyPairsForParticipant(participantId)).isEmpty();
            assertThat(identityHub.getDidForParticipant(participantId)).isEmpty();
        }

        @Test
        void createNewUser_withInactiveKeyPair_shouldOnlyMakeActiveOneDefault(IdentityHub identityHub) {
            var participantId = UUID.randomUUID().toString();
            var did = "did:web:" + participantId;
            var manifest = createNewParticipant(did)
                    .active(true)
                    .participantContextId(participantId)
                    .keys(Set.of(
                            createKeyDescriptor(did).keyId(did + "#inactive").privateKeyAlias("alias1").active(false).build(),
                            createKeyDescriptor(did).keyId(did + "#active").privateKeyAlias("alias2").active(true).build()))
                    .build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifError()
                    .statusCode(anyOf(equalTo(200), equalTo(204)));

            assertThat(identityHub.getKeyPairsForParticipant(participantId)).hasSize(2)
                    .allSatisfy(kpr -> assertThat(kpr.isDefaultPair()).isEqualTo(kpr.getKeyId().equals(did + "#active")));
            // inactive key pairs are not added to the DID document
            assertThat(identityHub.getDidForParticipant(participantId)).hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).extracting(VerificationMethod::getId).containsExactly(did + "#active"));
        }

        @Test
        void createNewUser_withoutKeys_shouldAcceptFirstKeyLater(IdentityHub identityHub, DidResourceStore didResourceStore) {
            var participantId = UUID.randomUUID().toString();
            var manifest = createNewParticipant("did:web:" + participantId)
                    .participantContextId(participantId)
                    .active(true)
                    .keys(null)
                    .build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifError()
                    .statusCode(anyOf(equalTo(200), equalTo(204)));

            assertThat(identityHub.getKeyPairsForParticipant(participantId)).isEmpty();
            assertThat(identityHub.getDidForParticipant(participantId)).hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).isEmpty());

            // the first key pair must be active
            var inactiveKey = identityHub.createKeyDescriptor(participantId).active(false).build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(inactiveKey)
                    .put("/v1/participants/%s/keypairs".formatted(participantId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400);

            var activeKey = identityHub.createKeyDescriptor(participantId).active(true).build();
            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(activeKey)
                    .put("/v1/participants/%s/keypairs?makeDefault=true".formatted(participantId))
                    .then()
                    .log().ifError()
                    .statusCode(204);

            assertThat(identityHub.getKeyPairsForParticipant(participantId)).hasSize(1)
                    .allMatch(kpr -> kpr.getState() == KeyPairState.ACTIVATED.code() && kpr.isDefaultPair());
            assertThat(identityHub.getDidForParticipant(participantId)).hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).extracting(VerificationMethod::getId).containsExactly(activeKey.getKeyId()));
            assertThat(didResourceStore.findById(manifest.getDid()).getState()).isEqualTo(DidState.PUBLISHED.code());
        }

        @Test
        void createNewUser_principalIsNotSuperuser_expect403(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(ParticipantContextCreated.class, subscriber);

            var principal = "another-user";
            var anotherUser = IdentityHubParticipantContext.Builder.newInstance()
                    .participantContextId(principal)
                    .did("did:web:" + principal)
                    .apiTokenAlias(principal + "-alias")
                    .build();
            identityHub.storeParticipant(anotherUser);
            var auth = authorizeUser(principal, identityHub);
            var manifest = createNewParticipant().build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(auth)
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifError()
                    .statusCode(403)
                    .body(notNullValue());
            verifyNoInteractions(subscriber);

            assertThat(identityHub.getKeyPairsForParticipant(manifest.getParticipantContextId())).isEmpty();
        }

        @Test
        void createNewUser_principalIsNotAllowed(IdentityHub identityHub, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(ParticipantContextCreated.class, subscriber);
            var principal = "another-user";

            var manifest = createNewParticipant().build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(principal, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403)
                    .body(notNullValue());
            verify(subscriber).on(argThat(env -> env.getPayload() instanceof ParticipantContextCreated created && created.getParticipantContextId().equals(principal)));
            verifyNoMoreInteractions(subscriber);
            assertThat(identityHub.getKeyPairsForParticipant(manifest.getParticipantContextId())).isEmpty();
        }

        @Test
        void createNewUser_whenDidAlreadyExists_expect409(IdentityHub identityHub, DidResourceStore didResourceStore, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(ParticipantContextCreated.class, subscriber);

            var manifest = createNewParticipant().build();

            didResourceStore.save(DidResource.Builder.newInstance().did(manifest.getDid()).document(DidDocument.Builder.newInstance().build()).build());

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(409);

            verify(subscriber, never()).on(argThat(env -> ((ParticipantContextCreated) env.getPayload()).getParticipantContextId().equals(manifest.getParticipantContextId())));
        }

        @Test
        void createNewUser_andNotActive_shouldNotPublishDid(IdentityHub identityHub, DidResourceStore didResourceStore, DidDocumentPublisherRegistry publisherRegistry) {

            var mockedPublisher = mock(DidDocumentPublisher.class);
            when(mockedPublisher.publish(anyString())).thenReturn(Result.success());
            when(mockedPublisher.unpublish(anyString())).thenReturn(Result.success());
            // the runtime is shared with the other tests, so the original publisher must be restored
            var originalPublisher = publisherRegistry.getPublisher(DidConstants.DID_WEB_METHOD);
            publisherRegistry.addPublisher(DidConstants.DID_WEB_METHOD, mockedPublisher);
            try {
                var manifest = createNewParticipant()
                        .active(false)
                        .build();

                identityHub.getIdentityEndpoint().baseRequest()
                        .header(authorizeUser(SUPER_USER, identityHub))
                        .contentType(ContentType.JSON)
                        .body(manifest)
                        .post("/v1/participants/")
                        .then()
                        .log().ifError()
                        .statusCode(anyOf(equalTo(200), equalTo(204)))
                        .body(notNullValue());

                assertThat(identityHub.getKeyPairsForParticipant(manifest.getParticipantContextId())).hasSize(1).allMatch(KeyPairResource::isDefaultPair);
                assertThat(identityHub.getDidForParticipant(manifest.getParticipantContextId())).hasSize(1)
                        .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).hasSize(1));
                var storedDidResource = didResourceStore.findById(manifest.getDid());
                assertThat(storedDidResource.getState()).withFailMessage("Expected DID resource state %s, got %s", DidState.GENERATED, storedDidResource.getStateAsEnum()).isEqualTo(DidState.GENERATED.code());
                verify(mockedPublisher, never()).publish(manifest.getDid());
            } finally {
                publisherRegistry.addPublisher(DidConstants.DID_WEB_METHOD, originalPublisher);
            }
        }

        @Test
        void createNewUser_andActive_shouldAutoPublish(IdentityHub identityHub, DidResourceStore didResourceStore) {

            var manifest = createNewParticipant()
                    .active(true)
                    .build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifError()
                    .statusCode(anyOf(equalTo(200), equalTo(204)))
                    .body(notNullValue());

            assertThat(identityHub.getKeyPairsForParticipant(manifest.getParticipantContextId())).hasSize(1).allMatch(KeyPairResource::isDefaultPair);
            assertThat(identityHub.getDidForParticipant(manifest.getParticipantContextId())).hasSize(1)
                    .allSatisfy(dd -> assertThat(dd.getVerificationMethod()).hasSize(1));
            var storedDidResource = didResourceStore.findById(manifest.getDid());
            assertThat(storedDidResource.getState()).withFailMessage("Expected DID resource state %s, got %s", DidState.PUBLISHED, storedDidResource.getStateAsEnum()).isEqualTo(DidState.PUBLISHED.code());
        }

        @Test
        void activateParticipant_principalIsSuperUser(IdentityHub identityHub, IdentityHubParticipantContextService participantContextService, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(ParticipantContextUpdated.class, subscriber);

            var participantId = "another-user";
            var did = "did:web:" + participantId;

            identityHub.createParticipant(participantId, List.of(), false);
            assertThat(identityHub.getDidResourceForParticipant(did).getState()).isEqualTo(DidState.GENERATED.code());

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub)).contentType(ContentType.JSON)
                    .post("/v1/participants/%s/state?isActive=true".formatted(participantId))
                    .then()
                    .log().ifError()
                    .statusCode(204);

            var updatedParticipant = participantContextService.getParticipantContext(participantId).orElseThrow(f -> new EdcException(f.getFailureDetail()));
            assertThat(updatedParticipant.getState()).isEqualTo(ParticipantContextState.ACTIVATED.code());
            assertThat(identityHub.getDidResourceForParticipant(did).getState()).isEqualTo(DidState.PUBLISHED.code());

            // verify the correct event was emitted
            verify(subscriber).on(argThat(env -> {
                var evt = (ParticipantContextUpdated) env.getPayload();
                return evt.getParticipantContextId().equals(participantId) && evt.getNewState() == ParticipantContextState.ACTIVATED;
            }));
        }

        @Test
        void deactivateParticipant_shouldUnpublishDid(IdentityHub identityHub, IdentityHubParticipantContextService participantContextService, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(ParticipantContextUpdated.class, subscriber);

            var participantContextId = "test-user";
            var did = "did:web:" + participantContextId;

            identityHub.createParticipant(participantContextId);
            assertThat(identityHub.getDidResourceForParticipant(did).getState()).isEqualTo(DidState.PUBLISHED.code());

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .post("/v1/participants/%s/state?isActive=false".formatted(participantContextId))
                    .then()
                    .log().ifError()
                    .statusCode(204);

            var updatedParticipant = participantContextService.getParticipantContext(participantContextId).orElseThrow(f -> new EdcException(f.getFailureDetail()));
            assertThat(updatedParticipant.getState()).isEqualTo(ParticipantContextState.DEACTIVATED.code());
            assertThat(identityHub.getDidResourceForParticipant(did).getState()).isEqualTo(DidState.UNPUBLISHED.code());

            // verify the correct event was emitted
            verify(subscriber).on(argThat(env -> {
                var evt = (ParticipantContextUpdated) env.getPayload();
                return evt.getParticipantContextId().equals(participantContextId) && evt.getNewState() == ParticipantContextState.DEACTIVATED;
            }));
        }

        @Test
        void deleteParticipant(IdentityHub identityHub, Vault vault) {
            var participantContextId = "another-user";
            identityHub.createParticipant(participantContextId);
            assertThat(identityHub.getDidForParticipant(participantContextId)).hasSize(1);

            var pc = identityHub.getParticipant(participantContextId);
            var alias = identityHub.getKeyPairsForParticipant(participantContextId).stream().findFirst().map(KeyPairResource::getPrivateKeyAlias).orElseThrow();
            var apiTokenAlias = pc.getApiTokenAlias();


            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .delete("/v1/participants/%s".formatted(participantContextId))
                    .then()
                    .log().ifError()
                    .statusCode(204);

            assertThat(identityHub.getDidForParticipant(participantContextId)).isEmpty();
            assertThat(identityHub.getKeyPairsForParticipant(participantContextId)).isEmpty();
            assertThat(vault.resolveSecret(alias)).isNull();
            assertThat(vault.resolveSecret(apiTokenAlias)).isNull();
        }

        @Test
        void deleteParticipant_shouldDeleteHolderData(IdentityHub identityHub, HolderCredentialRequestStore requestStore, CredentialOfferStore offerStore) {
            var participantContextId = "another-user";
            identityHub.createParticipant(participantContextId);
            identityHub.storeCredential(createCredential(), participantContextId);
            // terminal states, so that the request and the offer are not leased by their state machines while they are deleted
            requestStore.save(HolderCredentialRequest.Builder.newInstance()
                    .id(UUID.randomUUID().toString())
                    .participantContextId(participantContextId)
                    .issuerDid("did:web:issuer")
                    .requestedCredential("credential-object-id", "TestCredential", "VC1_0_JWT")
                    .state(HolderRequestState.ISSUED.code())
                    .build());
            offerStore.save(CredentialOffer.Builder.newInstance()
                    .id(UUID.randomUUID().toString())
                    .participantContextId(participantContextId)
                    .issuer("did:web:issuer")
                    .state(CredentialOfferStatus.PROCESSED.code())
                    .build());

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .delete("/v1/participants/%s".formatted(participantContextId))
                    .then()
                    .log().ifError()
                    .statusCode(204);

            // a participant context that is created with the same ID does not inherit the data of the deleted one
            identityHub.createParticipant(participantContextId);
            var query = queryByParticipantContextId(participantContextId).build();
            assertThat(identityHub.getCredentialsForParticipant(participantContextId)).isEmpty();
            assertThat(requestStore.query(query)).isEmpty();
            assertThat(offerStore.query(query)).isEmpty();
        }

        @Test
        void deleteParticipant_shouldDeleteAllHolderData_whenMoreThanDefaultLimit(IdentityHub identityHub, HolderCredentialRequestStore requestStore,
                                                                                  CredentialOfferStore offerStore) {
            var participantContextId = "another-user";
            identityHub.createParticipant(participantContextId);
            // more records than the default QuerySpec limit and the batch size of the cleanup
            range(0, 150).forEach(i -> {
                requestStore.save(HolderCredentialRequest.Builder.newInstance()
                        .id(UUID.randomUUID().toString())
                        .participantContextId(participantContextId)
                        .issuerDid("did:web:issuer")
                        .requestedCredential("credential-object-id-" + i, "TestCredential", "VC1_0_JWT")
                        .state(HolderRequestState.ISSUED.code())
                        .build());
                offerStore.save(CredentialOffer.Builder.newInstance()
                        .id(UUID.randomUUID().toString())
                        .participantContextId(participantContextId)
                        .issuer("did:web:issuer")
                        .state(CredentialOfferStatus.PROCESSED.code())
                        .build());
            });

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .delete("/v1/participants/%s".formatted(participantContextId))
                    .then()
                    .log().ifError()
                    .statusCode(204);

            var query = queryByParticipantContextId(participantContextId).unlimited().build();
            assertThat(requestStore.query(query)).isEmpty();
            assertThat(offerStore.query(query)).isEmpty();
        }

        @Test
        void deactivateParticipant_shouldRejectItsRequests(IdentityHub identityHub) {
            var participantContextId = "test-user";
            var userAuth = authorizeUser(participantContextId, identityHub);
            var adminAuth = authorizeUser(SUPER_USER, identityHub);

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(userAuth)
                    .accept(ContentType.JSON)
                    .get("/v1/participants/" + participantContextId)
                    .then()
                    .statusCode(200);

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(adminAuth)
                    .contentType(ContentType.JSON)
                    .post("/v1/participants/%s/state?isActive=false".formatted(participantContextId))
                    .then()
                    .log().ifError()
                    .statusCode(204);

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(userAuth)
                    .accept(ContentType.JSON)
                    .get("/v1/participants/" + participantContextId)
                    .then()
                    .log().ifValidationFails()
                    .statusCode(401);

            // an admin still manages the deactivated participant context
            identityHub.getIdentityEndpoint().baseRequest()
                    .header(adminAuth)
                    .accept(ContentType.JSON)
                    .get("/v1/participants/" + participantContextId)
                    .then()
                    .statusCode(200);
        }

        @ParameterizedTest(name = "Expect 403, target = {0}, isActive = {1}")
        @CsvSource({"victim,false", "victim,true", SUPER_USER + ",false", "attacker,false", "attacker,true"})
        void updateParticipantState_whenNotSuperuser_expect403(String target, boolean isActive, IdentityHub identityHub) {
            var attackerAuth = authorizeUser("attacker", identityHub);
            identityHub.createParticipant("victim");
            identityHub.createSuperUser();
            var stateBefore = identityHub.getParticipant(target).getState();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(attackerAuth)
                    .contentType(ContentType.JSON)
                    .post("/v1/participants/%s/state?isActive=%s".formatted(target, isActive))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);

            assertThat(identityHub.getParticipant(target).getState()).isEqualTo(stateBefore);
        }

        @ParameterizedTest(name = "Expect 403, target = {0}")
        @ValueSource(strings = {"victim", SUPER_USER})
        void deleteParticipant_whenNotOwner_expect403(String target, IdentityHub identityHub) {
            var attackerAuth = authorizeUser("attacker", identityHub);
            identityHub.createParticipant("victim");
            identityHub.createSuperUser();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(attackerAuth)
                    .contentType(ContentType.JSON)
                    .delete("/v1/participants/%s".formatted(target))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);

            assertThat(identityHub.getParticipant(target)).isNotNull();
            assertThat(identityHub.getDidForParticipant(target)).hasSize(1);
        }

        @Test
        void deleteParticipant_whenOwner(IdentityHub identityHub, IdentityHubParticipantContextService participantContextService) {
            var participantContextId = "some-user";
            var userAuth = authorizeUser(participantContextId, identityHub);

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(userAuth)
                    .contentType(ContentType.JSON)
                    .delete("/v1/participants/%s".formatted(participantContextId))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(204);

            assertThat(participantContextService.getParticipantContext(participantContextId).succeeded()).isFalse();
            assertThat(identityHub.getDidForParticipant(participantContextId)).isEmpty();
            assertThat(identityHub.getKeyPairsForParticipant(participantContextId)).isEmpty();
        }

        @Test
        void regenerateToken(IdentityHub identityHub) {
            var adminAuth = authorizeUser(SUPER_USER, identityHub);
            var participantContextId = "another-user";
            var userAuth = authorizeUser(participantContextId, identityHub);

            assertThat(Arrays.asList(userAuth, adminAuth))
                    .allSatisfy(t -> identityHub.getIdentityEndpoint().baseRequest()
                            .header(t)
                            .contentType(ContentType.JSON)
                            .post("/v1/participants/%s/token".formatted(participantContextId))
                            .then()
                            .log().ifError()
                            .statusCode(200)
                            .body(notNullValue()));
        }

        @Test
        void regenerateStsClientSecret(IdentityHub identityHub, StsAccountStore accountStore, Vault vault) {
            var participantContextId = "another-user";
            var userAuth = authorizeUser(participantContextId, identityHub);
            var account = accountStore.findById(participantContextId).getContent();
            var oldSecret = vault.resolveSecret(participantContextId, account.getSecretAlias());

            var newSecret = identityHub.getIdentityEndpoint().baseRequest()
                    .header(userAuth)
                    .contentType(ContentType.JSON)
                    .post("/v1/participants/%s/sts/secret".formatted(participantContextId))
                    .then()
                    .log().ifError()
                    .statusCode(200)
                    .extract().body().asString();

            assertThat(newSecret).isNotEqualTo(oldSecret)
                    .isEqualTo(vault.resolveSecret(participantContextId, account.getSecretAlias()));
            stsTokenRequest(identityHub, account.getClientId(), oldSecret).statusCode(401);
            stsTokenRequest(identityHub, account.getClientId(), newSecret).statusCode(200);
        }

        @Test
        void regenerateStsClientSecret_whenNoStsAccount_shouldReturn404(IdentityHub identityHub, IdentityHubParticipantContextService participantContextService) {
            var manifest = createNewParticipant().provisionStsAccount(false).build();
            participantContextService.createParticipantContext(manifest).orElseThrow(f -> new AssertionError(f.getFailureDetail()));

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .post("/v1/participants/%s/sts/secret".formatted(manifest.getParticipantContextId()))
                    .then()
                    .log().ifValidationFails()
                    .statusCode(404);
        }

        @Test
        void updateScopes(IdentityHub identityHub) {
            var participantContextId = "some-user";
            identityHub.createParticipant(participantContextId);

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(List.of("role1", "role2", "admin"))
                    .put("/v1/participants/%s/scopes".formatted(participantContextId))
                    .then()
                    .log().ifError()
                    .statusCode(204);

            assertThat(identityHub.getParticipant(participantContextId).getScopes()).containsExactlyInAnyOrder("role1", "role2", "admin");
        }

        @ParameterizedTest(name = "Expect 403, role = {0}")
        @ValueSource(strings = {"some-role", "admin"})
        void updateScopes_whenNotSuperuser(String role, IdentityHub identityHub) {
            var participantContextId = "some-user";
            var userAuth = authorizeUser(participantContextId, identityHub);

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(userAuth)
                    .contentType(ContentType.JSON)
                    .body(List.of(role))
                    .put("/v1/participants/%s/scopes".formatted(participantContextId))
                    .then()
                    .log().ifError()
                    .statusCode(403);
        }

        @Test
        void getAll(IdentityHub identityHub) {
            range(0, 10)
                    .forEach(i -> {
                        var participantContextId = "user" + i;
                        identityHub.createParticipant(participantContextId);
                    });
            var found = identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .get("/v1/participants")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .extract().body().as(IdentityHubParticipantContext[].class);
            assertThat(found).hasSize(11); //10 + 1 for the super user
        }

        @Test
        void getAll_withPaging(IdentityHub identityHub) {
            range(0, 10)
                    .forEach(i -> {
                        var participantContextId = "user" + i;
                        identityHub.createParticipant(participantContextId); // implicitly creates a keypair
                    });
            var found = identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .get("/v1/participants?offset=2&limit=4")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .extract().body().as(IdentityHubParticipantContext[].class);
            assertThat(found).hasSize(4);
        }

        @Test
        void getAll_withDefaultPaging(IdentityHub identityHub) {
            IntStream.range(0, 70)
                    .forEach(i -> {
                        var participantContextId = "user" + i;
                        identityHub.createParticipant(participantContextId); // implicitly creates a keypair
                    });
            var found = identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .get("/v1/participants")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(200)
                    .extract().body().as(IdentityHubParticipantContext[].class);
            assertThat(found).hasSize(50);
        }

        @Test
        void getAll_notAuthorized(IdentityHub identityHub) {
            var attackerAuth = authorizeUser("attacker", identityHub);

            range(0, 10)
                    .forEach(i -> {
                        var participantContextId = "user" + i;
                        identityHub.createParticipant(participantContextId); // implicitly creates a keypair
                    });
            identityHub.getIdentityEndpoint().baseRequest()
                    .contentType(JSON)
                    .header(attackerAuth)
                    .get("/v1/participants")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(403);
        }

        protected abstract Header authorizeUser(String participantContextId, IdentityHub identityHub);

        private ValidatableResponse stsTokenRequest(IdentityHub identityHub, String clientId, String clientSecret) {
            return identityHub.getStsEndpoint().baseRequest()
                    .contentType("application/x-www-form-urlencoded")
                    .formParam("grant_type", "client_credentials")
                    .formParam("client_id", clientId)
                    .formParam("client_secret", clientSecret)
                    .formParam("audience", "audience")
                    .post("/token")
                    .then()
                    .log().ifValidationFails();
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

        /**
         * Only runs against a transactional store, since the in-memory stores cannot roll back.
         */
        @ParameterizedTest(name = "key ID: {0}, service ID: {1}")
        @CsvSource({"key-1, did:web:invalid-ids#service", "did:web:invalid-ids#key-1, service"})
        void createNewUser_whenKeyIdOrServiceIdInvalid_shouldRollBack(String keyId, String serviceId, IdentityHub identityHub, Vault vault) {
            var did = "did:web:invalid-ids";
            var manifest = createNewParticipant(did)
                    .serviceEndpoints(Set.of(new Service(serviceId, "CredentialService", "https://test.com/credentials")))
                    .keys(Set.of(createKeyDescriptor(did).keyId(keyId).build()))
                    .build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(400);

            var participantContextId = manifest.getParticipantContextId();
            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .get("/v1/participants/" + participantContextId)
                    .then()
                    .statusCode(404);
            assertThat(identityHub.getKeyPairsForParticipant(participantContextId)).isEmpty();
            assertThat(identityHub.getDidForParticipant(participantContextId)).isEmpty();
            assertThat(vault.resolveSecret(participantContextId, "another-alias")).isNull();
            assertThat(vault.resolveSecret(participantContextId, participantContextId + "-apikey")).isNull();
            assertThat(vault.resolveSecret(participantContextId, manifest.clientSecretAlias())).isNull();
        }

        @Test
        void createNewUser_whenKeyPairFails_shouldRollBackAndAllowRetry(IdentityHub identityHub, Vault vault, EventRouter router) {
            var subscriber = mock(EventSubscriber.class);
            router.registerSync(DidDocumentPublished.class, subscriber);

            var participantId = UUID.randomUUID().toString();
            var did = "did:web:" + participantId;
            // both key pairs have the same key ID, so whichever is added second fails after the first was generated
            var manifest = createNewParticipant(did)
                    .participantContextId(participantId)
                    .active(true)
                    .keys(Set.of(
                            createKeyDescriptor(did).keyId(did + "#key1").privateKeyAlias("alias1").active(true).build(),
                            createKeyDescriptor(did).keyId(did + "#key1").privateKeyAlias("alias2").active(true).build()))
                    .build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(manifest)
                    .post("/v1/participants/")
                    .then()
                    .log().ifValidationFails()
                    .statusCode(409);

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .get("/v1/participants/" + participantId)
                    .then()
                    .statusCode(404);
            assertThat(identityHub.getKeyPairsForParticipant(participantId)).isEmpty();
            assertThat(identityHub.getDidForParticipant(participantId)).isEmpty();
            assertThat(vault.resolveSecret(participantId, "alias1")).isNull();
            assertThat(vault.resolveSecret(participantId, "alias2")).isNull();
            assertThat(vault.resolveSecret(participantId, participantId + "-apikey")).isNull();
            assertThat(vault.resolveSecret(participantId, manifest.clientSecretAlias())).isNull();
            // other DID documents, e.g. that of the super user, may have been published
            verify(subscriber, never()).on(argThat(env -> env.getPayload() instanceof DidDocumentPublished published && published.getDid().equals(did)));

            // a private key that remained in the vault would block adding a key pair with its alias again
            var retry = createNewParticipant(did)
                    .participantContextId(participantId)
                    .active(true)
                    .keys(Set.of(
                            createKeyDescriptor(did).keyId(did + "#key1").privateKeyAlias("alias1").active(true).build(),
                            createKeyDescriptor(did).keyId(did + "#key2").privateKeyAlias("alias2").active(true).build()))
                    .build();

            identityHub.getIdentityEndpoint().baseRequest()
                    .header(authorizeUser(SUPER_USER, identityHub))
                    .contentType(ContentType.JSON)
                    .body(retry)
                    .post("/v1/participants/")
                    .then()
                    .log().ifError()
                    .statusCode(anyOf(equalTo(200), equalTo(204)));

            assertThat(identityHub.getKeyPairsForParticipant(participantId)).hasSize(2);
        }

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
