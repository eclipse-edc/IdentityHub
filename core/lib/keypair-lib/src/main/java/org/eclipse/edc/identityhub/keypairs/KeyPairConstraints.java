/*
 *  Copyright (c) 2026 Metaform Systems Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems Inc. - initial API and implementation
 *
 */

package org.eclipse.edc.identityhub.keypairs;

import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState;
import org.eclipse.edc.identityhub.spi.keypair.store.KeyPairResourceStore;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.participantcontext.spi.store.ParticipantContextStore;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.result.ServiceResult;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import static org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState.ACTIVATED;
import static org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState.REVOKED;
import static org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState.ROTATED;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;
import static org.eclipse.edc.spi.result.ServiceResult.success;

/**
 * Enforces the constraints that span all key pairs of a participant context: every usage needs an active key pair, and has
 * at most one default key pair. All methods must be called in the transaction that changes the key pairs, after
 * {@link #lock(String)}.
 */
public class KeyPairConstraints {
    private final KeyPairResourceStore keyPairResourceStore;
    private final ParticipantContextStore participantContextStore;

    public KeyPairConstraints(KeyPairResourceStore keyPairResourceStore, ParticipantContextStore participantContextStore) {
        this.keyPairResourceStore = keyPairResourceStore;
        this.participantContextStore = participantContextStore;
    }

    /**
     * Locks the participant context until the transaction completes, so that its key pairs are only changed by one
     * transaction at a time. The participant context is locked rather than the key pairs, because there may be none yet.
     */
    public ServiceResult<Void> lock(String participantContextId) {
        return ServiceResult.from(participantContextStore.findByIdForUpdate(participantContextId)).mapEmpty();
    }

    /**
     * Checks that a new key pair is active, or that other active key pairs cover its usages.
     */
    public ServiceResult<Void> checkCanAdd(String participantContextId, KeyDescriptor newKey) {
        return newKey.isActive() ? success() : checkCovered(participantContextId, newKey.getUsage(), null);
    }

    /**
     * Checks that the key pair was not rotated or revoked before.
     */
    public ServiceResult<Void> checkCanRotate(KeyPairResource keyPair) {
        var isOutOfUse = keyPair.getState() == ROTATED.code() || keyPair.getState() == REVOKED.code();
        return isOutOfUse ? ServiceResult.badRequest("Key pair '%s' was rotated or revoked before, and cannot be rotated again.".formatted(keyPair.getId())) : success();
    }

    /**
     * Checks that the new key pair has the same usages as the old key pair, and that it is active, or that other active key pairs
     * cover its usages once the old key pair is out of use.
     */
    public ServiceResult<Void> checkCanReplace(KeyPairResource oldKey, KeyDescriptor newKey) {
        return checkSameUsages(oldKey, newKey)
                .compose(v -> newKey.isActive() ? success() : checkCovered(oldKey.getParticipantContextId(), newKey.getUsage(), oldKey.getId()));
    }

    /**
     * Checks that the new key pair has the same usages as the old key pair.
     */
    public ServiceResult<Void> checkSameUsages(KeyPairResource oldKey, KeyDescriptor newKey) {
        return oldKey.getUsage().equals(newKey.getUsage()) ? success() : ServiceResult.badRequest("The new key pair must have the same usages as key pair '%s': %s, but has: %s."
                .formatted(oldKey.getId(), toString(oldKey.getUsage()), toString(newKey.getUsage())));
    }

    /**
     * Checks that other active key pairs cover the usages of a key pair that is about to be deactivated.
     */
    public ServiceResult<Void> checkCanDeactivate(KeyPairResource keyPair) {
        return checkCovered(keyPair.getParticipantContextId(), keyPair.getUsage(), keyPair.getId());
    }

    /**
     * Clears the default flag of all other key pairs that share a usage with the new default key pair. If this fails, some
     * of them may be updated already, so the transaction must be rolled back.
     */
    public ServiceResult<Void> clearOtherDefaults(KeyPairResource newDefault) {
        var keyPairs = findKeyPairs(newDefault.getParticipantContextId(), null);
        if (keyPairs.failed()) {
            return keyPairs.mapFailure();
        }
        for (var keyPair : keyPairs.getContent()) {
            if (keyPair.isDefaultPair() && !keyPair.getId().equals(newDefault.getId()) && keyPair.getUsage().stream().anyMatch(newDefault.getUsage()::contains)) {
                keyPair.clearDefaultPair();
                var result = keyPairResourceStore.update(keyPair);
                if (result.failed()) {
                    return ServiceResult.fromFailure(result);
                }
            }
        }
        return success();
    }

    private ServiceResult<Void> checkCovered(String participantContextId, Set<KeyPairUsage> usages, @Nullable String exceptKeyPairId) {
        var missing = EnumSet.noneOf(KeyPairUsage.class);
        missing.addAll(usages);

        return findKeyPairs(participantContextId, ACTIVATED)
                .compose(activeKeyPairs -> {
                    activeKeyPairs.stream()
                            .filter(keyPair -> !keyPair.getId().equals(exceptKeyPairId))
                            .forEach(keyPair -> missing.removeAll(keyPair.getUsage()));
                    return missing.isEmpty() ? success() : ServiceResult.badRequest("Participant context '%s' must have an active key pair for every usage, but would have none for: %s."
                            .formatted(participantContextId, toString(missing)));
                });
    }

    private String toString(Set<KeyPairUsage> usages) {
        return usages.stream().sorted().map(KeyPairUsage::toString).collect(Collectors.joining(", "));
    }

    private ServiceResult<Collection<KeyPairResource>> findKeyPairs(String participantContextId, @Nullable KeyPairState state) {
        var query = queryByParticipantContextId(participantContextId).limit(Integer.MAX_VALUE);
        if (state != null) {
            query.filter(new Criterion("state", "=", state.code()));
        }
        return ServiceResult.from(keyPairResourceStore.query(query.build()));
    }
}
