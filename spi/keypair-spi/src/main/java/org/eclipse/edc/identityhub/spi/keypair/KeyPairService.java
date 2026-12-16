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

package org.eclipse.edc.identityhub.spi.keypair;

import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.spi.security.Vault;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;

/**
 * Manages the {@link KeyPairResource}s of participant contexts and the key material behind them: adds, activates,
 * rotates and revokes key pairs and looks up the one to sign with.
 */
public interface KeyPairService {

    /**
     * Adds a new key pair to a participant and optionally makes it the default key pair. (Database) IDs are assigned automatically, by default using a GUID.
     * <p>
     * An inactive key pair can only be added if, for each of its usages, the participant has another active key pair. The
     * default key pair must be active, and replaces the participant's other default key pairs that share a usage with it.
     *
     * @param participantContextId The participant context ID to which the new key pair is supposed to belong.
     * @param keyDescriptor        Contains either the new key in serialized form, or instructions how to generate it.
     * @param makeDefault          Whether this new key is supposed to be the default key for the participant.
     * @return a failure if the new key could not get created, success otherwise
     */
    ServiceResult<Void> addKeyPair(String participantContextId, KeyDescriptor keyDescriptor, boolean makeDefault);

    /**
     * Deletes the key material that {@link #addKeyPair(String, KeyDescriptor, boolean)} generated for a key pair that is not
     * added after all, because the transaction it was added in is rolled back, e.g. when the creation of its participant
     * context fails. The key material is not part of that transaction, and would otherwise prevent adding the key pair again.
     * Key material that was imported is left untouched. Failures are logged, not returned.
     * <p>
     * Must only be called for a key pair that was added successfully, otherwise the key material may belong to another key pair.
     *
     * @param participantContextId The participant context ID the key pair was added to.
     * @param keyDescriptor        The key descriptor the key pair was added with.
     */
    default void discardKeyMaterial(String participantContextId, KeyDescriptor keyDescriptor) {
    }

    /**
     * Phases out an old key, and creates a new one if one is specified. The old key pair's private key gets deleted from the vault, so it cannot be used
     * to sign/encrypt anymore, but the public key stays in the DID document.
     * <ul>
     * <li>If a new key is specified, it'll get added to the DID document.</li>
     * <li>If the old key pair was the default pair, and the new key pair is active, it will become the default as well.</li>
     * <li>If a new key is specified, it must have the same usages as the old key pair, and must be active unless other active key pairs cover them.</li>
     * <li>If no new key is specified, no error is returned, but the participant may be without active keys.</li>
     * <li>A key pair that was rotated or revoked before cannot be rotated.</li>
     * </ul>
     *
     * @param oldId      the (database) ID of the key that is supposed to be rotated out.
     * @param newKeySpec the new key, or instructions how to generate it. No new key is created if it is null, or if neither a public key nor
     *                   {@link KeyDescriptor#getKeyGeneratorParams()} are specified, unless the implementation cannot do without. What else is missing
     *                   is taken from the old key pair, or generated.
     * @param duration   Specifies the time (in millis) how long the old key should stay in rotation before getting expunged.
     * @return success if rotated, a failure indicated the problem otherwise.
     */
    ServiceResult<Void> rotateKeyPair(String oldId, @Nullable KeyDescriptor newKeySpec, long duration);

    /**
     * Immediately deactivates a key pair and bars it from further use by deleting the private key from the {@link Vault} and removing the public key from
     * the DID document.
     * <ul>
     * <li>If a new key is specified, it'll get added to the DID document.</li>
     * <li>If the old key pair was the default pair, and the new key pair is active, it will become the default as well.</li>
     * <li>If a new key is specified, it must have the same usages as the old key pair, and must be active unless other active key pairs cover them.</li>
     * <li>If no new key pair is specified, there may not be a default key pair after the rotation.</li>
     * <li>If the revoked key is the last active one, and no new key pair is specified, no error is returned, but the participant may be without active keys.</li>
     * <li>If the key pair is revoked already, nothing happens, and no new key is added.</li>
     * </ul>
     *
     * @param id         The database ID of the key to be revoked.
     * @param newKeySpec the new key, or instructions how to generate it. No new key is created if it is null, or if neither a public key nor
     *                   {@link KeyDescriptor#getKeyGeneratorParams()} are specified, unless the implementation cannot do without. What else is missing
     *                   is taken from the old key pair, or generated.
     * @return success if rotated, a failure indicated the problem otherwise.
     */
    ServiceResult<Void> revokeKey(String id, @Nullable KeyDescriptor newKeySpec);

    /**
     * Finds all key pairs that match the given query.
     */
    ServiceResult<Collection<KeyPairResource>> query(QuerySpec querySpec);

    /**
     * Sets a key pair to the {@link KeyPairState#ACTIVATED} state.
     *
     * @param keyPairResourceId The ID of the {@link KeyPairResource}
     * @return return a failure if the key pair resource is not in either {@link KeyPairState#CREATED} or {@link KeyPairState#ACTIVATED}
     */
    ServiceResult<Void> activate(String keyPairResourceId);

    /**
     * Moves an active key pair back to the {@link KeyPairState#CREATED} state and clears its default flag. Its private key is
     * kept, so that it can be activated again. Does nothing if the key pair is in the {@link KeyPairState#CREATED} state.
     *
     * @param keyPairResourceId The ID of the {@link KeyPairResource}
     * @return a failure if the key pair was rotated or revoked, or if it is the participant's last active key pair for one of its usages
     */
    ServiceResult<Void> deactivate(String keyPairResourceId);

    /**
     * Returns the {@link KeyPairResource} that fulfills the following properties:
     * <ul>
     *     <li>usage is equal to specified {@link KeyPairUsage}</li>
     *     <li>is in state {@link KeyPairState#ACTIVATED}</li>
     *     <li>is not revoked</li>
     * </ul>
     * <p>
     * <p>
     * If only a single key pair fulfills the above properties, it will be returned, but if multiple key pairs fulfill
     * the above properties, the one with the {@link KeyPairResource#isDefaultPair()} flag set to {@code true} will be returned.
     * If none or several have that flag set, the one that was added last, according to its {@link KeyPairResource#getTimestamp()}, will be returned.
     *
     * @param participantContextId The ID of the participant context.
     * @param usage                The {@link KeyPairUsage} for which the key pair is requested.
     * @return The key pair to use for the given usage, or a failure if no key pair fulfills the above properties.
     */
    ServiceResult<KeyPairResource> getActiveKeyPairForUsage(String participantContextId, KeyPairUsage usage);
}
