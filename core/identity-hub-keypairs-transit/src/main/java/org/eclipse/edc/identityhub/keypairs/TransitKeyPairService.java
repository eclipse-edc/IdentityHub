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
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.util.Base64URL;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import org.eclipse.edc.identityhub.spi.keypair.KeyPairService;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairEventListener;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairObservable;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState;
import org.eclipse.edc.identityhub.spi.keypair.store.KeyPairResourceStore;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextDeleted;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.identityhub.transit.TransitEngine;
import org.eclipse.edc.identityhub.transit.TransitKeyDescriptor;
import org.eclipse.edc.participantcontext.spi.store.ParticipantContextStore;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.event.Event;
import org.eclipse.edc.spi.event.EventEnvelope;
import org.eclipse.edc.spi.event.EventSubscriber;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.AbstractResult;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Clock;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static java.util.Optional.ofNullable;
import static org.eclipse.edc.identityhub.transit.TransitEngine.KEY_NAME_SEPARATOR;
import static org.eclipse.edc.identityhub.transit.TransitEngine.SUPPORTED_KEY_TYPES;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantContextState.ACTIVATED;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantContextState.CREATED;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;
import static org.eclipse.edc.spi.result.ServiceResult.success;

/**
 * {@link KeyPairService} that generates and keeps the private keys in the Transit secrets engine of HashiCorp Vault,
 * using the {@link TransitEngine}. Key pairs are stored in the {@link KeyPairResourceStore}, with the name of their
 * Transit key as private key alias. Importing keys is not supported. Rotating or revoking a key pair rotates its
 * Transit key and adds an active successor key pair for the new key version.
 */
public class TransitKeyPairService implements KeyPairService, EventSubscriber {
    public static final String DEFAULT_KEY_TYPE = "ed25519";
    private final KeyPairResourceStore keyPairResourceStore;
    private final Monitor monitor;
    private final KeyPairObservable observable;
    private final TransactionContext transactionContext;
    private final ParticipantContextStore participantContextService;
    private final TransitEngine transitEngine;
    private final Clock clock;
    private final KeyPairConstraints keyPairConstraints;

    public TransitKeyPairService(KeyPairResourceStore keyPairResourceStore, Monitor monitor, KeyPairObservable observable, TransactionContext transactionContext,
                                 ParticipantContextStore participantContextService, TransitEngine transitEngine, Clock clock) {
        this.keyPairResourceStore = keyPairResourceStore;
        this.monitor = monitor;
        this.observable = observable;
        this.transactionContext = transactionContext;
        this.participantContextService = participantContextService;
        this.transitEngine = transitEngine;
        this.clock = clock;
        this.keyPairConstraints = new KeyPairConstraints(keyPairResourceStore, participantContextService);
    }

    private static @NotNull String generateKeyName(String participantContextId, String keyId) {
        return TransitEngine.keyName(participantContextId, keyId);
    }

    @Override
    @WithSpan(value = "keypairs.add", kind = SpanKind.INTERNAL)
    public ServiceResult<Void> addKeyPair(String participantContextId, KeyDescriptor keyDescriptor, boolean makeDefault) {

        if (makeDefault && !keyDescriptor.isActive()) {
            return ServiceResult.badRequest("The default key pair must be active.");
        }
        if ((keyDescriptor.getPublicKeyJwk() != null && !keyDescriptor.getPublicKeyJwk().isEmpty()) || keyDescriptor.getPublicKeyPem() != null) {
            return ServiceResult.badRequest("Importing externally generated keys into the KeyPairService is not supported.");
        }
        // the alias is the last segment of the Transit key name, c.f. TransitEngine#keyName
        if (keyDescriptor.getPrivateKeyAlias().contains(KEY_NAME_SEPARATOR)) {
            return ServiceResult.badRequest("The privateKeyAlias '%s' must not contain '%s'.".formatted(keyDescriptor.getPrivateKeyAlias(), KEY_NAME_SEPARATOR));
        }

        try {
            return transactionContext.execute(() -> {

                // all checks come before the key is generated in Transit, which is not part of the transaction
                var result = keyPairConstraints.lock(participantContextId)
                        .compose(v -> checkParticipantState(participantContextId))
                        .compose(v -> checkKeyIdAvailable(participantContextId, keyDescriptor.getKeyId(), null))
                        .compose(v -> keyPairConstraints.checkCanAdd(participantContextId, keyDescriptor));
                if (result.failed()) {
                    return result;
                }

                // generate key using Hashicorp Transit
                var type = ofNullable(keyDescriptor.getKeyGeneratorParams())
                        .orElse(Map.of())
                        .getOrDefault("type", DEFAULT_KEY_TYPE).toString();

                if (!SUPPORTED_KEY_TYPES.contains(type)) {
                    return ServiceResult.badRequest("Unsupported key type '%s'. Only the following types are supported: %s".formatted(type, SUPPORTED_KEY_TYPES));
                }

                var keyName = generateKeyName(participantContextId, keyDescriptor.getPrivateKeyAlias());
                // an existing key is never taken over: it belongs to another key pair, which would then share its key material
                if (transitEngine.getKey(participantContextId, keyName).succeeded()) {
                    return ServiceResult.conflict("A Transit key with name '%s' already exists.".formatted(keyName));
                }
                var keyResult = transitEngine.generateKey(participantContextId, keyName, type);
                if (keyResult.failed()) {
                    return ServiceResult.from(keyResult.mapEmpty());
                }

                // Transit is not part of the transaction, so the new key is deleted again if the key pair is not added after all
                KeyPairResource newResource;
                StoreResult<Void> createResult;
                ServiceResult<Void> defaultResult = success();
                try {
                    var publicKey = keyResult.getContent().getLatestVersion();
                    if (publicKey.failed()) {
                        discardKey(participantContextId, keyName);
                        return ServiceResult.from(publicKey.mapEmpty());
                    }

                    newResource = KeyPairResource.Builder.newInstance()
                            .usage(keyDescriptor.getUsage())
                            .id(keyDescriptor.getResourceId())
                            .keyId(keyDescriptor.getKeyId())
                            .state(keyDescriptor.isActive() ? KeyPairState.ACTIVATED : KeyPairState.CREATED)
                            .isDefaultPair(makeDefault)
                            .privateKeyAlias(keyName)
                            .serializedPublicKey(decodePublicKeyToJwk(publicKey.getContent().getPublicKey()))
                            .timestamp(clock.millis())
                            .participantContextId(participantContextId)
                            .keyContext(keyDescriptor.getType())
                            .build();
                    createResult = keyPairResourceStore.create(newResource);
                    if (createResult.succeeded() && makeDefault) {
                        defaultResult = keyPairConstraints.clearOtherDefaults(newResource);
                    }
                } catch (RuntimeException e) {
                    discardKey(participantContextId, keyName);
                    throw e;
                }
                if (createResult.failed()) {
                    discardKey(participantContextId, keyName);
                    return ServiceResult.from(createResult);
                }
                if (defaultResult.failed()) {
                    discardKey(participantContextId, keyName);
                    // the new key pair was written already
                    throw new RollbackException(defaultResult);
                }

                observable.invokeForEach(l -> {
                    l.added(newResource, keyDescriptor.getType());
                    // must emit the activate event, so that downstream services get notified
                    if (keyDescriptor.isActive()) {
                        l.activated(newResource, keyDescriptor.getType());
                    }
                });
                return success();
            });
        } catch (RollbackException e) {
            return e.failure();
        }
    }

    @Override
    public void discardKeyMaterial(String participantContextId, KeyDescriptor keyDescriptor) {
        // addKeyPair always generates the key in Transit, importing a key is not supported
        discardKey(participantContextId, generateKeyName(participantContextId, keyDescriptor.getPrivateKeyAlias()));
    }

    @Override
    @WithSpan(value = "keypairs.rotate", kind = SpanKind.INTERNAL)
    public ServiceResult<Void> rotateKeyPair(String oldId, @Nullable KeyDescriptor newKeyDesc, long duration) {
        try {
            return transactionContext.execute(() -> {
                var lockedKey = findByIdAndLock(oldId);
                if (lockedKey.failed()) {
                    return lockedKey.mapEmpty();
                }
                var oldKey = lockedKey.getContent();
                if (wasTakenOutOfUse(oldKey)) {
                    return alreadyReplaced(oldKey);
                }

                var participantContextId = oldKey.getParticipantContextId();

                if (newKeyDesc != null) {
                    // a rotated key stays in the DID document, so its successor cannot have the same key ID. This is checked
                    // before anything is changed, so that a rejected successor does not leave the old key rotated. Without a
                    // successor descriptor, the successor deliberately keeps the old key ID, c.f. DidDocumentService
                    var keyIdResult = checkKeyIdAvailable(participantContextId, newKeyDesc.getKeyId(), null);
                    if (keyIdResult.failed()) {
                        return keyIdResult;
                    }
                }

                // have Transit rotate the key, and create a copy of the keypairResource
                var keyName = oldKey.getPrivateKeyAlias();
                var rotateResult = transitEngine.rotateKey(participantContextId, keyName);
                if (rotateResult.failed()) {
                    return ServiceResult.from(rotateResult);
                }
                var keyVersion = transitEngine.getKey(participantContextId, keyName)
                        .compose(tkd -> transitEngine.setMinEncryptionKeyVersion(participantContextId, keyName, tkd.getData().getLatestVersion()).compose(u -> Result.success(tkd)))
                        .compose(TransitKeyDescriptor::getLatestVersion);

                return recordKeyChange(oldKey, newKeyDesc, keyVersion, key -> key.rotate(duration), (listener, key) -> listener.rotated(key, newKeyDesc));
            });
        } catch (RollbackException e) {
            return e.failure();
        }
    }

    @Override
    @WithSpan(value = "keypairs.revoke", kind = SpanKind.INTERNAL)
    public ServiceResult<Void> revokeKey(String id, @Nullable KeyDescriptor newKeyDesc) {
        try {
            return transactionContext.execute(() -> {

                var lockedKey = findByIdAndLock(id);
                if (lockedKey.failed()) {
                    return lockedKey.mapEmpty();
                }
                var oldKey = lockedKey.getContent();

                var participantContextId = oldKey.getParticipantContextId();

                if (oldKey.getState() == KeyPairState.REVOKED.code()) {
                    // e.g. a client retrying the request: there is nothing left to revoke, and no successor is created
                    return success();
                }
                if (oldKey.getState() == KeyPairState.ROTATED.code()) {
                    return newKeyDesc == null ? revokeWithoutSuccessor(oldKey) : alreadyReplaced(oldKey);
                }

                if (newKeyDesc != null) {
                    // a revoked key is removed from the DID document, so its successor may reuse its key ID. This is checked
                    // before anything is changed, so that a rejected successor does not leave the old key revoked
                    var keyIdResult = checkKeyIdAvailable(participantContextId, newKeyDesc.getKeyId(), oldKey.getId());
                    if (keyIdResult.failed()) {
                        return keyIdResult;
                    }
                }

                // there is no "revoke" action in Transit, so we rotate the key and trim to the latest version
                var keyName = oldKey.getPrivateKeyAlias();
                var rotateResult = transitEngine.rotateKey(participantContextId, keyName);
                if (rotateResult.failed()) {
                    return ServiceResult.from(rotateResult);
                }
                var keyVersion = transitEngine.getKey(participantContextId, keyName)
                        .compose(tkd -> transitEngine.setMinEncryptionKeyVersion(participantContextId, keyName, tkd.getData().getLatestVersion())
                                .compose(u -> transitEngine.setMinDecryptionKeyVersion(participantContextId, keyName, tkd.getData().getLatestVersion()))
                                .compose(u -> transitEngine.setMinAvailableVersion(participantContextId, keyName, tkd.getData().getLatestVersion()))
                                .compose(u -> Result.success(tkd)))
                        .compose(TransitKeyDescriptor::getLatestVersion);

                return recordKeyChange(oldKey, newKeyDesc, keyVersion, KeyPairResource::revoke, (listener, key) -> listener.revoked(key, newKeyDesc));
            });
        } catch (RollbackException e) {
            return e.failure();
        }
    }

    @Override
    public ServiceResult<Collection<KeyPairResource>> query(QuerySpec querySpec) {
        return ServiceResult.from(keyPairResourceStore.query(querySpec));
    }

    @Override
    public ServiceResult<Void> activate(String keyPairResourceId) {
        monitor.warning("This implementation uses the Vault Transit Engine, which does not support activation. " +
                "Performing this action will have no effect on the key material, only on the resource stored in the database.");
        return transactionContext.execute(() -> findByIdAndLock(keyPairResourceId).compose(existingKeyPair -> {
            if (existingKeyPair.getState() == KeyPairState.ACTIVATED.code()) {
                // the key pair is in the DID document already, activating it again must not add it a second time
                return success();
            }
            return activateKeyPair(existingKeyPair);
        }));
    }

    @Override
    public ServiceResult<Void> deactivate(String keyPairResourceId) {
        monitor.warning("This implementation uses the Vault Transit Engine, which does not support deactivation. " +
                "Performing this action will have no effect on the key material, only on the resource stored in the database.");
        return transactionContext.execute(() -> findByIdAndLock(keyPairResourceId).compose(keyPair -> {
            if (keyPair.getState() == KeyPairState.CREATED.code()) {
                return success();
            }
            if (keyPair.getState() != KeyPairState.ACTIVATED.code()) {
                return ServiceResult.badRequest("Only an active key pair can be deactivated, but the state of key pair '%s' is %s.".formatted(keyPairResourceId, KeyPairState.from(keyPair.getState())));
            }
            return keyPairConstraints.checkCanDeactivate(keyPair)
                    .compose(v -> {
                        keyPair.deactivate();
                        return ServiceResult.from(keyPairResourceStore.update(keyPair));
                    })
                    .onSuccess(v -> observable.invokeForEach(l -> l.deactivated(keyPair)));
        }));
    }

    @Override
    public ServiceResult<KeyPairResource> getActiveKeyPairForUsage(String participantContextId, KeyPairUsage usage) {
        return transactionContext.execute(() -> {
            var query = queryByParticipantContextId(participantContextId)
                    .filter(new Criterion("state", "=", KeyPairState.ACTIVATED.code()))
                    .build();


            var keyPairResult = keyPairResourceStore.query(query);
            if (keyPairResult.failed()) {
                return ServiceResult.unexpected("Error obtaining private key for participant '%s': %s".formatted(participantContextId, keyPairResult.getFailureDetail()));
            }


            var keyPairs = keyPairResult.getContent().stream().filter(kp -> kp.getUsage().contains(usage)).toList();
            // check if there is a default key pair
            ServiceResult<KeyPairResource> selectedKeyPairResult;
            if (keyPairs.size() > 1) {
                selectedKeyPairResult = keyPairs.stream()
                        .filter(KeyPairResource::isDefaultPair)
                        .findAny()
                        .map(ServiceResult::success) // find the default key
                        .orElse(ServiceResult.badRequest("Multiple key-pairs found for signing credentials, but none was marked as 'default'"));
            } else { //skip check for
                selectedKeyPairResult = keyPairs.stream().findFirst()
                        .map(ServiceResult::success)
                        .orElse(ServiceResult.notFound("No active key pair found for participant '%s' with usage '%s'".formatted(participantContextId, usage.name())));
            }

            return selectedKeyPairResult;
        });
    }

    @Override
    public <E extends Event> void on(EventEnvelope<E> eventEnvelope) {
        var payload = eventEnvelope.getPayload();
        if (payload instanceof ParticipantContextDeleted deleted) {
            deleted(deleted);
        } else {
            monitor.warning("Received event with unexpected payload type: %s".formatted(payload.getClass()));
        }
    }

    private String decodePublicKeyToJwk(String publicKey) {
        // PEM-encoded SPKI (Vault returns PEM for RSA and ECDSA keys)
        if (publicKey.contains("BEGIN PUBLIC KEY")) {
            try {
                return JWK.parseFromPEMEncodedObjects(publicKey).toJSONString();
            } catch (JOSEException e) {
                throw new RuntimeException("Failed to parse PEM-encoded public key from Vault Transit", e);
            }
        }

        // if not PEM Encoded, it's an ED25519 key
        var rawBytes = Base64.getDecoder().decode(publicKey);
        try {
            return new OctetKeyPair.Builder(Curve.Ed25519, Base64URL.encode(rawBytes)).build().toJSONString();
        } catch (Exception e) {
            throw new EdcException("Unsupported key format from Vault Transit: %s".formatted(publicKey), e);
        }
    }

    /**
     * checks if the participant exists, and that its {@link IdentityHubParticipantContext#getState()} flag matches either of the given states
     *
     * @param participantContextId the ParticipantContext ID of the participant context
     * @return {@link ServiceResult#success()} if the participant context exists, and is in one of the allowed states, a failure otherwise.
     */
    private ServiceResult<Void> checkParticipantState(String participantContextId) {
        return ServiceResult.from(participantContextService.findById(participantContextId))
                .compose(participantContext -> {
                    var state = participantContext.getStateAsEnum();
                    if (!List.of(ACTIVATED, CREATED).contains(state)) {
                        return ServiceResult.badRequest("To add a key pair, the ParticipantContext with ID '%s' must be in state %s or %s but was %s."
                                .formatted(participantContextId, ACTIVATED, CREATED, state));
                    }
                    return success();
                });
    }

    private @NotNull ServiceResult<Void> activateKeyPair(KeyPairResource existingKeyPair) {
        var allowedStates = List.of(KeyPairState.ACTIVATED.code(), KeyPairState.CREATED.code());
        if (!allowedStates.contains(existingKeyPair.getState())) {
            return ServiceResult.badRequest("The key pair resource is expected to be in %s, but was %s".formatted(allowedStates, existingKeyPair.getState()));
        }
        existingKeyPair.activate();

        return ServiceResult.from(keyPairResourceStore.update(existingKeyPair)
                .onSuccess(u -> observable.invokeForEach(l -> l.activated(existingKeyPair, existingKeyPair.getKeyContext()))));
    }

    private void deleted(ParticipantContextDeleted event) {
        //hard-delete all keypairs that are associated with the deleted participant
        var query = queryByParticipantContextId(event.getParticipantContextId()).build();
        transactionContext.execute(() -> {
            keyPairResourceStore.query(query)
                    .compose(list -> {
                        var errors = list.stream()
                                .map(r -> keyPairResourceStore.deleteById(r.getId())
                                        .onSuccess(v -> transitEngine.deleteKey(r.getParticipantContextId(), r.getPrivateKeyAlias())
                                                .onFailure(f -> monitor.warning("Failed to delete key '%s' from Vault Transit engine: %s".formatted(r.getPrivateKeyAlias(), f.getFailureDetail())))))
                                .filter(StoreResult::failed)
                                .map(AbstractResult::getFailureDetail)
                                .collect(Collectors.joining(","));

                        if (errors.isEmpty()) {
                            return StoreResult.success();
                        }
                        return StoreResult.generalError("An error occurred when deleting KeyPairResources: %s".formatted(errors));
                    })
                    .onFailure(f -> monitor.warning("Removing key pairs from a deleted ParticipantContext failed: %s".formatted(f.getFailureDetail())));
        });
    }

    /**
     * A key ID identifies the verification method of its key pair in the DID document, so it must not be shared with another
     * key pair of the participant context that is, or may become, part of the DID document, i.e. one that is not revoked.
     *
     * @param exceptKeyPairId the ID of a key pair that is about to be revoked, so that its key ID may be reused, or null
     * @return A successful result if the key ID is available, or an error result otherwise
     */
    private ServiceResult<Void> checkKeyIdAvailable(String participantContextId, String keyId, @Nullable String exceptKeyPairId) {
        var keyIdForm = checkKeyIdForm(participantContextId, keyId);
        if (keyIdForm.failed()) {
            return keyIdForm;
        }
        var query = queryByParticipantContextId(participantContextId)
                .filter(new Criterion("keyId", "=", keyId))
                .build();
        var existingKeyPairs = keyPairResourceStore.query(query);
        if (existingKeyPairs.failed()) {
            return ServiceResult.fromFailure(existingKeyPairs);
        }
        var inUse = existingKeyPairs.getContent().stream()
                .filter(keyPair -> !keyPair.getId().equals(exceptKeyPairId))
                .anyMatch(keyPair -> keyPair.getState() != KeyPairState.REVOKED.code());
        return inUse
                ? ServiceResult.conflict("A key pair with key ID '%s' already exists for participant context '%s'.".formatted(keyId, participantContextId))
                : success();
    }

    /**
     * Checks that the key ID is a DID URL of the participant's DID, c.f. {@link KeyIdValidator}.
     */
    private ServiceResult<Void> checkKeyIdForm(String participantContextId, String keyId) {
        return ServiceResult.from(participantContextService.findById(participantContextId))
                .compose(participantContext -> new KeyIdValidator(participantContext.getIdentity()).validate(keyId)
                        .flatMap(result -> result.succeeded() ? success() : ServiceResult.badRequest(result.getFailureDetail())));
    }

    /**
     * Records that the Transit key of a key pair was rotated, by adding a successor with the new key version, and taking the
     * old key pair out of use.
     * <p>
     * Transit cannot undo a rotation, so it happens before anything is written to the database. If recording it fails, the
     * transaction is rolled back all the same, so that the old key pair is not taken out of use without its successor. The
     * key pairs then lag behind Transit, which signs with the latest key version, while the DID document still has the
     * previous one, so that signatures fail until they are reconciled manually.
     *
     * @param takeOutOfUse rotates or revokes the old key pair
     * @param announce     emits the event about the old key pair
     */
    private ServiceResult<Void> recordKeyChange(KeyPairResource oldKey, @Nullable KeyDescriptor newKeyDesc, Result<TransitKeyDescriptor.KeyVersion> keyVersion,
                                                Consumer<KeyPairResource> takeOutOfUse, BiConsumer<KeyPairEventListener, KeyPairResource> announce) {
        if (keyVersion.failed()) {
            reportUnrecordedKeyChange(oldKey, keyVersion.getFailureDetail());
            return ServiceResult.from(keyVersion.mapEmpty());
        }

        KeyPairResource successor;
        // the successor is always active, so it takes over the default flag, which is reset when the old key pair is taken out of use
        var wasDefault = oldKey.isDefaultPair();
        StoreResult<Void> result;
        try {
            successor = KeyPairResource.Builder.newInstance()
                    .usage(oldKey.getUsage())
                    .id(ofNullable(newKeyDesc).map(KeyDescriptor::getResourceId).orElse(UUID.randomUUID().toString()))
                    .keyId(ofNullable(newKeyDesc).map(KeyDescriptor::getKeyId).orElse(oldKey.getKeyId()))
                    .state(KeyPairState.ACTIVATED)
                    .isDefaultPair(wasDefault)
                    // the successor is a new version of the same Transit key, so the alias of the successor descriptor is not used
                    .privateKeyAlias(oldKey.getPrivateKeyAlias())
                    .serializedPublicKey(decodePublicKeyToJwk(keyVersion.getContent().getPublicKey()))
                    .timestamp(clock.millis())
                    .participantContextId(oldKey.getParticipantContextId())
                    .keyContext(oldKey.getKeyContext())
                    .build();
            takeOutOfUse.accept(oldKey);
            // the old key pair is written first, because the successor may have its key ID
            var updateResult = keyPairResourceStore.update(oldKey);
            result = updateResult.failed() ? updateResult : keyPairResourceStore.create(successor);
        } catch (RuntimeException e) {
            reportUnrecordedKeyChange(oldKey, e.getMessage());
            throw e;
        }
        if (result.failed()) {
            reportUnrecordedKeyChange(oldKey, result.getFailureDetail());
            throw new RollbackException(ServiceResult.fromFailure(result));
        }

        // the successor is announced after the old key pair, because it may have the same key ID: without a successor
        // descriptor, it keeps the old key ID, and a revoked key pair is removed from the DID document
        observable.invokeForEach(l -> {
            announce.accept(l, oldKey);
            l.added(successor, oldKey.getKeyContext());
            l.activated(successor, oldKey.getKeyContext());
        });
        return success();
    }

    /**
     * Revokes a key pair that was rotated before. Its Transit key is left alone: the latest version belongs to the
     * successor, whose signatures would fail verification if the key was rotated again, and earlier versions cannot be used for
     * signing anymore.
     * <p>
     * A successor that was created without a descriptor has the same key ID. Revoking the old key pair removes that key ID from
     * the DID document, so the successor is announced as activated again.
     */
    private ServiceResult<Void> revokeWithoutSuccessor(KeyPairResource keyPair) {
        var query = queryByParticipantContextId(keyPair.getParticipantContextId())
                .filter(new Criterion("keyId", "=", keyPair.getKeyId()))
                .filter(new Criterion("state", "=", KeyPairState.ACTIVATED.code()))
                .build();
        var activeWithSameKeyId = keyPairResourceStore.query(query);
        if (activeWithSameKeyId.failed()) {
            return ServiceResult.fromFailure(activeWithSameKeyId);
        }
        keyPair.revoke();
        return ServiceResult.from(keyPairResourceStore.update(keyPair))
                .onSuccess(v -> observable.invokeForEach(l -> {
                    l.revoked(keyPair, null);
                    activeWithSameKeyId.getContent().forEach(successor -> l.activated(successor, successor.getKeyContext()));
                }));
    }

    private ServiceResult<Void> alreadyReplaced(KeyPairResource keyPair) {
        return ServiceResult.badRequest("Key pair '%s' was rotated or revoked before, so its Transit key already belongs to a successor, and cannot get another one.".formatted(keyPair.getId()));
    }

    private boolean wasTakenOutOfUse(KeyPairResource keyPair) {
        return keyPair.getState() == KeyPairState.ROTATED.code() || keyPair.getState() == KeyPairState.REVOKED.code();
    }

    private void reportUnrecordedKeyChange(KeyPairResource oldKey, String failureDetail) {
        monitor.severe(("The Transit key '%s' of key pair '%s' was rotated, but the key pairs could not be updated: %s. Signatures fail " +
                "verification until the key pairs are reconciled with the Transit key manually.").formatted(oldKey.getPrivateKeyAlias(), oldKey.getId(), failureDetail));
    }

    /**
     * Deletes a Transit key whose key pair is not added after all.
     */
    private void discardKey(String participantContextId, String keyName) {
        transitEngine.deleteKey(participantContextId, keyName)
                .onFailure(f -> monitor.warning("Failed to delete the Transit key '%s' of a key pair that was not added, it must be deleted manually: %s"
                        .formatted(keyName, f.getFailureDetail())));
    }

    /**
     * Finds the key pair and locks its participant context, c.f. {@link KeyPairConstraints#lock(String)}. The key pair is read
     * again once the lock is held, because another transaction may have changed it in the meantime.
     */
    private ServiceResult<KeyPairResource> findByIdAndLock(String id) {
        var keyPair = findById(id);
        if (keyPair == null) {
            return notFound(id);
        }
        return keyPairConstraints.lock(keyPair.getParticipantContextId())
                .compose(v -> {
                    var lockedKeyPair = findById(id);
                    return lockedKeyPair == null ? notFound(id) : success(lockedKeyPair);
                });
    }

    private <T> ServiceResult<T> notFound(String id) {
        return ServiceResult.notFound("A KeyPairResource with ID '%s' does not exist.".formatted(id));
    }

    private KeyPairResource findById(String oldId) {
        var q = QuerySpec.Builder.newInstance()
                .filter(new Criterion("id", "=", oldId)).build();
        return keyPairResourceStore.query(q).map(list -> list.stream().findFirst().orElse(null)).orElse(f -> null);
    }

    /**
     * Rolls back a change of key pairs that could not be written completely, and carries its failure out of the
     * transaction.
     */
    private static class RollbackException extends EdcException {
        private final ServiceResult<Void> failure;

        RollbackException(ServiceResult<Void> failure) {
            super(failure.getFailureDetail());
            this.failure = failure;
        }

        ServiceResult<Void> failure() {
            return failure;
        }
    }
}
