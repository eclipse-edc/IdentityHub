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

import com.nimbusds.jose.jwk.JWK;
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
import org.eclipse.edc.participantcontext.spi.store.ParticipantContextStore;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContextState;
import org.eclipse.edc.security.token.jwt.CryptoConverter;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.event.Event;
import org.eclipse.edc.spi.event.EventEnvelope;
import org.eclipse.edc.spi.event.EventSubscriber;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.AbstractResult;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.spi.security.Vault;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.security.KeyPair;
import java.time.Clock;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.eclipse.edc.participantcontext.spi.types.ParticipantContextState.ACTIVATED;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantContextState.CREATED;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;
import static org.eclipse.edc.spi.result.ServiceResult.success;

/**
 * {@link KeyPairService} that keeps key pairs in the {@link KeyPairResourceStore} and the private keys it generates in
 * the {@link Vault}. Deletes the key pairs of a participant context on {@link ParticipantContextDeleted}.
 */
public class KeyPairServiceImpl implements KeyPairService, EventSubscriber {
    private final KeyPairResourceStore keyPairResourceStore;
    private final Vault vault;
    private final Monitor monitor;
    private final KeyPairObservable observable;
    private final TransactionContext transactionContext;
    private final ParticipantContextStore participantContextService;
    private final Clock clock;
    private final KeyPairConstraints keyPairConstraints;
    private final ActiveKeyPairSelector activeKeyPairSelector;
    private final ReplacementKeyDescriptorFactory replacementFactory = new ReplacementKeyDescriptorFactory();

    public KeyPairServiceImpl(KeyPairResourceStore keyPairResourceStore, Vault vault, Monitor monitor, KeyPairObservable observable, TransactionContext transactionContext,
                              ParticipantContextStore participantContextService, Clock clock) {
        this.keyPairResourceStore = keyPairResourceStore;
        this.vault = vault;
        this.monitor = monitor;
        this.observable = observable;
        this.transactionContext = transactionContext;
        this.participantContextService = participantContextService;
        this.clock = clock;
        this.keyPairConstraints = new KeyPairConstraints(keyPairResourceStore, participantContextService);
        this.activeKeyPairSelector = new ActiveKeyPairSelector(keyPairResourceStore);
    }

    @Override
    @WithSpan(value = "keypairs.add", kind = SpanKind.INTERNAL)
    public ServiceResult<Void> addKeyPair(String participantContextId, KeyDescriptor keyDescriptor, boolean makeDefault) {
        if (makeDefault && !keyDescriptor.isActive()) {
            return ServiceResult.badRequest("The default key pair must be active.");
        }
        var keyMaterial = generateKeyPair(keyDescriptor).compose(keyPair -> createKeyMaterial(keyDescriptor, keyPair));
        if (keyMaterial.failed()) {
            return keyMaterial.mapFailure();
        }

        try {
            return transactionContext.execute(() -> {

                var result = keyPairConstraints.lock(participantContextId)
                        .compose(v -> checkParticipantState(participantContextId, ACTIVATED, CREATED))
                        .compose(v -> checkKeyIdAvailable(participantContextId, keyDescriptor.getKeyId(), null))
                        .compose(v -> keyPairConstraints.checkCanAdd(participantContextId, keyDescriptor));
                if (result.failed()) {
                    return result;
                }

                // a failure is returned rather than thrown if nothing was written to the database, so that the caller decides
                // whether a surrounding transaction, e.g. the one that creates the participant context, is rolled back
                return storePrivateKey(participantContextId, keyDescriptor, keyMaterial.getContent())
                        .compose(newKey -> createKeyPair(newKey, makeDefault))
                        .onSuccess(this::announceAdded)
                        .mapEmpty();
            });
        } catch (RollbackException e) {
            return e.failure();
        }
    }

    @Override
    public void discardKeyMaterial(String participantContextId, KeyDescriptor keyDescriptor) {
        // only the private key of a key pair that is generated here is stored in the vault, c.f. storePrivateKey
        if (keyDescriptor.getKeyGeneratorParams() != null) {
            discardPrivateKey(participantContextId, keyDescriptor.getPrivateKeyAlias());
        }
    }

    @Override
    public ServiceResult<Void> rotateKeyPair(String oldId, @Nullable KeyDescriptor newKeyDesc, long duration) {
        // a rotated key stays in the DID document, so its successor cannot have the same key ID
        return replaceKeyPair(oldId, newKeyDesc, false, false, oldKey -> oldKey.rotate(duration), KeyPairEventListener::rotated);
    }

    @Override
    public ServiceResult<Void> revokeKey(String id, @Nullable KeyDescriptor newKeyDesc) {
        // a revoked key is removed from the DID document, so its successor may have the same key ID
        return replaceKeyPair(id, newKeyDesc, true, true, KeyPairResource::revoke, KeyPairEventListener::revoked);
    }

    @Override
    public ServiceResult<Collection<KeyPairResource>> query(QuerySpec querySpec) {
        return ServiceResult.from(keyPairResourceStore.query(querySpec));
    }

    @Override
    public ServiceResult<Void> activate(String keyPairResourceId) {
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
        return transactionContext.execute(() -> activeKeyPairSelector.select(participantContextId, usage));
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

    /**
     * checks if the participant exists, and that its {@link IdentityHubParticipantContext#getState()} flag matches either of the given states
     *
     * @param participantContextId the ParticipantContext ID of the participant context
     * @param allowedStates        a (possible empty) list of allowed states a participant may be in for a particular operation.
     * @return {@link ServiceResult#success()} if the participant context exists, and is in one of the allowed states, a failure otherwise.
     */
    private ServiceResult<Void> checkParticipantState(String participantContextId, ParticipantContextState... allowedStates) {
        return ServiceResult.from(participantContextService.findById(participantContextId))
                .compose(participantContext -> {
                    var state = participantContext.getStateAsEnum();
                    if (!Arrays.asList(allowedStates).contains(state)) {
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
                                .map(r -> keyPairResourceStore.deleteById(r.getId()))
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
     * Takes a key pair out of use, by rotating or revoking it, and adds its successor, if one is given.
     * <p>
     * The vault is not part of the transaction, so its changes are ordered around it:
     * <ul>
     *     <li>The successor's private key is stored before anything is written to the database, and before any event takes
     *     further locks, e.g. on the DID document. It is deleted again if the successor is not added after all.</li>
     *     <li>The successor and the old key pair are written in the same transaction, which is rolled back if either of them
     *     fails, so that the old key pair is never taken out of use without its successor.</li>
     *     <li>The events are only emitted once both are written, the old key pair's first: a revoked key pair is removed
     *     from the DID document, and its successor may have the same key ID.</li>
     *     <li>The old private key is only deleted from the vault once the transaction is completed, so that a failure leaves
     *     the old key pair usable.</li>
     * </ul>
     *
     * @param successorMayReuseKeyId whether the successor may have the key ID of the old key pair
     * @param allowOutOfUse          whether the old key pair may have been rotated or revoked before
     * @param takeOutOfUse           rotates or revokes the old key pair
     * @param announcement           emits the event about the old key pair
     */
    private ServiceResult<Void> replaceKeyPair(String oldId, @Nullable KeyDescriptor requestedKey, boolean successorMayReuseKeyId, boolean allowOutOfUse,
                                               Consumer<KeyPairResource> takeOutOfUse, Announcement announcement) {
        var addNewKey = replacementFactory.isNewKeyRequested(requestedKey);
        if (!addNewKey) {
            monitor.warning("Rotating or revoking key pair '%s' without adding a new one may leave the participant without an active key pair.".formatted(oldId));
        }
        ServiceResult<KeyPair> generatedKeyPair = addNewKey ? generateKeyPair(requestedKey) : success();
        if (generatedKeyPair.failed()) {
            return generatedKeyPair.mapFailure();
        }

        ServiceResult<Replacement> result;
        try {
            result = transactionContext.execute(() -> {
                var lockedKey = findByIdAndLock(oldId);
                if (lockedKey.failed()) {
                    return lockedKey.mapFailure();
                }
                var oldKey = lockedKey.getContent();
                if (allowOutOfUse && oldKey.getState() == KeyPairState.REVOKED.code()) {
                    // e.g. a client retrying the request: there is nothing left to revoke, and nothing is added
                    return success(new Replacement(oldKey, false));
                }
                if (!allowOutOfUse) {
                    var canRotate = keyPairConstraints.checkCanRotate(oldKey);
                    if (canRotate.failed()) {
                        return canRotate.mapFailure();
                    }
                }
                // the private key of a key pair that was rotated or revoked before is deleted already, and that of an imported
                // key pair is not owned by IdentityHub: its alias may refer to any secret in the vault
                var replacement = new Replacement(oldKey, oldKey.isPrivateKeyManaged() && !wasTakenOutOfUse(oldKey));

                if (!addNewKey) {
                    takeOutOfUse.accept(oldKey);
                    return ServiceResult.from(keyPairResourceStore.update(oldKey))
                            .onSuccess(v -> observable.invokeForEach(l -> announcement.announce(l, oldKey, null)))
                            .map(v -> replacement);
                }

                var newKeyDescriptor = replacementFactory.create(oldKey, requestedKey);
                // the successor is checked before anything is written, so that a rejected successor does not leave the old
                // key pair out of use
                var participantContextId = oldKey.getParticipantContextId();
                var check = checkParticipantState(participantContextId, ACTIVATED, CREATED)
                        .compose(v -> checkKeyIdAvailable(participantContextId, newKeyDescriptor.getKeyId(), successorMayReuseKeyId ? oldKey.getId() : null))
                        .compose(v -> keyPairConstraints.checkCanReplace(oldKey, newKeyDescriptor));
                if (check.failed()) {
                    return check.mapFailure();
                }
                var newKeyMaterial = createKeyMaterial(newKeyDescriptor, generatedKeyPair.getContent());
                if (newKeyMaterial.failed()) {
                    return newKeyMaterial.mapFailure();
                }

                // an active successor takes over the default flag, which is reset when the old key pair is taken out of use
                var makeDefault = oldKey.isDefaultPair() && newKeyDescriptor.isActive();
                takeOutOfUse.accept(oldKey);

                return storePrivateKey(participantContextId, newKeyDescriptor, newKeyMaterial.getContent())
                        .compose(newKey -> writeReplacement(oldKey, newKey, makeDefault))
                        .onSuccess(successor -> {
                            // the outgoing old key pair is announced first: a revoked key pair is removed from the DID document, and
                            // its successor may have the same key ID
                            observable.invokeForEach(l -> announcement.announce(l, oldKey, newKeyDescriptor));
                            announceAdded(successor);
                        })
                        .map(v -> replacement);
            });
        } catch (RollbackException e) {
            return e.failure();
        }

        return result
                .onSuccess(replacement -> {
                    if (replacement.deletePrivateKey()) {
                        deletePrivateKey(replacement.oldKey());
                    }
                })
                .mapEmpty();
    }

    /**
     * Writes the old key pair, which was taken out of use, and its successor. The old key pair is written first, because
     * the successor may have its key ID, and only one key pair per key ID may be in use. Once the old key pair is written, a failure throws a
     * {@link RollbackException}, because the transaction is only rolled back when an exception is thrown.
     */
    private ServiceResult<KeyPairResource> writeReplacement(KeyPairResource oldKey, NewKey newKey, boolean makeDefault) {
        StoreResult<Void> updateResult;
        try {
            updateResult = keyPairResourceStore.update(oldKey);
        } catch (RuntimeException e) {
            discardPrivateKey(newKey);
            throw e;
        }
        if (updateResult.failed()) {
            discardPrivateKey(newKey);
            return ServiceResult.fromFailure(updateResult);
        }

        var successor = createKeyPair(newKey, makeDefault);
        if (successor.failed()) {
            throw new RollbackException(successor.mapFailure());
        }
        return successor;
    }

    /**
     * Generates the key pair that is about to be added, unless its public key is supplied. Generating a key takes a while, so
     * this happens before the transaction is opened.
     *
     * @return the key pair, or an empty result if the public key is supplied
     */
    private ServiceResult<KeyPair> generateKeyPair(KeyDescriptor keyDescriptor) {
        if (keyDescriptor.getKeyGeneratorParams() == null) {
            return success();
        }
        var keyPair = KeyPairGenerator.generateKeyPair(keyDescriptor.getKeyGeneratorParams());
        return keyPair.succeeded() ? success(keyPair.getContent()) : ServiceResult.badRequest(keyPair.getFailureDetail());
    }

    /**
     * Creates the key material from the generated key pair, or from the public key that is supplied.
     */
    private ServiceResult<KeyMaterial> createKeyMaterial(KeyDescriptor keyDescriptor, @Nullable KeyPair generatedKeyPair) {
        if (generatedKeyPair != null) {
            var privateJwk = CryptoConverter.createJwk(generatedKeyPair, keyDescriptor.getKeyId());
            return success(new KeyMaterial(privateJwk.toPublicJWK().toJSONString(), privateJwk));
        }
        if (keyDescriptor.getPrivateKeyAlias() == null) {
            return ServiceResult.badRequest("The privateKeyAlias must be specified if a public key is given.");
        }
        // either take the public key from the JWK structure or the PEM field. Only the public key is published, a JWK
        // that contains private key material is rejected rather than stripped, because that key must be considered leaked.
        if (keyDescriptor.getPublicKeyJwk() != null) {
            var publicJwk = PublicKeyJwk.parse(keyDescriptor.getPublicKeyJwk());
            return publicJwk.succeeded()
                    ? success(new KeyMaterial(publicJwk.getContent().toJSONString(), null))
                    : ServiceResult.badRequest(publicJwk.getFailureDetail());
        }
        if (keyDescriptor.getPublicKeyPem() == null) {
            return ServiceResult.badRequest("Either the public key must be specified (PEM or JWK), or the parameters to generate a key pair.");
        }
        return success(new KeyMaterial(keyDescriptor.getPublicKeyPem().replace("\\n", "\n"), null));
    }

    /**
     * Stores the private key of a key pair that is generated here. The private key of a key pair whose public key is
     * supplied was stored in the vault beforehand.
     * <p>
     * The vault is not part of the transaction, so this happens before anything is written to the database, and the private
     * key is deleted again if the key pair is not added after all, c.f. {@link #discardPrivateKey(NewKey)}. An existing
     * secret is never overwritten: it may be the private key of another key pair, or any other secret of the participant
     * context.
     */
    private ServiceResult<NewKey> storePrivateKey(String participantContextId, KeyDescriptor keyDescriptor, KeyMaterial keyMaterial) {
        if (keyMaterial.privateJwk() == null) {
            return success(new NewKey(participantContextId, keyDescriptor, keyMaterial.publicKeySerialized(), false));
        }

        var alias = keyDescriptor.getPrivateKeyAlias();
        if (vault.resolveSecret(participantContextId, alias) != null) {
            return ServiceResult.conflict("A secret with alias '%s' already exists for participant context '%s'.".formatted(alias, participantContextId));
        }

        var storeResult = vault.storeSecret(participantContextId, alias, keyMaterial.privateJwk().toJSONString());
        if (storeResult.failed()) {
            return ServiceResult.unexpected("Failed to store the private key with alias '%s': %s".formatted(alias, storeResult.getFailureDetail()));
        }
        return success(new NewKey(participantContextId, keyDescriptor, keyMaterial.publicKeySerialized(), true));
    }

    /**
     * Writes a new key pair. If it becomes the default, the default flag of other key pairs that share a usage with it is
     * cleared. If that fails, its private key is deleted from the vault again. Once the new key pair is written, a failure
     * throws a {@link RollbackException}, because the transaction is only rolled back when an exception is thrown.
     */
    private ServiceResult<KeyPairResource> createKeyPair(NewKey newKey, boolean makeDefault) {
        var keyDescriptor = newKey.descriptor();
        var keyPair = KeyPairResource.Builder.newInstance()
                .usage(keyDescriptor.getUsage())
                .id(keyDescriptor.getResourceId())
                .keyId(keyDescriptor.getKeyId())
                .state(keyDescriptor.isActive() ? KeyPairState.ACTIVATED : KeyPairState.CREATED)
                .isDefaultPair(makeDefault)
                .privateKeyAlias(keyDescriptor.getPrivateKeyAlias())
                .privateKeyManaged(newKey.privateKeyStored())
                .serializedPublicKey(newKey.publicKeySerialized())
                .timestamp(clock.millis())
                .participantContextId(newKey.participantContextId())
                .keyContext(keyDescriptor.getType())
                .build();

        StoreResult<Void> createResult;
        ServiceResult<Void> defaultResult = success();
        try {
            createResult = keyPairResourceStore.create(keyPair);
            if (createResult.succeeded() && makeDefault) {
                defaultResult = keyPairConstraints.clearOtherDefaults(keyPair);
            }
        } catch (RuntimeException e) {
            discardPrivateKey(newKey);
            throw e;
        }
        if (createResult.failed()) {
            discardPrivateKey(newKey);
            return ServiceResult.fromFailure(createResult);
        }
        if (defaultResult.failed()) {
            discardPrivateKey(newKey);
            throw new RollbackException(defaultResult);
        }
        return success(keyPair);
    }

    private void announceAdded(KeyPairResource keyPair) {
        observable.invokeForEach(l -> {
            l.added(keyPair, keyPair.getKeyContext());
            // downstream services only take up an active key pair, e.g. into the DID document, once it is announced as activated
            if (keyPair.getState() == KeyPairState.ACTIVATED.code()) {
                l.activated(keyPair, keyPair.getKeyContext());
            }
        });
    }

    private boolean wasTakenOutOfUse(KeyPairResource keyPair) {
        return keyPair.getState() == KeyPairState.ROTATED.code() || keyPair.getState() == KeyPairState.REVOKED.code();
    }

    /**
     * Deletes the private key of a key pair that is not added after all.
     */
    private void discardPrivateKey(NewKey newKey) {
        if (newKey.privateKeyStored()) {
            discardPrivateKey(newKey.participantContextId(), newKey.descriptor().getPrivateKeyAlias());
        }
    }

    private void discardPrivateKey(String participantContextId, String alias) {
        vault.deleteSecret(participantContextId, alias)
                .onFailure(f -> monitor.warning("Failed to delete the private key '%s' of a key pair that was not added, it must be deleted manually: %s"
                        .formatted(alias, f.getFailureDetail())));
    }

    /**
     * Deletes the private key of a key pair that was taken out of use. This happens once the transaction is completed, so
     * a failure leaves the private key in the vault, where it is never used again.
     */
    private void deletePrivateKey(KeyPairResource keyPair) {
        vault.deleteSecret(keyPair.getParticipantContextId(), keyPair.getPrivateKeyAlias())
                .onFailure(f -> monitor.warning("Failed to delete the private key '%s' of key pair '%s', it must be deleted manually: %s"
                        .formatted(keyPair.getPrivateKeyAlias(), keyPair.getId(), f.getFailureDetail())));
    }

    /**
     * Emits the event that a key pair was rotated or revoked, along with the descriptor of the new key pair that is added, if any.
     */
    @FunctionalInterface
    private interface Announcement {
        void announce(KeyPairEventListener listener, KeyPairResource oldKey, @Nullable KeyDescriptor newKeyDescriptor);
    }

    /**
     * The key material of a key pair that is about to be added, before it is stored.
     *
     * @param privateJwk the private key of a key pair that is generated here, or null if only its public key is supplied
     */
    private record KeyMaterial(String publicKeySerialized, @Nullable JWK privateJwk) {
    }

    /**
     * The key material of a key pair that is about to be added.
     *
     * @param privateKeyStored whether its private key was stored in the vault here, and must be deleted again if the key pair is not added
     */
    private record NewKey(String participantContextId, KeyDescriptor descriptor, String publicKeySerialized, boolean privateKeyStored) {
    }

    /**
     * A key pair that was taken out of use.
     *
     * @param deletePrivateKey whether its private key is still in the vault
     */
    private record Replacement(KeyPairResource oldKey, boolean deletePrivateKey) {
    }

    /**
     * Rolls back a change of key pairs that could not be written completely, and carries its failure out of the transaction.
     */
    private static class RollbackException extends EdcException {
        private final ServiceResult<Void> failure;

        RollbackException(ServiceResult<Void> failure) {
            super(failure.getFailureDetail());
            this.failure = failure;
        }

        <T> ServiceResult<T> failure() {
            return failure.mapFailure();
        }
    }
}
