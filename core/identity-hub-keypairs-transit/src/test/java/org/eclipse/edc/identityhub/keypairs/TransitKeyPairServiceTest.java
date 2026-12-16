/*
 *  Copyright (c) 2026 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.keypairs;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.OctetKeyPairGenerator;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairAdded;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairEventListener;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairObservable;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState;
import org.eclipse.edc.identityhub.spi.keypair.store.KeyPairResourceStore;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextDeleted;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.transaction.TrackingTransactionContext;
import org.eclipse.edc.identityhub.transit.TransitEngine;
import org.eclipse.edc.identityhub.transit.TransitKeyDescriptor;
import org.eclipse.edc.participantcontext.spi.store.ParticipantContextStore;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContext;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContextState;
import org.eclipse.edc.query.CriterionOperatorRegistryImpl;
import org.eclipse.edc.spi.event.EventEnvelope;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceFailure;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.spi.security.Vault;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatcher;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext.API_TOKEN_ALIAS;
import static org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage.CREDENTIAL_SIGNING;
import static org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage.PRESENTATION_SIGNING;
import static org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage.TOKEN_SIGNING;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.eclipse.edc.spi.result.StoreResult.success;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class TransitKeyPairServiceTest {

    public static final String PARTICIPANT_ID = "test-participant";
    private static final String NEW_KEY_ID = "did:example:123#test-kid";
    private final KeyPairResourceStore keyPairResourceStore = mock(i -> StoreResult.success());
    private final Vault vault = mock();
    private final KeyPairObservable observableMock = mock();
    private final ParticipantContextStore participantContextServiceMock = mock();
    private final TransitEngine transitEngine = mock();
    private final Monitor monitor = mock();
    private final TrackingTransactionContext transactionContext = new TrackingTransactionContext();
    private final TransitKeyPairService keyPairService = new TransitKeyPairService(keyPairResourceStore, monitor, observableMock, transactionContext, participantContextServiceMock, transitEngine, Clock.systemUTC());


    @BeforeEach
    void setup() {
        when(keyPairResourceStore.query(any())).thenReturn(success(List.of()));
        // no key exists in Transit, unless a test says otherwise
        when(transitEngine.getKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.failure("not found"));
        when(transitEngine.deleteKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success());
        when(participantContextServiceMock.findById(anyString()))
                .thenReturn(StoreResult.success(ParticipantContext.Builder.newInstance()
                        .participantContextId(PARTICIPANT_ID)
                        .identity("did:example:123")
                        .property(API_TOKEN_ALIAS, "apitoken-alias").build()));
        when(participantContextServiceMock.findByIdForUpdate(anyString())).thenAnswer(i -> participantContextServiceMock.findById(i.getArgument(0)));
    }

    private TransitKeyDescriptor transitKeyDescriptor() {
        return transitKeyDescriptorWith("buwAsKUFAcRYbw5jXaR7Ay2NFidpJiTv3r9thttvgVc=");
    }

    private TransitKeyDescriptor transitKeyDescriptorWith(String publicKey) {
        try {
            return new ObjectMapper().readValue("""
                    {
                        "request_id": "test-request-id",
                        "mount_type": "transit",
                        "data": {
                            "name": "test-key",
                            "type": "ed25519",
                            "keys": {
                                "1": {
                                    "name": "ed25519",
                                    "public_key": "%s",
                                    "creation_time": "2026-05-18T10:00:00Z"
                                }
                            },
                            "latest_version": 1,
                            "min_available_version": 0,
                            "min_decryption_version": 1,
                            "min_encryption_version": 0,
                            "exportable": false,
                            "deletion_allowed": false,
                            "supports_signing": true,
                            "supports_encryption": false,
                            "supports_decryption": false,
                            "supports_derivation": true
                        }
                    }
                    """.formatted(publicKey), TransitKeyDescriptor.class);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private void transitRotates() {
        when(transitEngine.rotateKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success());
        when(transitEngine.getKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success(transitKeyDescriptor()));
        when(transitEngine.setMinAvailableVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.success());
        when(transitEngine.setMinEncryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.success());
        when(transitEngine.setMinDecryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.success());
    }

    /**
     * Lets the observable notify the given listener, so that a test can check which events are emitted, and in which order.
     */
    private void notifyListener(KeyPairEventListener listener) {
        doAnswer(i -> {
            i.<Consumer<KeyPairEventListener>>getArgument(0).accept(listener);
            return null;
        }).when(observableMock).invokeForEach(any());
    }

    /**
     * Lets the store evaluate the filters of a query on the given key pairs.
     */
    private void storeContains(KeyPairResource... keyPairs) {
        var operatorRegistry = CriterionOperatorRegistryImpl.ofDefaults();
        when(keyPairResourceStore.query(any())).thenAnswer(i -> success(Stream.of(keyPairs)
                .filter(keyPair -> i.<QuerySpec>getArgument(0).getFilterExpression().stream().allMatch(c -> operatorRegistry.toPredicate(c).test(keyPair)))
                .toList()));
    }

    private ArgumentMatcher<QuerySpec> isKeyIdQuery(String keyId) {
        return query -> query != null && query.getFilterExpression().contains(new Criterion("keyId", "=", keyId));
    }

    private KeyPairResource.Builder createKeyPairResource() {
        return KeyPairResource.Builder.newPresentationSigning()
                .id(UUID.randomUUID().toString())
                .keyId("did:example:123#test-key-1")
                .privateKeyAlias("private-key-alias")
                .participantContextId(PARTICIPANT_ID)
                .serializedPublicKey("this-is-a-pem-string")
                .useDuration(Duration.ofDays(6).toMillis());
    }

    @NotNull
    private KeyDescriptor.Builder createKey() {
        return KeyDescriptor.Builder.newInstance()
                .keyId(NEW_KEY_ID)
                .usage(Set.of(PRESENTATION_SIGNING))
                .privateKeyAlias("private-alias")
                .publicKeyJwk(null)
                .publicKeyPem(null);
    }

    private Map<String, Object> createJwk() {
        try {
            return new OctetKeyPairGenerator(Curve.Ed25519)
                    .generate()
                    .toJSONObject();
        } catch (JOSEException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void discardKeyMaterial_shouldDeleteTransitKey() {
        var key = createKey().keyGeneratorParams(Map.of("type", "ed25519")).build();

        keyPairService.discardKeyMaterial(PARTICIPANT_ID, key);

        verify(transitEngine).deleteKey(PARTICIPANT_ID, TransitEngine.keyName(PARTICIPANT_ID, key.getPrivateKeyAlias()));
        verifyNoMoreInteractions(transitEngine);
        verifyNoInteractions(keyPairResourceStore, observableMock);
    }

    @Test
    void discardKeyMaterial_whenDeletingFails_shouldWarn() {
        when(transitEngine.deleteKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.failure("vault down"));
        var key = createKey().build();

        keyPairService.discardKeyMaterial(PARTICIPANT_ID, key);

        verify(monitor).warning(contains(TransitEngine.keyName(PARTICIPANT_ID, key.getPrivateKeyAlias())));
    }

    @Nested
    class GetActiveKeyPair {
        @Test
        void getActiveKeyPairForUsage_singleKeyPair() {
            var keyPair = createKeyPairResource()
                    .usage(PRESENTATION_SIGNING)
                    .state(KeyPairState.ACTIVATED.code())
                    .build();

            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(keyPair)));

            var result = keyPairService.getActiveKeyPairForUsage(PARTICIPANT_ID, PRESENTATION_SIGNING);

            assertThat(result).isSucceeded()
                    .satisfies(kp -> assertThat(kp.getId()).isEqualTo(keyPair.getId()));
        }

        @Test
        void getActiveKeyPairForUsage_multipleKeyPairs_oneIsDefault() {
            var defaultKeyPair = createKeyPairResource()
                    .usage(CREDENTIAL_SIGNING)
                    .state(KeyPairState.ACTIVATED.code())
                    .isDefaultPair(true)
                    .build();

            var nonDefaultKeyPair = createKeyPairResource()
                    .usage(CREDENTIAL_SIGNING)
                    .state(KeyPairState.ACTIVATED.code())
                    .isDefaultPair(false)
                    .build();

            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(defaultKeyPair, nonDefaultKeyPair)));

            var result = keyPairService.getActiveKeyPairForUsage(PARTICIPANT_ID, CREDENTIAL_SIGNING);

            assertThat(result).isSucceeded()
                    .satisfies(kp -> assertThat(kp.getId()).isEqualTo(defaultKeyPair.getId()));
        }

        @Test
        void getActiveKeyPairForUsage_multipleKeyPairs_noneIsDefault_shouldReturnNewest() {
            var keyPair1 = createKeyPairResource()
                    .usage((TOKEN_SIGNING))
                    .state(KeyPairState.ACTIVATED.code())
                    .isDefaultPair(false)
                    .timestamp(2000)
                    .build();

            var keyPair2 = createKeyPairResource()
                    .usage((TOKEN_SIGNING))
                    .state(KeyPairState.ACTIVATED.code())
                    .isDefaultPair(false)
                    .timestamp(1000)
                    .build();

            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(keyPair1, keyPair2)));

            var result = keyPairService.getActiveKeyPairForUsage(PARTICIPANT_ID, TOKEN_SIGNING);

            assertThat(result).isSucceeded()
                    .satisfies(kp -> assertThat(kp.getId()).isEqualTo(keyPair1.getId()));
        }

        @Test
        void getActiveKeyPairForUsage_multipleKeyPairs_shouldPreferDefaultOverNewest() {
            var oldDefault = createKeyPairResource().state(KeyPairState.ACTIVATED).isDefaultPair(true).timestamp(1000).build();
            var newDefault = createKeyPairResource().state(KeyPairState.ACTIVATED).isDefaultPair(true).timestamp(2000).build();
            var newest = createKeyPairResource().state(KeyPairState.ACTIVATED).timestamp(3000).build();
            storeContains(newest, newDefault, oldDefault);

            assertThat(keyPairService.getActiveKeyPairForUsage(PARTICIPANT_ID, PRESENTATION_SIGNING)).isSucceeded()
                    .satisfies(kp -> assertThat(kp.getId()).isEqualTo(newDefault.getId()));
        }

        @Test
        void getActiveKeyPairForUsage_afterReactivatingDefault_shouldSucceed() {
            var keyPair = createKeyPairResource().state(KeyPairState.ACTIVATED).isDefaultPair(true).timestamp(1000).build();
            var otherKeyPair = createKeyPairResource().state(KeyPairState.ACTIVATED).timestamp(2000).build();
            storeContains(keyPair, otherKeyPair);

            // a key pair is no longer the default once it was deactivated
            assertThat(keyPairService.deactivate(keyPair.getId())).isSucceeded();
            assertThat(keyPairService.activate(keyPair.getId())).isSucceeded();

            assertThat(keyPairService.getActiveKeyPairForUsage(PARTICIPANT_ID, PRESENTATION_SIGNING)).isSucceeded()
                    .satisfies(kp -> assertThat(kp.getId()).isEqualTo(otherKeyPair.getId()));
        }

        @Test
        void getActiveKeyPairForUsage_noMatchingKeyPairs() {
            var keyPair = createKeyPairResource()
                    .usage(Set.of(PRESENTATION_SIGNING))
                    .state(KeyPairState.ACTIVATED.code())
                    .build();

            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(keyPair)));

            var result = keyPairService.getActiveKeyPairForUsage(PARTICIPANT_ID, CREDENTIAL_SIGNING);

            assertThat(result).isFailed()
                    .detail().isEqualTo("No active key pair found for participant '%s' with usage 'CREDENTIAL_SIGNING'".formatted(PARTICIPANT_ID));
        }

        @Test
        void getActiveKeyPairForUsage_storeQueryFails() {
            when(keyPairResourceStore.query(any())).thenReturn(StoreResult.notFound("Store error"));

            var result = keyPairService.getActiveKeyPairForUsage(PARTICIPANT_ID, TOKEN_SIGNING);

            assertThat(result).isFailed()
                    .detail().contains("Error obtaining private key for participant '%s'".formatted(PARTICIPANT_ID));
        }

        @Test
        void getActiveKeyPairForUsage_keyPairWithMultipleUsages() {
            var keyPair = createKeyPairResource()
                    .usage(Set.of(PRESENTATION_SIGNING, CREDENTIAL_SIGNING))
                    .state(KeyPairState.ACTIVATED.code())
                    .build();

            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(keyPair)));

            var result = keyPairService.getActiveKeyPairForUsage(PARTICIPANT_ID, CREDENTIAL_SIGNING);

            assertThat(result).isSucceeded()
                    .satisfies(kp -> assertThat(kp.getId()).isEqualTo(keyPair.getId()));
        }
    }

    @Nested
    class Activate {
        @ParameterizedTest(name = "Valid state = {0}")
        // cannot use enum literals and the .code() method -> needs to be compile constant
        @ValueSource(ints = { 100, 200 })
        void activate(int validState) {
            var oldId = "old-id";
            var oldKey = createKeyPairResource().id(oldId).state(validState).build();

            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(keyPairResourceStore.update(any())).thenReturn(success());

            assertThat(keyPairService.activate(oldId)).isSucceeded();
        }

        @ParameterizedTest(name = "Valid state = {0}")
        // cannot use enum literals and the .code() method -> needs to be compile constant
        @ValueSource(ints = { 0, 30, 400, -10 })
        void activate_invalidState(int validState) {
            var oldId = "old-id";
            var oldKey = createKeyPairResource().id(oldId).state(validState).build();

            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(keyPairResourceStore.update(any())).thenReturn(success());

            assertThat(keyPairService.activate(oldId))
                    .isFailed()
                    .detail()
                    .isEqualTo("The key pair resource is expected to be in [200, 100], but was %s".formatted(validState));
        }

        @Test
        void activate_whenAlreadyActive_shouldNotActivateAgain() {
            var keyPair = createKeyPairResource().state(KeyPairState.ACTIVATED).build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(keyPair)));

            // e.g. a client retrying the request: the key pair must not be added to the DID document a second time
            assertThat(keyPairService.activate(keyPair.getId())).isSucceeded();

            verify(keyPairResourceStore, never()).update(any());
            verifyNoInteractions(observableMock);
        }

        @Test
        void activate_notExists() {

            when(keyPairResourceStore.query(any())).thenReturn(success(List.of()));

            assertThat(keyPairService.activate("notexists"))
                    .isFailed()
                    .detail()
                    .isEqualTo("A KeyPairResource with ID 'notexists' does not exist.");
        }
    }

    @Nested
    class RevokeKey {

        @Test
        void revokeKey_notfound() {
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of()));

            var newKey = createKey().build();

            assertThat(keyPairService.revokeKey("not-exist", newKey)).isFailed()
                    .detail().isEqualTo("A KeyPairResource with ID 'not-exist' does not exist.");

            verify(keyPairResourceStore).query(any());
            verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
        }

        @Test
        void revokeKey() {
            var oldKey = createKeyPairResource().build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            transitRotates();
            var listener = mock(KeyPairEventListener.class);
            notifyListener(listener);

            assertThat(keyPairService.revokeKey(oldKey.getId(), null)).isSucceeded();

            verify(keyPairResourceStore).update(argThat(kpr -> kpr.getState() == KeyPairState.REVOKED.code()));
            verify(keyPairResourceStore).create(any());
            verify(transitEngine).rotateKey(eq(PARTICIPANT_ID), anyString());
            verify(transitEngine).getKey(eq(PARTICIPANT_ID), anyString());
            verify(transitEngine).setMinAvailableVersion(eq(PARTICIPANT_ID), anyString(), anyInt());
            verify(transitEngine).setMinEncryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt());
            verify(transitEngine).setMinDecryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt());
            verify(observableMock).invokeForEach(any());
            verifyNoMoreInteractions(observableMock, transitEngine);
            // Transit always creates a new version of the key, so there is a successor even if none is requested. It replaces
            // the revoked key in the DID document, so it must be announced as activated as well
            var inOrder = inOrder(listener);
            inOrder.verify(listener).revoked(eq(oldKey), argThat(d -> !d.getKeyId().equals(oldKey.getKeyId())));
            inOrder.verify(listener).added(argThat(kpr -> kpr.getKeyId().startsWith("did:example:123#") && !kpr.getKeyId().equals(oldKey.getKeyId()) && kpr.getState() == KeyPairState.ACTIVATED.code()), any());
            inOrder.verify(listener).activated(argThat(kpr -> !kpr.getKeyId().equals(oldKey.getKeyId())), any());
        }

        @Test
        void revokeKey_whenStoreUpdateFails_shouldFail() {
            var oldKey = createKeyPairResource().build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(keyPairResourceStore.update(any())).thenReturn(StoreResult.generalError("update failed"));
            transitRotates();

            assertThat(keyPairService.revokeKey(oldKey.getId(), null)).isFailed().detail().isEqualTo("update failed");

            // the successor was written already, and must not stay without the old key being revoked
            assertThat(transactionContext.isRolledBack(1)).isTrue();
            // Transit cannot undo the rotation, so the key pairs need to be reconciled manually
            verify(monitor).severe(contains("could not be updated"));
            verifyNoInteractions(observableMock);
        }

        @Test
        void revokeKey_whenRotateFails_shouldFail() {
            var oldKey = createKeyPairResource().build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(transitEngine.rotateKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.failure("rotate failed"));

            assertThat(keyPairService.revokeKey(oldKey.getId(), null)).isFailed();

            verify(transitEngine).rotateKey(eq(PARTICIPANT_ID), anyString());
            // nothing was changed, so the old key stays usable
            verify(keyPairResourceStore, never()).update(any());
            verify(keyPairResourceStore, never()).create(any());
            verify(monitor, never()).severe(anyString());
            verifyNoMoreInteractions(observableMock);
        }

        @Test
        void revokeKey_whenGetKeyFails_shouldFail() {
            var oldKey = createKeyPairResource().build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(transitEngine.rotateKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success());
            when(transitEngine.getKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.failure("getKey failed"));

            assertThat(keyPairService.revokeKey(oldKey.getId(), null)).isFailed();

            verify(transitEngine).rotateKey(eq(PARTICIPANT_ID), anyString());
            verify(transitEngine).getKey(eq(PARTICIPANT_ID), anyString());
            // the key was rotated in Transit already, but the key pairs are not written
            verify(keyPairResourceStore, never()).update(any());
            verify(keyPairResourceStore, never()).create(any());
            verify(monitor).severe(contains("could not be updated"));
            verifyNoMoreInteractions(observableMock);
        }

        @Test
        void revokeKey_whenSetMinAvailableVersionFails_shouldFail() {
            var oldKey = createKeyPairResource().build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(transitEngine.rotateKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success());
            when(transitEngine.getKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success(transitKeyDescriptor()));
            when(transitEngine.setMinEncryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.success());
            when(transitEngine.setMinDecryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.success());
            when(transitEngine.setMinAvailableVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.failure("setMinAvailable failed"));

            assertThat(keyPairService.revokeKey(oldKey.getId(), null)).isFailed();

            verify(transitEngine).setMinAvailableVersion(eq(PARTICIPANT_ID), anyString(), anyInt());
            // the key was rotated in Transit already, but the key pairs are not written
            verify(keyPairResourceStore, never()).update(any());
            verify(keyPairResourceStore, never()).create(any());
            verify(monitor).severe(contains("could not be updated"));
            verifyNoMoreInteractions(observableMock);
        }

        @Test
        void revokeKey_whenSetMinEncryptionVersionFails_shouldFail() {
            var oldKey = createKeyPairResource().build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(transitEngine.rotateKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success());
            when(transitEngine.getKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success(transitKeyDescriptor()));
            when(transitEngine.setMinAvailableVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.success());
            when(transitEngine.setMinEncryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.failure("setMinEncryption failed"));

            assertThat(keyPairService.revokeKey(oldKey.getId(), null)).isFailed();

            verify(transitEngine).setMinEncryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt());
            // the key was rotated in Transit already, but the key pairs are not written
            verify(keyPairResourceStore, never()).update(any());
            verify(keyPairResourceStore, never()).create(any());
            verify(monitor).severe(contains("could not be updated"));
            verifyNoMoreInteractions(observableMock);
        }

        @Test
        void revokeKey_whenSetMinDecryptionVersionFails_shouldFail() {
            var oldKey = createKeyPairResource().build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(transitEngine.rotateKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success());
            when(transitEngine.getKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success(transitKeyDescriptor()));
            when(transitEngine.setMinAvailableVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.success());
            when(transitEngine.setMinEncryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.success());
            when(transitEngine.setMinDecryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.failure("setMinDecryption failed"));

            assertThat(keyPairService.revokeKey(oldKey.getId(), null)).isFailed();

            verify(transitEngine).setMinDecryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt());
            // the key was rotated in Transit already, but the key pairs are not written
            verify(keyPairResourceStore, never()).update(any());
            verify(keyPairResourceStore, never()).create(any());
            verify(monitor).severe(contains("could not be updated"));
            verifyNoMoreInteractions(observableMock);
        }

        @Test
        void revokeKey_whenStoreCreateFails_shouldFail() {
            var oldKey = createKeyPairResource().build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(keyPairResourceStore.update(any())).thenReturn(StoreResult.success());
            when(keyPairResourceStore.create(any())).thenReturn(StoreResult.generalError("create failed"));
            transitRotates();

            assertThat(keyPairService.revokeKey(oldKey.getId(), null)).isFailed();

            // the old key pair is written first, because the successor keeps its key ID, and the write is rolled back
            var inOrder = inOrder(keyPairResourceStore);
            inOrder.verify(keyPairResourceStore).update(any());
            inOrder.verify(keyPairResourceStore).create(any());
            assertThat(transactionContext.isRolledBack(1)).isTrue();
            verify(monitor).severe(contains("could not be updated"));
            verifyNoMoreInteractions(observableMock);
        }
    }

    @Nested
    class RotateKeyPair {
        @Test
        void rotateKeyPair() {
            var oldId = "old-id";

            assertThat(Arrays.asList(createKey().keyGeneratorParams(null).build(),
                    createKey().publicKeyPem(null).publicKeyJwk(null).keyGeneratorParams(Map.of(
                            "algorithm", "EdDSA",
                            "curve", "Ed25519"
                    )).build(),
                    null))
                    .allSatisfy(kd -> {
                        var oldKey = createKeyPairResource().id(oldId).build();
                        when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
                        // no other key pair uses the key ID of the successor
                        when(keyPairResourceStore.query(argThat(isKeyIdQuery(NEW_KEY_ID)))).thenReturn(success(List.of()));
                        when(keyPairResourceStore.create(any())).thenReturn(success());
                        when(transitEngine.rotateKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success());
                        when(transitEngine.getKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success(transitKeyDescriptor()));
                        when(transitEngine.setMinEncryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.success());

                        assertThat(keyPairService.rotateKeyPair(oldId, kd, Duration.ofDays(100).toMillis())).isSucceeded();

                        // the old key is looked up, and read again once the lock is held, and the key ID of a successor
                        // described by the caller is checked
                        verify(keyPairResourceStore, times(kd == null ? 2 : 3)).query(any());
                        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldId)));
                        verify(keyPairResourceStore).create(any());
                        verify(transitEngine).rotateKey(eq(PARTICIPANT_ID), anyString());
                        verify(transitEngine).getKey(eq(PARTICIPANT_ID), anyString());
                        verify(transitEngine).setMinEncryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt());
                        verify(observableMock, times(1)).invokeForEach(any()); // 1 for rotate
                        verifyNoMoreInteractions(keyPairResourceStore, observableMock, transitEngine);
                        reset(keyPairResourceStore, observableMock, transitEngine);
                    });
        }

        @Test
        void rotateKeyPair_whenSuccessorReusesKeyId_shouldFailWithoutRotating() {
            var oldId = "old-id";
            var oldKey = createKeyPairResource().id(oldId).keyId(NEW_KEY_ID).state(KeyPairState.ACTIVATED).build();
            // the store finds the old key both by its ID and by its key ID
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));

            // a rotated key stays in the DID document, so its successor cannot use the same key ID
            assertThat(keyPairService.rotateKeyPair(oldId, createKey().build(), Duration.ofDays(100).toMillis())).isFailed()
                    .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.CONFLICT);
            verifyNoInteractions(transitEngine, observableMock);
            verify(keyPairResourceStore, never()).update(any());
        }

        @ParameterizedTest
        @ValueSource(strings = { "test-kid", "#test-kid", "did:example:other#test-kid" })
        void rotateKeyPair_whenSuccessorKeyIdIsNotDidUrlOfParticipant_shouldFailWithoutRotating(String keyId) {
            var oldId = "old-id";
            var oldKey = createKeyPairResource().id(oldId).state(KeyPairState.ACTIVATED).build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));

            assertThat(keyPairService.rotateKeyPair(oldId, createKey().keyId(keyId).build(), Duration.ofDays(100).toMillis())).isFailed()
                    .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
            verifyNoInteractions(transitEngine, observableMock);
            verify(keyPairResourceStore, never()).update(any());
        }

        @Test
        void rotateKeyPair_oldKeyNotFound() {
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of()));
            when(keyPairResourceStore.create(any())).thenReturn(success());

            var newKey = createKey().build();

            assertThat(keyPairService.rotateKeyPair("not-exist", newKey, Duration.ofDays(100).toMillis())).isFailed()
                    .detail().isEqualTo("A KeyPairResource with ID 'not-exist' does not exist.");

            verify(keyPairResourceStore).query(any());
            verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
        }

        @Test
        void rotateKeyPair_whenStoreUpdateFails_shouldFail() {
            var oldId = "old-id";
            var oldKey = createKeyPairResource().id(oldId).build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(keyPairResourceStore.update(any())).thenReturn(StoreResult.generalError("update failed"));
            transitRotates();

            assertThat(keyPairService.rotateKeyPair(oldId, null, Duration.ofDays(100).toMillis())).isFailed().detail().isEqualTo("update failed");

            // the successor was written already, and must not stay without the old key being rotated
            assertThat(transactionContext.isRolledBack(1)).isTrue();
            verify(monitor).severe(contains("could not be updated"));
            verifyNoInteractions(observableMock);
        }

        @Test
        void rotateKeyPair_whenRotateFails_shouldFail() {
            var oldId = "old-id";
            var oldKey = createKeyPairResource().id(oldId).build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(transitEngine.rotateKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.failure("rotate failed"));

            assertThat(keyPairService.rotateKeyPair(oldId, null, Duration.ofDays(100).toMillis())).isFailed();

            verify(transitEngine).rotateKey(eq(PARTICIPANT_ID), anyString());
            // nothing was changed, so the old key stays usable
            verify(keyPairResourceStore, never()).update(any());
            verify(keyPairResourceStore, never()).create(any());
            verify(monitor, never()).severe(anyString());
            verifyNoMoreInteractions(observableMock);
        }

        @Test
        void rotateKeyPair_whenGetKeyFails_shouldFail() {
            var oldId = "old-id";
            var oldKey = createKeyPairResource().id(oldId).build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(transitEngine.rotateKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success());
            when(transitEngine.getKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.failure("getKey failed"));

            assertThat(keyPairService.rotateKeyPair(oldId, null, Duration.ofDays(100).toMillis())).isFailed();

            verify(transitEngine).rotateKey(eq(PARTICIPANT_ID), anyString());
            verify(transitEngine).getKey(eq(PARTICIPANT_ID), anyString());
            // the key was rotated in Transit already, but the key pairs are not written
            verify(keyPairResourceStore, never()).update(any());
            verify(keyPairResourceStore, never()).create(any());
            verify(monitor).severe(contains("could not be updated"));
            verifyNoMoreInteractions(observableMock);
        }

        @Test
        void rotateKeyPair_whenSetMinEncryptionVersionFails_shouldFail() {
            var oldId = "old-id";
            var oldKey = createKeyPairResource().id(oldId).build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
            when(transitEngine.rotateKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success());
            when(transitEngine.getKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success(transitKeyDescriptor()));
            when(transitEngine.setMinEncryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt())).thenReturn(Result.failure("setMinEncryption failed"));

            assertThat(keyPairService.rotateKeyPair(oldId, null, Duration.ofDays(100).toMillis())).isFailed();

            verify(transitEngine).setMinEncryptionKeyVersion(eq(PARTICIPANT_ID), anyString(), anyInt());
            // the key was rotated in Transit already, but the key pairs are not written
            verify(keyPairResourceStore, never()).update(any());
            verify(keyPairResourceStore, never()).create(any());
            verify(monitor).severe(contains("could not be updated"));
            verifyNoMoreInteractions(observableMock);
        }
    }

    @Nested
    class AddKeyPair {
        // Transit does indeed support importing externally generated keys, but our implementation does not (yet?) support it
        @Test
        void addKeyPair_publicKeyGiven_expectFailure() {

            when(keyPairResourceStore.create(any())).thenReturn(success());
            var key = createKey().publicKeyJwk(createJwk()).publicKeyPem(null).keyGeneratorParams(null).build();

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed().detail()
                    .matches(".*Importing .* is not supported.");

            verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
        }

        @ParameterizedTest
        @ValueSource(strings = { "sign_1", "_", "key_" })
        void addKeyPair_whenAliasContainsSeparator_shouldFailWithoutGeneratingKey(String alias) {
            // the alias is the last segment of the Transit key name, so it must not contain the separator
            var key = createKey().publicKeyJwk(null).publicKeyPem(null).privateKeyAlias(alias).keyGeneratorParams(Map.of("type", "ed25519")).build();

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed()
                    .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);

            verifyNoInteractions(keyPairResourceStore, transitEngine, observableMock);
        }

        @ParameterizedTest
        @ValueSource(strings = { "ed25519", "ecdsa-p256", "rsa-4096" })
        void addKeyPair_shouldGenerate_storesInTransit(String keyType) {
            when(keyPairResourceStore.create(any())).thenReturn(success());
            when(transitEngine.generateKey(eq(PARTICIPANT_ID), any(), eq(keyType))).thenReturn(Result.success(transitKeyDescriptor()));

            var key = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                    "type", keyType
            )).build();

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isSucceeded();

            verify(keyPairResourceStore).create(argThat(kpr -> kpr.isDefaultPair() &&
                    kpr.getParticipantContextId().equals(PARTICIPANT_ID) &&
                    kpr.getState() == KeyPairState.ACTIVATED.code()));
            // the key ID of the new key is checked to not be in use already
            verify(keyPairResourceStore).query(argThat(isKeyIdQuery(key.getKeyId())));
            // a new default key pair replaces the existing ones
            verify(keyPairResourceStore, times(2)).query(any());
            // new key is set to active - expect an update in the DB
            verify(transitEngine).generateKey(eq(PARTICIPANT_ID), anyString(), eq(keyType));
            verify(observableMock, times(1)).invokeForEach(any());
            verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
        }

        @ParameterizedTest
        @ValueSource(strings = { "lR5RKw+t/Y9Cv8qa05LPzxfD+gOtQ++ztOGLF8QC220=", "buwAsKUFAcRYbw5jXaR7Ay2NFidpJiTv3r9thttvgVc=" })
        void addKeyPair_differentKeyLengths_shouldSucceed(String publicKey) {
            // "lR5RKw+..." decodes to 32 bytes whose first two bytes look like a valid ASN.1 tag+length,
            // causing SubjectPublicKeyInfo.getInstance() to throw an exception. We still need to handle this properly
            when(keyPairResourceStore.create(any())).thenReturn(success());
            when(transitEngine.generateKey(eq(PARTICIPANT_ID), any(), any())).thenReturn(Result.success(transitKeyDescriptorWith(publicKey)));

            var key = createKey().publicKeyJwk(null).publicKeyPem(null).build();

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isSucceeded();

            verify(keyPairResourceStore).create(argThat(kpr -> kpr.getSerializedPublicKey().contains("OKP")));
        }

        @Test
        void addKeyPair_whenKeyIdInUse_shouldFailWithoutGeneratingKey() {
            var key = createKey().publicKeyJwk(null).publicKeyPem(null).build();
            var existingKey = createKeyPairResource().keyId(key.getKeyId()).state(KeyPairState.ACTIVATED).build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(existingKey)));

            // the key ID identifies the verification method in the DID document, which must be unique
            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed()
                    .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.CONFLICT);
            verifyNoInteractions(transitEngine, observableMock);
            verify(keyPairResourceStore, never()).create(any());
        }

        // the key ID becomes the id of the verification method and the kid of signed tokens, which must be a DID URL of the participant
        @ParameterizedTest
        @ValueSource(strings = { "test-kid", "#test-kid", "did:example:123#", "did:example:other#test-kid" })
        void addKeyPair_whenKeyIdIsNotDidUrlOfParticipant_shouldFailWithoutGeneratingKey(String keyId) {
            var key = createKey().keyId(keyId).publicKeyJwk(null).publicKeyPem(null).build();

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed()
                    .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
            verifyNoInteractions(transitEngine, observableMock);
            verify(keyPairResourceStore, never()).create(any());
        }

        @Test
        void addKeyPair_whenTransitKeyExists_shouldFailWithoutTakingItOver() {
            // e.g. the key of another key pair, which would then share its key material
            when(transitEngine.getKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success(transitKeyDescriptor()));
            var key = createKey().publicKeyJwk(null).publicKeyPem(null).build();

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed()
                    .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.CONFLICT);
            verify(transitEngine, never()).generateKey(anyString(), anyString(), anyString());
            verify(keyPairResourceStore, never()).create(any());
            verifyNoInteractions(observableMock);
        }

        @Test
        void addKeyPair_whenCreateFails_shouldDeleteTransitKey() {
            when(transitEngine.generateKey(eq(PARTICIPANT_ID), anyString(), anyString())).thenReturn(Result.success(transitKeyDescriptor()));
            when(keyPairResourceStore.create(any())).thenReturn(StoreResult.alreadyExists("key pair exists"));
            var key = createKey().publicKeyJwk(null).publicKeyPem(null).build();

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed().detail().isEqualTo("key pair exists");

            var inOrder = inOrder(transitEngine, keyPairResourceStore);
            inOrder.verify(transitEngine).generateKey(eq(PARTICIPANT_ID), anyString(), anyString());
            inOrder.verify(keyPairResourceStore).create(any());
            inOrder.verify(transitEngine).deleteKey(PARTICIPANT_ID, TransitEngine.keyName(PARTICIPANT_ID, key.getPrivateKeyAlias()));
            verifyNoInteractions(observableMock);
        }

        @Test
        void addKeyPair_participantNotFound() {
            when(participantContextServiceMock.findById(anyString()))
                    .thenReturn(StoreResult.notFound("A ParticipantContext with ID '%s' does not exist.".formatted(PARTICIPANT_ID)));
            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, createKey().build(), false)).isFailed()
                    .detail().isEqualTo("A ParticipantContext with ID '%s' does not exist.".formatted(PARTICIPANT_ID));
        }

        @Test
        void addKeyPair_whenParticipantDeactivated_shouldFail() {
            var pc = ParticipantContext.Builder.newInstance()
                    .participantContextId(PARTICIPANT_ID)
                    .identity("did:example:123")
                    .property(API_TOKEN_ALIAS, "apitoken-alias")
                    .state(ParticipantContextState.DEACTIVATED)
                    .build();
            when(participantContextServiceMock.findById(anyString())).thenReturn(StoreResult.success(pc));

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, createKey().build(), false))
                    .isFailed()
                    .detail()
                    .isEqualTo("To add a key pair, the ParticipantContext with ID '%s' must be in state ACTIVATED or CREATED but was DEACTIVATED.".formatted(PARTICIPANT_ID));
        }
    }

    @Nested
    class Constraints {

        @Test
        void addKeyPair_shouldLockParticipantContextBeforeReadingKeyPairs() {
            when(transitEngine.generateKey(eq(PARTICIPANT_ID), anyString(), anyString())).thenReturn(Result.success(transitKeyDescriptor()));

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, createKey().build(), true)).isSucceeded();

            var inOrder = inOrder(participantContextServiceMock, keyPairResourceStore);
            inOrder.verify(participantContextServiceMock).findByIdForUpdate(PARTICIPANT_ID);
            inOrder.verify(keyPairResourceStore).query(any());
            inOrder.verify(keyPairResourceStore).create(any());
        }

        @Test
        void addKeyPair_inactive_whenUsageNotCovered_shouldFailWithoutGeneratingKey() {
            storeContains(createKeyPairResource().usage(TOKEN_SIGNING).state(KeyPairState.ACTIVATED).build());

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, createKey().active(false).build(), false)).isFailed().satisfies(f -> {
                assertThat(f.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
                assertThat(f.getFailureDetail()).contains("sign_presentation");
            });
            verifyNoInteractions(transitEngine, observableMock);
            verify(keyPairResourceStore, never()).create(any());
        }

        @Test
        void addKeyPair_inactive_whenUsageCovered_shouldSucceed() {
            storeContains(createKeyPairResource().usage(PRESENTATION_SIGNING).state(KeyPairState.ACTIVATED).build());
            when(transitEngine.generateKey(eq(PARTICIPANT_ID), anyString(), anyString())).thenReturn(Result.success(transitKeyDescriptor()));

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, createKey().active(false).build(), false)).isSucceeded();
            verify(keyPairResourceStore).create(argThat(kpr -> kpr.getState() == KeyPairState.CREATED.code()));
        }

        @Test
        void addKeyPair_inactiveDefault_shouldFail() {
            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, createKey().active(false).build(), true)).isFailed()
                    .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
            verifyNoInteractions(keyPairResourceStore, transitEngine, observableMock);
        }

        @Test
        void addKeyPair_default_shouldOnlyClearDefaultsWithSharedUsage() {
            var sharesUsage = createKeyPairResource().usage(PRESENTATION_SIGNING, TOKEN_SIGNING).isDefaultPair(true).state(KeyPairState.ACTIVATED).build();
            var otherUsage = createKeyPairResource().usage(CREDENTIAL_SIGNING).isDefaultPair(true).state(KeyPairState.ACTIVATED).build();
            storeContains(sharesUsage, otherUsage);
            when(transitEngine.generateKey(eq(PARTICIPANT_ID), anyString(), anyString())).thenReturn(Result.success(transitKeyDescriptor()));

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, createKey().build(), true)).isSucceeded();

            verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(sharesUsage.getId()) && !kpr.isDefaultPair()));
            verify(keyPairResourceStore, never()).update(argThat(kpr -> kpr.getId().equals(otherUsage.getId())));
        }

        @Test
        void addKeyPair_default_whenClearingDefaultFails_shouldRollBackAndDeleteTransitKey() {
            storeContains(createKeyPairResource().usage(PRESENTATION_SIGNING).isDefaultPair(true).state(KeyPairState.ACTIVATED).build());
            when(transitEngine.generateKey(eq(PARTICIPANT_ID), anyString(), anyString())).thenReturn(Result.success(transitKeyDescriptor()));
            when(keyPairResourceStore.update(any())).thenReturn(StoreResult.generalError("update failed"));
            var key = createKey().build();

            assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed().detail().isEqualTo("update failed");

            assertThat(transactionContext.isRolledBack(1)).isTrue();
            verify(transitEngine).deleteKey(PARTICIPANT_ID, TransitEngine.keyName(PARTICIPANT_ID, key.getPrivateKeyAlias()));
            verifyNoInteractions(observableMock);
        }

        @ParameterizedTest
        @ValueSource(booleans = { true, false })
        void rotateKeyPair_successorTakesOverDefaultFlag(boolean wasDefault) {
            var oldKey = createKeyPairResource().isDefaultPair(wasDefault).state(KeyPairState.ACTIVATED).build();
            storeContains(oldKey);
            transitRotates();

            assertThat(keyPairService.rotateKeyPair(oldKey.getId(), null, 0)).isSucceeded();
            verify(keyPairResourceStore).create(argThat(kpr -> kpr.isDefaultPair() == wasDefault && kpr.getState() == KeyPairState.ACTIVATED.code()));
        }

        @Test
        void replaceKeyPair_whenSuccessorHasOtherUsages_shouldFailWithoutTouchingTransitKey() {
            var oldKey = createKeyPairResource().usage(PRESENTATION_SIGNING, TOKEN_SIGNING).state(KeyPairState.ACTIVATED).build();
            storeContains(oldKey);

            assertThat(keyPairService.rotateKeyPair(oldKey.getId(), createKey().build(), 0)).isFailed()
                    .detail().contains("must have the same usages");
            assertThat(keyPairService.revokeKey(oldKey.getId(), createKey().build())).isFailed()
                    .detail().contains("must have the same usages");
            verifyNoInteractions(transitEngine, observableMock);
            verify(keyPairResourceStore, never()).update(any());
        }

        @Test
        void revokeKey_whenRotatedBefore_shouldNotTouchTransitKeyOfSuccessor() {
            var oldKey = createKeyPairResource().state(KeyPairState.ROTATED).build();
            storeContains(oldKey);
            var listener = mock(KeyPairEventListener.class);
            notifyListener(listener);

            assertThat(keyPairService.revokeKey(oldKey.getId(), null)).isSucceeded();

            verify(keyPairResourceStore).update(argThat(kpr -> kpr.getState() == KeyPairState.REVOKED.code()));
            verify(keyPairResourceStore, never()).create(any());
            verify(listener).revoked(eq(oldKey), isNull());
            verifyNoMoreInteractions(listener);
            verifyNoInteractions(transitEngine);
        }

        @Test
        void revokeKey_whenRotatedBefore_shouldKeepSuccessorWithSameKeyIdActive() {
            // a successor that was created without a descriptor has the key ID of the old key pair
            var oldKey = createKeyPairResource().state(KeyPairState.ROTATED).build();
            var successor = createKeyPairResource().keyId(oldKey.getKeyId()).state(KeyPairState.ACTIVATED).build();
            storeContains(oldKey, successor);
            var listener = mock(KeyPairEventListener.class);
            notifyListener(listener);

            assertThat(keyPairService.revokeKey(oldKey.getId(), null)).isSucceeded();

            // revoking removes the key ID from the DID document, activating adds it again with the successor's public key
            var inOrder = inOrder(listener);
            inOrder.verify(listener).revoked(eq(oldKey), isNull());
            inOrder.verify(listener).activated(eq(successor), any());
        }

        @ParameterizedTest
        @EnumSource(value = KeyPairState.class, names = { "ROTATED", "REVOKED" })
        void rotateKeyPair_whenOutOfUse_shouldFail(KeyPairState state) {
            var oldKey = createKeyPairResource().state(state).build();
            storeContains(oldKey);

            assertThat(keyPairService.rotateKeyPair(oldKey.getId(), createKey().build(), 0)).isFailed()
                    .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
            verifyNoInteractions(transitEngine, observableMock);
        }

        @ParameterizedTest(name = "rotate: {0}")
        @ValueSource(booleans = { true, false })
        void replaceKeyPair_shouldCompleteNewKey(boolean rotate) {
            var oldKey = createKeyPairResource().usage(PRESENTATION_SIGNING, TOKEN_SIGNING).state(KeyPairState.ACTIVATED).build();
            storeContains(oldKey);
            transitRotates();
            var newKey = KeyDescriptor.Builder.newInstance().keyGeneratorParams(Map.of()).build();

            assertThat(rotate ? keyPairService.rotateKeyPair(oldKey.getId(), newKey, 0) : keyPairService.revokeKey(oldKey.getId(), newKey)).isSucceeded();
            verify(keyPairResourceStore).create(argThat(kpr -> kpr.getKeyId().startsWith("did:example:123#") && !kpr.getKeyId().equals(oldKey.getKeyId()) &&
                    kpr.getUsage().equals(oldKey.getUsage()) && kpr.getId().equals(newKey.getResourceId())));
            verify(transitEngine, never()).deleteKey(anyString(), anyString());
        }

        @Test
        void revokeKey_withNewKey_whenRotatedBefore_shouldAddKeyPairWithOwnTransitKey() {
            var oldKey = createKeyPairResource().state(KeyPairState.ROTATED).build();
            storeContains(oldKey);
            when(transitEngine.generateKey(eq(PARTICIPANT_ID), anyString(), eq("ecdsa-p256"))).thenReturn(Result.success(transitKeyDescriptor()));
            var listener = mock(KeyPairEventListener.class);
            notifyListener(listener);
            var newKey = KeyDescriptor.Builder.newInstance().keyGeneratorParams(Map.of("type", "ecdsa-p256")).build();

            assertThat(keyPairService.revokeKey(oldKey.getId(), newKey)).isSucceeded();

            verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldKey.getId()) && kpr.getState() == KeyPairState.REVOKED.code()));
            verify(keyPairResourceStore).create(argThat(kpr -> kpr.getState() == KeyPairState.ACTIVATED.code() && !kpr.getPrivateKeyAlias().equals(oldKey.getPrivateKeyAlias())));
            // the Transit key of the old key pair belongs to another key pair already
            verify(transitEngine, never()).rotateKey(anyString(), anyString());
            var inOrder = inOrder(listener);
            inOrder.verify(listener).revoked(eq(oldKey), any());
            inOrder.verify(listener).added(any(), any());
            inOrder.verify(listener).activated(any(), any());
        }

        @Test
        void revokeKey_withNewKey_whenRotatedBeforeAndAddingFails_shouldRollBack() {
            var oldKey = createKeyPairResource().state(KeyPairState.ROTATED).build();
            storeContains(oldKey);
            var newKey = KeyDescriptor.Builder.newInstance().keyGeneratorParams(Map.of("type", "hmac")).build();

            assertThat(keyPairService.revokeKey(oldKey.getId(), newKey)).isFailed().detail().contains("Unsupported key type");

            assertThat(transactionContext.isRolledBack(1)).isTrue();
            verifyNoInteractions(observableMock);
            verify(transitEngine, never()).generateKey(anyString(), anyString(), anyString());
        }

        @ParameterizedTest(name = "with successor: {0}")
        @ValueSource(booleans = { true, false })
        void revokeKey_whenRevokedBefore_shouldDoNothing(boolean withSuccessor) {
            var oldKey = createKeyPairResource().state(KeyPairState.REVOKED).build();
            storeContains(oldKey);

            assertThat(keyPairService.revokeKey(oldKey.getId(), withSuccessor ? createKey().build() : null)).isSucceeded();
            verify(keyPairResourceStore, never()).update(any());
            verify(keyPairResourceStore, never()).create(any());
            verifyNoInteractions(transitEngine, observableMock);
        }

        @Test
        void deactivate() {
            var keyPair = createKeyPairResource().isDefaultPair(true).state(KeyPairState.ACTIVATED).build();
            storeContains(keyPair, createKeyPairResource().state(KeyPairState.ACTIVATED).build());
            var listener = mock(KeyPairEventListener.class);
            notifyListener(listener);

            assertThat(keyPairService.deactivate(keyPair.getId())).isSucceeded();

            var inOrder = inOrder(participantContextServiceMock, keyPairResourceStore, listener);
            inOrder.verify(participantContextServiceMock).findByIdForUpdate(PARTICIPANT_ID);
            inOrder.verify(keyPairResourceStore).update(argThat(kpr -> kpr.getState() == KeyPairState.CREATED.code() && !kpr.isDefaultPair()));
            inOrder.verify(listener).deactivated(keyPair);
            verify(monitor).warning(contains("does not support deactivation"));
            verifyNoInteractions(transitEngine);
        }

        @Test
        void deactivate_whenLastActiveForUsage_shouldFail() {
            var keyPair = createKeyPairResource().state(KeyPairState.ACTIVATED).build();
            storeContains(keyPair);

            assertThat(keyPairService.deactivate(keyPair.getId())).isFailed().detail().contains("sign_presentation");
            verify(keyPairResourceStore, never()).update(any());
            verifyNoInteractions(observableMock);
        }

        @Test
        void deactivate_whenNotActive_shouldDoNothing() {
            var keyPair = createKeyPairResource().state(KeyPairState.CREATED).build();
            storeContains(keyPair);

            assertThat(keyPairService.deactivate(keyPair.getId())).isSucceeded();
            verify(keyPairResourceStore, never()).update(any());
            verifyNoInteractions(observableMock);
        }

        @ParameterizedTest
        @EnumSource(value = KeyPairState.class, names = { "ROTATED", "REVOKED" })
        void deactivate_whenOutOfUse_shouldFail(KeyPairState state) {
            var keyPair = createKeyPairResource().state(state).build();
            storeContains(keyPair);

            assertThat(keyPairService.deactivate(keyPair.getId())).isFailed()
                    .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        }
    }

    @Nested
    class OnEvent {

        @Test
        void onParticipantContextDeleted_deletesAllKeyPairsAndTransitKeys() {
            var kp1 = createKeyPairResource().id("kp-1").privateKeyAlias("alias-1").build();
            var kp2 = createKeyPairResource().id("kp-2").privateKeyAlias("alias-2").build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(kp1, kp2)));
            when(transitEngine.deleteKey(eq(PARTICIPANT_ID), anyString())).thenReturn(Result.success());

            keyPairService.on(deletedEvent());

            verify(keyPairResourceStore).deleteById("kp-1");
            verify(keyPairResourceStore).deleteById("kp-2");
            verify(transitEngine).deleteKey(PARTICIPANT_ID, "alias-1");
            verify(transitEngine).deleteKey(PARTICIPANT_ID, "alias-2");
        }

        @Test
        void onParticipantContextDeleted_whenStoreQueryFails_doesNothing() {
            when(keyPairResourceStore.query(any())).thenReturn(StoreResult.generalError("query failed"));

            keyPairService.on(deletedEvent());

            verify(keyPairResourceStore).query(any());
            verifyNoMoreInteractions(keyPairResourceStore, transitEngine);
        }

        @Test
        void onParticipantContextDeleted_whenStoreDeleteFails_logsWarning() {
            var kp1 = createKeyPairResource().id("kp-1").privateKeyAlias("alias-1").build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(kp1)));
            when(keyPairResourceStore.deleteById(anyString())).thenReturn(StoreResult.generalError("delete failed"));

            keyPairService.on(deletedEvent());

            verify(keyPairResourceStore).deleteById("kp-1");
            verifyNoMoreInteractions(transitEngine);
        }

        @Test
        void onParticipantContextDeleted_whenTransitDeleteFails_continuesAndLogs() {
            var kp1 = createKeyPairResource().id("kp-1").privateKeyAlias("alias-1").build();
            var kp2 = createKeyPairResource().id("kp-2").privateKeyAlias("alias-2").build();
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of(kp1, kp2)));
            when(transitEngine.deleteKey(PARTICIPANT_ID, "alias-1")).thenReturn(Result.failure("vault error"));
            when(transitEngine.deleteKey(PARTICIPANT_ID, "alias-2")).thenReturn(Result.success());

            keyPairService.on(deletedEvent());

            verify(keyPairResourceStore).deleteById("kp-1");
            verify(keyPairResourceStore).deleteById("kp-2");
            verify(transitEngine).deleteKey(PARTICIPANT_ID, "alias-1");
            verify(transitEngine).deleteKey(PARTICIPANT_ID, "alias-2");
            verifyNoMoreInteractions(transitEngine);
        }

        @Test
        void onParticipantContextDeleted_whenNoKeyPairs_doesNothing() {
            when(keyPairResourceStore.query(any())).thenReturn(success(List.of()));

            keyPairService.on(deletedEvent());

            verify(keyPairResourceStore).query(any());
            verifyNoMoreInteractions(keyPairResourceStore, transitEngine);
        }

        @Test
        void onOtherEvent_shouldDoNothing() {
            //noinspection unchecked
            keyPairService.on(EventEnvelope.Builder.newInstance().at(System.currentTimeMillis()).payload(KeyPairAdded.Builder.newInstance().participantContextId(PARTICIPANT_ID).build()).build());
            verifyNoInteractions(keyPairResourceStore, transitEngine);
        }

        @SuppressWarnings("unchecked")
        private EventEnvelope<ParticipantContextDeleted> deletedEvent() {
            return EventEnvelope.Builder.newInstance()
                    .payload(ParticipantContextDeleted.Builder.newInstance()
                            .participantContextId(TransitKeyPairServiceTest.PARTICIPANT_ID)
                            .build())
                    .at(System.currentTimeMillis())
                    .id(UUID.randomUUID().toString())
                    .build();
        }
    }
}