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

package org.eclipse.edc.identityhub.keypairs;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.OctetKeyPairGenerator;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairEventListener;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairObservable;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState;
import org.eclipse.edc.identityhub.spi.keypair.store.KeyPairResourceStore;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.identityhub.transaction.TrackingTransactionContext;
import org.eclipse.edc.participantcontext.spi.store.ParticipantContextStore;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContext;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContextState;
import org.eclipse.edc.query.CriterionOperatorRegistryImpl;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceFailure;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.spi.security.Vault;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatcher;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class KeyPairServiceImplTest {

    public static final String PARTICIPANT_ID = "test-participant";
    private static final String NEW_KEY_ID = "did:example:123#test-kid";
    private final KeyPairResourceStore keyPairResourceStore = mock(i -> StoreResult.success());
    private final Vault vault = mock();
    private final KeyPairObservable observableMock = mock();
    private final ParticipantContextStore participantContextServiceMock = mock();
    private final Monitor monitor = mock();
    private final TrackingTransactionContext transactionContext = new TrackingTransactionContext();
    private final KeyPairServiceImpl keyPairService = new KeyPairServiceImpl(keyPairResourceStore, vault, monitor, observableMock, transactionContext, participantContextServiceMock, Clock.systemUTC());


    @BeforeEach
    void setup() {
        when(keyPairResourceStore.query(any())).thenReturn(success(List.of()));
        when(vault.storeSecret(anyString(), anyString(), anyString())).thenReturn(Result.success());
        when(vault.deleteSecret(anyString(), anyString())).thenReturn(Result.success());
        when(participantContextServiceMock.findById(anyString()))
                .thenReturn(StoreResult.success(ParticipantContext.Builder.newInstance()
                        .participantContextId(PARTICIPANT_ID)
                        .identity("did:example:123")
                        .property(API_TOKEN_ALIAS, "apitoken-alias").build()));
        when(participantContextServiceMock.findByIdForUpdate(anyString())).thenAnswer(i -> participantContextServiceMock.findById(i.getArgument(0)));
    }

    @ParameterizedTest(name = "make default: {0}")
    @ValueSource(booleans = {true, false})
    void addKeyPair_publicKeyGiven(boolean makeDefault) {

        when(keyPairResourceStore.create(any())).thenReturn(success());
        var key = createKey().publicKeyJwk(createJwk()).publicKeyPem(null).keyGeneratorParams(null).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, makeDefault)).isSucceeded();

        // the key ID of the new key is checked to not be in use already
        verify(keyPairResourceStore).query(argThat(isKeyIdQuery(key.getKeyId())));
        // a new default key pair replaces the existing ones
        verify(keyPairResourceStore, times(makeDefault ? 2 : 1)).query(any());
        // the private key of an imported key pair was not stored by IdentityHub
        verify(keyPairResourceStore).create(argThat(kpr -> kpr.isDefaultPair() == makeDefault && kpr.getParticipantContextId().equals(PARTICIPANT_ID) &&
                kpr.getState() == KeyPairState.ACTIVATED.code() && !kpr.isPrivateKeyManaged()));
        // the key pair is written in its final state, and announced as added and activated at once
        verify(observableMock).invokeForEach(any());
        verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
    }

    @ParameterizedTest(name = "make default: {0}")
    @ValueSource(booleans = {true, false})
    void addKeyPair_shouldGenerate_storesInVault(boolean makeDefault) {
        when(keyPairResourceStore.create(any())).thenReturn(success());

        var key = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, makeDefault)).isSucceeded();

        // an existing secret is never overwritten
        verify(vault).resolveSecret(PARTICIPANT_ID, key.getPrivateKeyAlias());
        verify(vault).storeSecret(anyString(), eq(key.getPrivateKeyAlias()), anyString());
        // the key ID of the new key is checked to not be in use already
        verify(keyPairResourceStore).query(argThat(isKeyIdQuery(key.getKeyId())));
        // a new default key pair replaces the existing ones
        verify(keyPairResourceStore, times(makeDefault ? 2 : 1)).query(any());
        verify(keyPairResourceStore).create(argThat(kpr -> kpr.isDefaultPair() == makeDefault &&
                kpr.getParticipantContextId().equals(PARTICIPANT_ID) &&
                kpr.getState() == KeyPairState.ACTIVATED.code() && kpr.isPrivateKeyManaged()));
        // the key pair is written in its final state, and announced as added and activated at once
        verify(observableMock).invokeForEach(any());
        verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
    }

    @Test
    void addKeyPair_assertActiveState_whenKeyActive() {
        var isActive = true;
        when(keyPairResourceStore.query(any())).thenReturn(success(Collections.emptySet()));
        when(keyPairResourceStore.create(any())).thenReturn(success());

        var key = createKey().publicKeyJwk(null).publicKeyPem(null)
                .active(isActive)
                .keyGeneratorParams(Map.of(
                        "algorithm", "EdDSA",
                        "curve", "Ed25519"
                )).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isSucceeded();

        // an existing secret is never overwritten
        verify(vault).resolveSecret(PARTICIPANT_ID, key.getPrivateKeyAlias());
        verify(vault).storeSecret(anyString(), eq(key.getPrivateKeyAlias()), anyString());
        // the key ID of the new key is checked, and other default key pairs are looked for
        verify(keyPairResourceStore, times(2)).query(any());
        verify(keyPairResourceStore).query(argThat(isKeyIdQuery(key.getKeyId())));
        verify(keyPairResourceStore).create(argThat(kpr -> kpr.isDefaultPair() && kpr.getParticipantContextId().equals(PARTICIPANT_ID) && kpr.getState() == KeyPairState.ACTIVATED.code()));
        // the key pair is written in its final state, and announced as added and activated at once
        verify(observableMock).invokeForEach(any());
        verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
    }

    @Test
    void addKeyPair_assertActiveState_whenKeyNotActive() {
        var isActive = false;
        when(keyPairResourceStore.query(any())).thenReturn(success(List.of(createKeyPairResource().usage(PRESENTATION_SIGNING).state(KeyPairState.ACTIVATED).build())));
        when(keyPairResourceStore.query(argThat(isKeyIdQuery(NEW_KEY_ID)))).thenReturn(success(List.of()));
        when(keyPairResourceStore.create(any())).thenReturn(success());

        var key = createKey().publicKeyJwk(null).publicKeyPem(null)
                .active(isActive)
                .keyGeneratorParams(Map.of(
                        "algorithm", "EdDSA",
                        "curve", "Ed25519"
                )).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, false)).isSucceeded();

        // an existing secret is never overwritten
        verify(vault).resolveSecret(PARTICIPANT_ID, key.getPrivateKeyAlias());
        verify(vault).storeSecret(anyString(), eq(key.getPrivateKeyAlias()), anyString());
        // the key ID of the new key is checked, and other active keys are looked for, because the new key is inactive
        verify(keyPairResourceStore, times(2)).query(any());
        verify(keyPairResourceStore).query(argThat(isKeyIdQuery(key.getKeyId())));
        verify(keyPairResourceStore).create(argThat(kpr -> !kpr.isDefaultPair() && kpr.getParticipantContextId().equals(PARTICIPANT_ID) && kpr.getState() == KeyPairState.CREATED.code()));
        verify(observableMock, times(1)).invokeForEach(any());
        verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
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


    @Test
    void rotateKeyPair_withNewKey() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().id(oldId).build();

        storeFinds(oldKey);
        when(keyPairResourceStore.create(any())).thenReturn(success());

        var newKey = createKey().publicKeyPem("foobarpem").publicKeyJwk(null).keyGeneratorParams(null).build();

        assertThat(keyPairService.rotateKeyPair(oldId, newKey, Duration.ofDays(100).toMillis())).isSucceeded();

        // the old key is looked up, and read again once the lock is held, and the successor's key ID is checked
        verify(keyPairResourceStore, times(3)).query(any());
        verify(keyPairResourceStore).query(argThat(isKeyIdQuery(newKey.getKeyId())));
        verify(keyPairResourceStore).create(argThat(kpr -> !kpr.getId().equals(oldId) && kpr.getState() == KeyPairState.ACTIVATED.code()));
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldId) && kpr.getState() == KeyPairState.ROTATED.code()));
        verify(vault).deleteSecret(anyString(), eq(oldKey.getPrivateKeyAlias())); //deletes old private key
        verify(observableMock, times(2)).invokeForEach(any()); // 1 for rotate, 1 for add and activate
        verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
    }

    @Test
    void rotateKeyPair_withoutNewKey() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().id(oldId).build();

        storeFinds(oldKey);
        when(keyPairResourceStore.create(any())).thenReturn(success());

        assertThat(keyPairService.rotateKeyPair(oldId, null, Duration.ofDays(100).toMillis())).isSucceeded();

        // once to find the key pair, and once again when the lock is held
        verify(keyPairResourceStore, times(2)).query(any());
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldId)));
        verify(vault).deleteSecret(anyString(), eq(oldKey.getPrivateKeyAlias())); //deletes old private key
        verify(observableMock).invokeForEach(any());
        verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
    }

    @Test
    void rotateKeyPair_withNewKeyGenerate() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().id(oldId).build();

        storeFinds(oldKey);
        when(keyPairResourceStore.create(any())).thenReturn(success());

        var newKey = createKey().publicKeyPem(null).publicKeyJwk(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        assertThat(keyPairService.rotateKeyPair(oldId, newKey, Duration.ofDays(100).toMillis())).isSucceeded();

        // the old key is looked up, and read again once the lock is held, and the successor's key ID is checked
        verify(keyPairResourceStore, times(3)).query(any());
        verify(keyPairResourceStore).query(argThat(isKeyIdQuery(newKey.getKeyId())));
        verify(keyPairResourceStore).create(argThat(kpr -> !kpr.getId().equals(oldId) && kpr.getState() == KeyPairState.ACTIVATED.code()));
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldId) && kpr.getState() == KeyPairState.ROTATED.code()));
        verify(vault).deleteSecret(anyString(), eq(oldKey.getPrivateKeyAlias())); //deletes old private key
        verify(vault).resolveSecret(PARTICIPANT_ID, newKey.getPrivateKeyAlias());
        verify(vault).storeSecret(anyString(), eq(newKey.getPrivateKeyAlias()), anyString());
        verify(observableMock, times(2)).invokeForEach(any()); // 1 for rotate, 1 for add and activate
        verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
    }

    @Test
    void rotateKeyPair_oldKeyWasDefault_withNewKey() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().isDefaultPair(true).id(oldId).build();

        storeFinds(oldKey);
        when(keyPairResourceStore.create(any())).thenReturn(success());

        var newKey = createKey().publicKeyPem(null).publicKeyJwk(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        assertThat(keyPairService.rotateKeyPair(oldId, newKey, Duration.ofDays(100).toMillis())).isSucceeded();

        // the old key is looked up, and read again once the lock is held, the successor's key ID is checked, and other default key pairs are looked for
        verify(keyPairResourceStore, times(4)).query(any());
        verify(keyPairResourceStore).query(argThat(isKeyIdQuery(newKey.getKeyId())));
        verify(keyPairResourceStore).create(argThat(kpr -> !kpr.getId().equals(oldId) && kpr.getState() == KeyPairState.ACTIVATED.code() && kpr.isDefaultPair()));
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldId) && kpr.getState() == KeyPairState.ROTATED.code()));
        verify(vault).deleteSecret(anyString(), eq(oldKey.getPrivateKeyAlias())); //deletes old private key
        verify(vault).resolveSecret(PARTICIPANT_ID, newKey.getPrivateKeyAlias());
        verify(vault).storeSecret(anyString(), eq(newKey.getPrivateKeyAlias()), anyString());
        verify(observableMock, times(2)).invokeForEach(any()); // 1 for rotate, 1 for add and activate
        verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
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
    void revokeKey_withNewKey() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().id(oldId).build();
        storeFinds(oldKey);
        when(keyPairResourceStore.create(any())).thenReturn(success());

        var newKey = createKey().build();
        assertThat(keyPairService.revokeKey(oldId, newKey)).isSucceeded();

        // the old key is looked up, and read again once the lock is held, and the successor's key ID is checked
        verify(keyPairResourceStore, times(3)).query(any());
        verify(keyPairResourceStore).query(argThat(isKeyIdQuery(newKey.getKeyId())));
        verify(keyPairResourceStore).create(argThat(kpr -> !kpr.isDefaultPair() && kpr.getState() == KeyPairState.ACTIVATED.code()));
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldId) && kpr.getState() == KeyPairState.REVOKED.code()));
        verify(vault).deleteSecret(anyString(), eq(oldKey.getPrivateKeyAlias()));
        verifyNoMoreInteractions(vault, keyPairResourceStore);
    }

    @Test
    void revokeKey_withoutNewKey() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().isDefaultPair(true).id(oldId).build();
        storeFinds(oldKey);

        assertThat(keyPairService.revokeKey(oldId, null)).isSucceeded();

        // once to find the key pair, and once again when the lock is held
        verify(keyPairResourceStore, times(2)).query(any());
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldId) && kpr.getState() == KeyPairState.REVOKED.code()));
        verify(vault).deleteSecret(anyString(), eq(oldKey.getPrivateKeyAlias()));
        verify(observableMock).invokeForEach(any());
        verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
    }

    @Test
    void revokeKey_oldKeyWasDefault_withNewKey() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().isDefaultPair(true).id(oldId).build();
        storeFinds(oldKey);
        when(keyPairResourceStore.create(any())).thenReturn(success());

        var newKey = createKey().build();
        assertThat(keyPairService.revokeKey(oldId, newKey)).isSucceeded();

        // the old key is looked up, and read again once the lock is held, the successor's key ID is checked, and other default key pairs are looked for
        verify(keyPairResourceStore, times(4)).query(any());
        verify(keyPairResourceStore).query(argThat(isKeyIdQuery(newKey.getKeyId())));
        verify(keyPairResourceStore).create(argThat(kpr -> kpr.isDefaultPair() && kpr.getState() == KeyPairState.ACTIVATED.code()));
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldId) && kpr.getState() == KeyPairState.REVOKED.code()));
        verify(vault).deleteSecret(anyString(), eq(oldKey.getPrivateKeyAlias()));
        verify(observableMock, times(2)).invokeForEach(any()); // 1 for revoke, 1 for add and activate
        verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
    }

    @Test
    void revokeKey_oldKeyWasDefault_withNewKeyNotActive() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().isDefaultPair(true).id(oldId).build();
        var otherKey = createKeyPairResource().usage(PRESENTATION_SIGNING).state(KeyPairState.ACTIVATED).build();
        storeContains(oldKey, otherKey);
        when(keyPairResourceStore.create(any())).thenReturn(success());

        var newKey = createKey().active(false).build();
        assertThat(keyPairService.revokeKey(oldId, newKey)).isSucceeded();

        // an inactive key pair cannot be the default
        verify(keyPairResourceStore).create(argThat(kpr -> !kpr.isDefaultPair() && kpr.getState() == KeyPairState.CREATED.code()));
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldId) && kpr.getState() == KeyPairState.REVOKED.code()));
        verify(vault).deleteSecret(anyString(), eq(oldKey.getPrivateKeyAlias()));
        verify(observableMock, times(2)).invokeForEach(any()); // 1 for revoke, 1 for add
    }

    @Test
    void revokeKey_oldKeyWasDefault_withoutNewKey() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().isDefaultPair(true).id(oldId).build();
        storeFinds(oldKey);

        assertThat(keyPairService.revokeKey(oldId, null)).isSucceeded();

        // once to find the key pair, and once again when the lock is held
        verify(keyPairResourceStore, times(2)).query(any());
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldId) && kpr.getState() == KeyPairState.REVOKED.code()));
        verify(vault).deleteSecret(anyString(), eq(oldKey.getPrivateKeyAlias()));
        verify(observableMock).invokeForEach(any());
        verifyNoMoreInteractions(keyPairResourceStore, vault, observableMock);
    }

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
    void addKeyPair_whenKeyIdInUse_shouldFailWithoutStoringKeyMaterial() {
        var existingKey = createKeyPairResource().keyId(NEW_KEY_ID).state(KeyPairState.ACTIVATED).build();
        when(keyPairResourceStore.query(argThat(isKeyIdQuery(NEW_KEY_ID)))).thenReturn(success(List.of(existingKey)));

        var key = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        // the key ID identifies the verification method in the DID document, which must be unique
        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.CONFLICT);
        verify(vault, never()).storeSecret(anyString(), anyString(), anyString());
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(observableMock);
    }

    @Test
    void addKeyPair_whenKeyIdOnlyUsedByRevokedKey_shouldSucceed() {
        // a revoked key is not in the DID document anymore
        var revokedKey = createKeyPairResource().keyId(NEW_KEY_ID).state(KeyPairState.REVOKED).build();
        when(keyPairResourceStore.query(argThat(isKeyIdQuery(NEW_KEY_ID)))).thenReturn(success(List.of(revokedKey)));
        when(keyPairResourceStore.create(any())).thenReturn(success());

        var key = createKey().publicKeyJwk(createJwk()).publicKeyPem(null).keyGeneratorParams(null).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isSucceeded();
        verify(keyPairResourceStore).create(any());
    }

    // the key ID becomes the id of the verification method and the kid of signed tokens, which must be a DID URL of the participant
    @ParameterizedTest
    @ValueSource(strings = { "test-kid", "#test-kid", "did:example:123", "did:example:123#", "did:example:1234#test-kid", "did:example:other#test-kid" })
    void addKeyPair_whenKeyIdIsNotDidUrlOfParticipant_shouldFailWithoutStoringKeyMaterial(String keyId) {
        var key = createKey().keyId(keyId).publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed()
                .satisfies(failure -> {
                    assertThat(failure.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
                    assertThat(failure.getFailureDetail()).contains("'%s'".formatted(keyId), "did:example:123#<fragment>");
                });
        verify(vault, never()).storeSecret(anyString(), anyString(), anyString());
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(observableMock);
    }

    @ParameterizedTest
    @ValueSource(strings = { "test-kid", "#test-kid", "did:example:other#test-kid" })
    void rotateKeyPair_whenSuccessorKeyIdIsNotDidUrlOfParticipant_shouldFailWithoutRotating(String keyId) {
        var oldId = "old-id";
        storeFinds(createKeyPairResource().id(oldId).build());

        assertThat(keyPairService.rotateKeyPair(oldId, createKey().keyId(keyId).build(), Duration.ofDays(100).toMillis())).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        verify(vault, never()).deleteSecret(anyString(), anyString());
        verify(keyPairResourceStore, never()).update(any());
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(observableMock);
    }

    @ParameterizedTest
    @ValueSource(strings = { "test-kid", "#test-kid", "did:example:other#test-kid" })
    void revokeKey_whenSuccessorKeyIdIsNotDidUrlOfParticipant_shouldFailWithoutRevoking(String keyId) {
        var oldId = "old-id";
        storeFinds(createKeyPairResource().id(oldId).build());

        assertThat(keyPairService.revokeKey(oldId, createKey().keyId(keyId).build())).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        verify(vault, never()).deleteSecret(anyString(), anyString());
        verify(keyPairResourceStore, never()).update(any());
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(observableMock);
    }

    @Test
    void rotateKeyPair_whenSuccessorReusesKeyId_shouldFailWithoutRotating() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().id(oldId).keyId(NEW_KEY_ID).state(KeyPairState.ACTIVATED).build();
        // the store finds the old key both by its ID and by its key ID
        when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));

        var newKey = createKey().build();

        // a rotated key stays in the DID document, so its successor cannot use the same key ID
        assertThat(keyPairService.rotateKeyPair(oldId, newKey, Duration.ofDays(100).toMillis())).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.CONFLICT);
        verify(vault, never()).deleteSecret(anyString(), anyString());
        verify(keyPairResourceStore, never()).update(any());
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(observableMock);
    }

    @Test
    void revokeKey_whenSuccessorReusesKeyIdOfRevokedKey_shouldSucceed() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().usage(PRESENTATION_SIGNING).id(oldId).keyId(NEW_KEY_ID).state(KeyPairState.ACTIVATED).build();
        // the store finds the old key both by its ID and by its key ID
        when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)));
        when(keyPairResourceStore.create(any())).thenReturn(success());

        var newKey = createKey().build();

        // a revoked key is removed from the DID document, so its successor may use the same key ID
        assertThat(keyPairService.revokeKey(oldId, newKey)).isSucceeded();
        verify(keyPairResourceStore).create(argThat(kpr -> kpr.getKeyId().equals(NEW_KEY_ID)));
    }

    @Test
    void addKeyPair_whenSecretWithAliasExists_shouldFailWithoutOverwritingIt() {
        // e.g. the private key of another key pair
        when(vault.resolveSecret(PARTICIPANT_ID, "private-alias")).thenReturn("existing-secret");
        var key = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.CONFLICT);
        verify(vault, never()).storeSecret(anyString(), anyString(), anyString());
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(observableMock);
    }

    @Test
    void addKeyPair_whenPublicKeyJwkIsPrivate_shouldFailWithoutStoringIt() {
        Map<String, Object> privateJwk;
        try {
            // a full key pair, pasted by mistake
            privateJwk = new OctetKeyPairGenerator(Curve.Ed25519).generate().toJSONObject();
        } catch (JOSEException e) {
            throw new RuntimeException(e);
        }
        var key = createKey().publicKeyJwk(privateJwk).publicKeyPem(null).keyGeneratorParams(null).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        verifyNoInteractions(keyPairResourceStore, vault, observableMock);
    }

    @Test
    void addKeyPair_whenGeneratorParamsInvalid_shouldFailBeforeTransaction() {
        var key = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "RSA",
                "length", 16384
        )).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        // the participant context is only looked up in the transaction
        verifyNoInteractions(participantContextServiceMock, keyPairResourceStore, vault, observableMock);
    }

    @Test
    void rotateKeyPair_whenSuccessorGeneratorParamsInvalid_shouldFailWithoutRotating() {
        var oldKey = createKeyPairResource().build();
        storeFinds(oldKey);
        var newKey = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EC",
                "curve", "secp256k1"
        )).build();

        assertThat(keyPairService.rotateKeyPair(oldKey.getId(), newKey, 0)).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        verifyNoInteractions(keyPairResourceStore, vault, observableMock);
    }

    @Test
    void addKeyPair_whenStoringPrivateKeyFails_shouldFail() {
        when(vault.storeSecret(anyString(), anyString(), anyString())).thenReturn(Result.failure("vault unavailable"));
        var key = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed()
                .detail().contains("vault unavailable");
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(observableMock);
    }

    @Test
    void addKeyPair_whenCreateFails_shouldDeletePrivateKeyWithoutRollingBack() {
        when(keyPairResourceStore.create(any())).thenReturn(StoreResult.alreadyExists("key pair exists"));
        var key = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed()
                .detail().isEqualTo("key pair exists");

        var inOrder = inOrder(vault, keyPairResourceStore);
        inOrder.verify(vault).storeSecret(anyString(), eq(key.getPrivateKeyAlias()), anyString());
        inOrder.verify(keyPairResourceStore).create(any());
        inOrder.verify(vault).deleteSecret(PARTICIPANT_ID, key.getPrivateKeyAlias());
        verifyNoInteractions(observableMock);
        // nothing was written, so the caller decides whether a surrounding transaction, e.g. the one creating a participant
        // context, is rolled back
        assertThat(transactionContext.isRolledBack(1)).isFalse();
    }

    @Test
    void discardKeyMaterial_whenGenerated_shouldDeletePrivateKey() {
        var key = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        keyPairService.discardKeyMaterial(PARTICIPANT_ID, key);

        verify(vault).deleteSecret(PARTICIPANT_ID, key.getPrivateKeyAlias());
        verifyNoMoreInteractions(vault);
        verifyNoInteractions(keyPairResourceStore, observableMock);
    }

    @Test
    void discardKeyMaterial_whenImported_shouldNotDeletePrivateKey() {
        var key = createKey().publicKeyJwk(createJwk()).publicKeyPem(null).keyGeneratorParams(null).build();

        keyPairService.discardKeyMaterial(PARTICIPANT_ID, key);

        // the private key of an imported key pair was stored by someone else
        verifyNoInteractions(vault, keyPairResourceStore, observableMock);
    }

    @Test
    void discardKeyMaterial_whenDeletingFails_shouldWarn() {
        when(vault.deleteSecret(anyString(), anyString())).thenReturn(Result.failure("vault down"));
        var key = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        keyPairService.discardKeyMaterial(PARTICIPANT_ID, key);

        verify(monitor).warning(contains(key.getPrivateKeyAlias()));
    }

    @Test
    void revokeKey_withNewKey_shouldRevokeOldKeyFirstAndDeleteOldPrivateKeyLast() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().id(oldId).build();
        storeFinds(oldKey);
        var transactionsOfDeletes = new ArrayList<Integer>();
        when(vault.deleteSecret(anyString(), anyString())).thenAnswer(i -> {
            transactionsOfDeletes.add(transactionContext.currentTransaction());
            return Result.success();
        });
        var listener = mock(KeyPairEventListener.class);
        doAnswer(i -> {
            i.<Consumer<KeyPairEventListener>>getArgument(0).accept(listener);
            return null;
        }).when(observableMock).invokeForEach(any());

        var newKey = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();
        assertThat(keyPairService.revokeKey(oldId, newKey)).isSucceeded();

        // the successor's private key is stored before anything is written, and the events, which may take locks, come
        // last. The old key pair is written and announced first, because its successor may have the same key ID
        var inOrder = inOrder(vault, keyPairResourceStore, listener);
        inOrder.verify(vault).storeSecret(anyString(), eq(newKey.getPrivateKeyAlias()), anyString());
        inOrder.verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldId)));
        inOrder.verify(keyPairResourceStore).create(argThat(kpr -> kpr.getKeyId().equals(NEW_KEY_ID)));
        inOrder.verify(listener).revoked(argThat(kpr -> kpr.getId().equals(oldId)), argThat(d -> d.getResourceId().equals(newKey.getResourceId())));
        inOrder.verify(listener).added(argThat(kpr -> kpr.getKeyId().equals(NEW_KEY_ID)), any());
        inOrder.verify(listener).activated(argThat(kpr -> kpr.getKeyId().equals(NEW_KEY_ID)), any());
        inOrder.verify(vault).deleteSecret(PARTICIPANT_ID, oldKey.getPrivateKeyAlias());
        // the old private key is only deleted once the transaction is completed, so that a failure leaves the old key usable
        assertThat(transactionsOfDeletes).containsExactly(0);
    }

    @Test
    void revokeKey_withNewKey_whenUpdatingOldKeyFails_shouldNotCreateSuccessor() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().id(oldId).build();
        storeFinds(oldKey);
        when(keyPairResourceStore.update(any())).thenReturn(StoreResult.generalError("update failed"));
        var newKey = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        assertThat(keyPairService.revokeKey(oldId, newKey)).isFailed().detail().isEqualTo("update failed");

        verify(keyPairResourceStore, never()).create(any());
        verify(vault).deleteSecret(PARTICIPANT_ID, newKey.getPrivateKeyAlias());
        // the old key stays usable
        verify(vault, never()).deleteSecret(anyString(), eq(oldKey.getPrivateKeyAlias()));
        verifyNoInteractions(observableMock);
    }

    @Test
    void revokeKey_withNewKey_whenCreatingSuccessorFails_shouldRollBack() {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().id(oldId).build();
        storeFinds(oldKey);
        when(keyPairResourceStore.create(any())).thenReturn(StoreResult.alreadyExists("key pair exists"));
        var newKey = createKey().publicKeyJwk(null).publicKeyPem(null).keyGeneratorParams(Map.of(
                "algorithm", "EdDSA",
                "curve", "Ed25519"
        )).build();

        assertThat(keyPairService.revokeKey(oldId, newKey)).isFailed().detail().isEqualTo("key pair exists");

        // the old key pair was revoked already, and must not stay revoked without its successor
        assertThat(transactionContext.isRolledBack(1)).isTrue();
        verify(vault).deleteSecret(PARTICIPANT_ID, newKey.getPrivateKeyAlias());
        verify(vault, never()).deleteSecret(anyString(), eq(oldKey.getPrivateKeyAlias()));
        verifyNoInteractions(observableMock);
    }

    @Test
    void rotateKeyPair_withNewKey_whenParticipantDeactivated_shouldFailWithoutRotating() {
        var oldId = "old-id";
        storeFinds(createKeyPairResource().id(oldId).build());
        when(participantContextServiceMock.findById(anyString())).thenReturn(StoreResult.success(ParticipantContext.Builder.newInstance()
                .participantContextId(PARTICIPANT_ID)
                .identity("did:example:123")
                .state(ParticipantContextState.DEACTIVATED)
                .build()));

        // the successor is checked before anything is changed, so that the old key is not left rotated without it
        assertThat(keyPairService.rotateKeyPair(oldId, createKey().build(), Duration.ofDays(100).toMillis())).isFailed();
        verify(keyPairResourceStore, never()).update(any());
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(vault, observableMock);
    }

    @Test
    void revokeKey_whenImported_shouldNotDeletePrivateKey() {
        var oldId = "old-id";
        storeFinds(createKeyPairResource().id(oldId).privateKeyAlias("participant-apikey").privateKeyManaged(false).build());

        assertThat(keyPairService.revokeKey(oldId, null)).isSucceeded();

        // the alias of an imported key pair may refer to any secret, which IdentityHub must not delete
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getState() == KeyPairState.REVOKED.code()));
        verifyNoInteractions(vault);
    }

    @Test
    void rotateKeyPair_whenImported_shouldNotDeletePrivateKey() {
        var oldId = "old-id";
        storeFinds(createKeyPairResource().id(oldId).privateKeyAlias("participant-apikey").privateKeyManaged(false).build());
        when(keyPairResourceStore.create(any())).thenReturn(success());

        assertThat(keyPairService.rotateKeyPair(oldId, createKey().build(), Duration.ofDays(1).toMillis())).isSucceeded();

        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getState() == KeyPairState.ROTATED.code()));
        verify(vault, never()).deleteSecret(anyString(), anyString());
    }

    @Test
    void revokeKey_whenKeyWasRotated_shouldNotDeletePrivateKeyAgain() {
        var oldId = "old-id";
        storeFinds(createKeyPairResource().id(oldId).state(KeyPairState.ROTATED).build());

        assertThat(keyPairService.revokeKey(oldId, null)).isSucceeded();

        // its private key was deleted when it was rotated
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getState() == KeyPairState.REVOKED.code()));
        verifyNoInteractions(vault);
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

    @ParameterizedTest(name = "Valid state = {0}")
    // cannot use enum literals and the .code() method -> needs to be compile constant
    @ValueSource(ints = {100, 200})
    void activate(int validState) {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().id(oldId).state(validState).build();

        storeFinds(oldKey);
        when(keyPairResourceStore.update(any())).thenReturn(success());

        assertThat(keyPairService.activate(oldId)).isSucceeded();
    }

    @ParameterizedTest(name = "Valid state = {0}")
    // cannot use enum literals and the .code() method -> needs to be compile constant
    @ValueSource(ints = {0, 30, 400, -10})
    void activate_invalidState(int validState) {
        var oldId = "old-id";
        var oldKey = createKeyPairResource().id(oldId).state(validState).build();

        storeFinds(oldKey);
        when(keyPairResourceStore.update(any())).thenReturn(success());

        assertThat(keyPairService.activate(oldId))
                .isFailed()
                .detail()
                .isEqualTo("The key pair resource is expected to be in [200, 100], but was %s".formatted(validState));
    }

    @Test
    void activate_notExists() {

        when(keyPairResourceStore.query(any())).thenReturn(success(List.of()));

        assertThat(keyPairService.activate("notexists"))
                .isFailed()
                .detail()
                .isEqualTo("A KeyPairResource with ID 'notexists' does not exist.");
    }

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

    @Test
    void addKeyPair_shouldLockParticipantContextBeforeReadingKeyPairs() {
        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, createKey().build(), true)).isSucceeded();

        var inOrder = inOrder(participantContextServiceMock, keyPairResourceStore);
        inOrder.verify(participantContextServiceMock).findByIdForUpdate(PARTICIPANT_ID);
        inOrder.verify(keyPairResourceStore).query(any());
        inOrder.verify(keyPairResourceStore).create(any());
    }

    @Test
    void addKeyPair_inactive_whenUsageNotCovered_shouldFail() {
        storeContains(createKeyPairResource().usage(TOKEN_SIGNING).state(KeyPairState.ACTIVATED).build(),
                createKeyPairResource().usage(PRESENTATION_SIGNING).state(KeyPairState.CREATED).build(),
                createKeyPairResource().usage(PRESENTATION_SIGNING).state(KeyPairState.ROTATED).build());
        var key = createKey().usage(Set.of(PRESENTATION_SIGNING, TOKEN_SIGNING)).active(false).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, false)).isFailed().satisfies(f -> {
            assertThat(f.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
            assertThat(f.getFailureDetail()).contains("sign_presentation").doesNotContain("sign_token");
        });
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(vault, observableMock);
    }

    @Test
    void addKeyPair_inactive_whenUsagesCoveredByDifferentKeyPairs_shouldSucceed() {
        storeContains(createKeyPairResource().usage(TOKEN_SIGNING).state(KeyPairState.ACTIVATED).build(),
                createKeyPairResource().usage(PRESENTATION_SIGNING).state(KeyPairState.ACTIVATED).build());
        var key = createKey().usage(Set.of(PRESENTATION_SIGNING, TOKEN_SIGNING)).active(false).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, false)).isSucceeded();
        verify(keyPairResourceStore).create(argThat(kpr -> kpr.getState() == KeyPairState.CREATED.code()));
    }

    @Test
    void addKeyPair_inactiveDefault_shouldFail() {
        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, createKey().active(false).build(), true)).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        verifyNoInteractions(keyPairResourceStore, vault, observableMock);
    }

    @Test
    void addKeyPair_default_shouldOnlyClearDefaultsWithSharedUsage() {
        var sharesUsage = createKeyPairResource().usage(PRESENTATION_SIGNING, TOKEN_SIGNING).isDefaultPair(true).state(KeyPairState.ACTIVATED).build();
        var otherUsage = createKeyPairResource().usage(CREDENTIAL_SIGNING).isDefaultPair(true).state(KeyPairState.ACTIVATED).build();
        storeContains(sharesUsage, otherUsage);

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, createKey().build(), true)).isSucceeded();

        verify(keyPairResourceStore).create(argThat(KeyPairResource::isDefaultPair));
        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(sharesUsage.getId()) && !kpr.isDefaultPair() && kpr.getState() == KeyPairState.ACTIVATED.code()));
        verify(keyPairResourceStore, never()).update(argThat(kpr -> kpr.getId().equals(otherUsage.getId())));
    }

    @Test
    void addKeyPair_default_whenClearingDefaultFails_shouldRollBackAndDeletePrivateKey() {
        storeContains(createKeyPairResource().usage(PRESENTATION_SIGNING).isDefaultPair(true).state(KeyPairState.ACTIVATED).build());
        when(keyPairResourceStore.update(any())).thenReturn(StoreResult.generalError("update failed"));
        var key = createKey().publicKeyJwk(null).keyGeneratorParams(Map.of("algorithm", "EdDSA")).build();

        assertThat(keyPairService.addKeyPair(PARTICIPANT_ID, key, true)).isFailed().detail().isEqualTo("update failed");

        // the new key pair was written already
        assertThat(transactionContext.isRolledBack(1)).isTrue();
        verify(vault).deleteSecret(PARTICIPANT_ID, key.getPrivateKeyAlias());
        verifyNoInteractions(observableMock);
    }

    @ParameterizedTest(name = "rotate: {0}")
    @ValueSource(booleans = {true, false})
    void replaceKeyPair_whenSuccessorInactiveAndUsageNotCovered_shouldFailWithoutChanges(boolean rotate) {
        var oldKey = createKeyPairResource().usage(PRESENTATION_SIGNING).state(KeyPairState.ACTIVATED).build();
        storeContains(oldKey);
        var newKey = createKey().active(false).build();

        // the old key pair does not count, because it is taken out of use
        assertThat(rotate ? keyPairService.rotateKeyPair(oldKey.getId(), newKey, 0) : keyPairService.revokeKey(oldKey.getId(), newKey)).isFailed().satisfies(f -> {
            assertThat(f.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
            assertThat(f.getFailureDetail()).contains("sign_presentation");
        });
        assertThat(oldKey.getState()).isEqualTo(KeyPairState.ACTIVATED.code());
        verify(keyPairResourceStore, never()).update(any());
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(vault, observableMock);
    }

    @ParameterizedTest(name = "rotate: {0}")
    @ValueSource(booleans = {true, false})
    void replaceKeyPair_whenSuccessorHasOtherUsages_shouldFailWithoutChanges(boolean rotate) {
        var oldKey = createKeyPairResource().usage(PRESENTATION_SIGNING, TOKEN_SIGNING).state(KeyPairState.ACTIVATED).build();
        // the usages must be the same, even if another active key pair covers the rest
        storeContains(oldKey, createKeyPairResource().usage(KeyPairUsage.values()).state(KeyPairState.ACTIVATED).build());

        assertThat(List.of(Set.of(PRESENTATION_SIGNING), Set.of(KeyPairUsage.values()), Set.of(PRESENTATION_SIGNING, CREDENTIAL_SIGNING))).allSatisfy(usages -> {
            var newKey = createKey().usage(usages).build();
            assertThat(rotate ? keyPairService.rotateKeyPair(oldKey.getId(), newKey, 0) : keyPairService.revokeKey(oldKey.getId(), newKey)).isFailed().satisfies(f -> {
                assertThat(f.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
                assertThat(f.getFailureDetail()).contains("must have the same usages", "sign_presentation, sign_token, but has");
            });
        });
        verify(keyPairResourceStore, never()).update(any());
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(vault, observableMock);
    }

    @ParameterizedTest
    @EnumSource(value = KeyPairState.class, names = {"ROTATED", "REVOKED"})
    void rotateKeyPair_whenOutOfUse_shouldFail(KeyPairState state) {
        var oldKey = createKeyPairResource().state(state).build();
        storeContains(oldKey);

        // e.g. a client retrying the request, which must not add another key pair
        assertThat(keyPairService.rotateKeyPair(oldKey.getId(), createKey().build(), 0)).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        verify(keyPairResourceStore, never()).update(any());
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(vault, observableMock);
    }

    @ParameterizedTest(name = "with successor: {0}")
    @ValueSource(booleans = {true, false})
    void revokeKey_whenRevokedBefore_shouldDoNothing(boolean withSuccessor) {
        var oldKey = createKeyPairResource().state(KeyPairState.REVOKED).build();
        storeContains(oldKey);
        var newKey = createKey().publicKeyJwk(null).keyGeneratorParams(Map.of("algorithm", "EdDSA")).build();

        assertThat(keyPairService.revokeKey(oldKey.getId(), withSuccessor ? newKey : null)).isSucceeded();
        verify(keyPairResourceStore, never()).update(any());
        verify(keyPairResourceStore, never()).create(any());
        verifyNoInteractions(vault, observableMock);
    }

    @Test
    void revokeKeyPair_shouldUseKeyPairAsReadUnderLock() {
        var oldKey = createKeyPairResource().state(KeyPairState.ACTIVATED).build();
        var rotatedMeanwhile = createKeyPairResource().id(oldKey.getId()).state(KeyPairState.ROTATED).build();
        when(keyPairResourceStore.query(any())).thenReturn(success(List.of(oldKey)), success(List.of(rotatedMeanwhile)));

        assertThat(keyPairService.revokeKey(oldKey.getId(), null)).isSucceeded();

        var inOrder = inOrder(participantContextServiceMock, keyPairResourceStore);
        inOrder.verify(keyPairResourceStore).query(any());
        inOrder.verify(participantContextServiceMock).findByIdForUpdate(PARTICIPANT_ID);
        inOrder.verify(keyPairResourceStore).query(any());
        // the private key was deleted by the concurrent rotation
        verifyNoInteractions(vault);
    }

    @ParameterizedTest(name = "rotate: {0}")
    @ValueSource(booleans = {true, false})
    void replaceKeyPair_withGeneratorParams_shouldCompleteNewKey(boolean rotate) {
        var oldKey = createKeyPairResource().usage(PRESENTATION_SIGNING, TOKEN_SIGNING).state(KeyPairState.ACTIVATED).isDefaultPair(true).build();
        storeContains(oldKey);
        var listener = mock(KeyPairEventListener.class);
        doAnswer(i -> {
            i.<Consumer<KeyPairEventListener>>getArgument(0).accept(listener);
            return null;
        }).when(observableMock).invokeForEach(any());
        var newKey = KeyDescriptor.Builder.newInstance().keyGeneratorParams(Map.of("algorithm", "EC")).build();

        assertThat(rotate ? keyPairService.rotateKeyPair(oldKey.getId(), newKey, 0) : keyPairService.revokeKey(oldKey.getId(), newKey)).isSucceeded();

        verify(keyPairResourceStore).create(argThat(kpr -> kpr.getKeyId().startsWith("did:example:123#") && !kpr.getKeyId().equals(oldKey.getKeyId()) &&
                kpr.getUsage().equals(oldKey.getUsage()) && kpr.isDefaultPair() && kpr.getState() == KeyPairState.ACTIVATED.code()));
        // the event carries the completed descriptor
        if (rotate) {
            verify(listener).rotated(eq(oldKey), argThat(d -> d.getKeyId() != null));
        } else {
            verify(listener).revoked(eq(oldKey), argThat(d -> d.getKeyId() != null));
        }
    }

    @ParameterizedTest(name = "rotate: {0}")
    @ValueSource(booleans = {true, false})
    void replaceKeyPair_withoutKeyMaterial_shouldNotAddKeyPair(boolean rotate) {
        var oldKey = createKeyPairResource().state(KeyPairState.ACTIVATED).build();
        storeContains(oldKey);
        var newKey = KeyDescriptor.Builder.newInstance().keyId(NEW_KEY_ID).build();

        // the last active key pair can be rotated or revoked
        assertThat(rotate ? keyPairService.rotateKeyPair(oldKey.getId(), newKey, 0) : keyPairService.revokeKey(oldKey.getId(), newKey)).isSucceeded();

        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getState() == (rotate ? KeyPairState.ROTATED : KeyPairState.REVOKED).code()));
        verify(keyPairResourceStore, never()).create(any());
        verify(vault, never()).storeSecret(anyString(), anyString(), anyString());
    }

    @Test
    void replaceKeyPair_withPublicKeyButWithoutAlias_shouldFail() {
        var oldKey = createKeyPairResource().state(KeyPairState.ACTIVATED).build();
        storeContains(oldKey);

        assertThat(keyPairService.revokeKey(oldKey.getId(), KeyDescriptor.Builder.newInstance().publicKeyJwk(createJwk()).build())).isFailed()
                .detail().contains("privateKeyAlias");
        verify(keyPairResourceStore, never()).update(any());
    }

    @Test
    void revokeKey_withNewKey_whenRotatedBefore_shouldRevokeAndAdd() {
        var oldKey = createKeyPairResource().state(KeyPairState.ROTATED).build();
        var activeKey = createKeyPairResource().state(KeyPairState.ACTIVATED).isDefaultPair(true).build();
        storeContains(oldKey, activeKey);
        var newKey = KeyDescriptor.Builder.newInstance().keyGeneratorParams(Map.of("algorithm", "EC")).build();

        // the same as revoking the key pair, and then adding a new one
        assertThat(keyPairService.revokeKey(oldKey.getId(), newKey)).isSucceeded();

        verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(oldKey.getId()) && kpr.getState() == KeyPairState.REVOKED.code()));
        verify(keyPairResourceStore).create(argThat(kpr -> kpr.getState() == KeyPairState.ACTIVATED.code() && !kpr.isDefaultPair()));
        verify(vault, never()).deleteSecret(anyString(), anyString());
    }

    @Test
    void deactivate() {
        var keyPair = createKeyPairResource().isDefaultPair(true).state(KeyPairState.ACTIVATED).build();
        storeContains(keyPair, createKeyPairResource().state(KeyPairState.ACTIVATED).build());
        var listener = mock(KeyPairEventListener.class);
        doAnswer(i -> {
            i.<Consumer<KeyPairEventListener>>getArgument(0).accept(listener);
            return null;
        }).when(observableMock).invokeForEach(any());

        assertThat(keyPairService.deactivate(keyPair.getId())).isSucceeded();

        var inOrder = inOrder(participantContextServiceMock, keyPairResourceStore, listener);
        inOrder.verify(participantContextServiceMock).findByIdForUpdate(PARTICIPANT_ID);
        inOrder.verify(keyPairResourceStore).update(argThat(kpr -> kpr.getId().equals(keyPair.getId()) && kpr.getState() == KeyPairState.CREATED.code() && !kpr.isDefaultPair()));
        inOrder.verify(listener).deactivated(keyPair);
        // the key pair can be activated again
        verifyNoInteractions(vault);
    }

    @Test
    void deactivate_whenLastActiveForUsage_shouldFail() {
        var keyPair = createKeyPairResource().usage(TOKEN_SIGNING, CREDENTIAL_SIGNING).state(KeyPairState.ACTIVATED).build();
        storeContains(keyPair, createKeyPairResource().usage(TOKEN_SIGNING).state(KeyPairState.ACTIVATED).build());

        assertThat(keyPairService.deactivate(keyPair.getId())).isFailed().satisfies(f -> {
            assertThat(f.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
            assertThat(f.getFailureDetail()).contains("sign_credentials").doesNotContain("sign_token");
        });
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
    @EnumSource(value = KeyPairState.class, names = {"ROTATED", "REVOKED"})
    void deactivate_whenOutOfUse_shouldFail(KeyPairState state) {
        var keyPair = createKeyPairResource().state(state).build();
        storeContains(keyPair);

        assertThat(keyPairService.deactivate(keyPair.getId())).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        verify(keyPairResourceStore, never()).update(any());
    }

    @Test
    void deactivate_notExists() {
        assertThat(keyPairService.deactivate("notexists")).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.NOT_FOUND);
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

    /**
     * Lets the store find the given key pair, but no key pair that uses the key ID of the new key.
     */
    private void storeFinds(KeyPairResource keyPair) {
        when(keyPairResourceStore.query(any())).thenReturn(success(List.of(keyPair)));
        when(keyPairResourceStore.query(argThat(isKeyIdQuery(NEW_KEY_ID)))).thenReturn(success(List.of()));
    }

    private ArgumentMatcher<QuerySpec> isKeyIdQuery(String keyId) {
        return query -> query != null && query.getFilterExpression().contains(new Criterion("keyId", "=", keyId));
    }

    private KeyPairResource.Builder createKeyPairResource() {
        return KeyPairResource.Builder.newPresentationSigning()
                .id(UUID.randomUUID().toString())
                .keyId("did:example:123#test-key-1")
                .privateKeyAlias("private-key-alias")
                .privateKeyManaged(true)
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
                .publicKeyJwk(createJwk());
    }

    private Map<String, Object> createJwk() {
        try {
            return new OctetKeyPairGenerator(Curve.Ed25519)
                    .generate()
                    .toPublicJWK()
                    .toJSONObject();
        } catch (JOSEException e) {
            throw new RuntimeException(e);
        }
    }
}