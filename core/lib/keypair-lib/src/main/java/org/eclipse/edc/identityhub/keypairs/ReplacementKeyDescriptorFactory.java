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
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Completes the {@link KeyDescriptor} of the key pair that is added when another one is rotated or revoked: what is missing is taken from the
 * old key pair, or generated.
 */
public class ReplacementKeyDescriptorFactory {

    /**
     * Whether a new key pair is requested, i.e. whether its public key, or the parameters to generate it, are specified.
     */
    public boolean isNewKeyRequested(@Nullable KeyDescriptor requested) {
        return requested != null && (requested.getKeyGeneratorParams() != null || requested.getPublicKeyJwk() != null || requested.getPublicKeyPem() != null);
    }

    /**
     * Completes the key descriptor. The alias of an imported key is not generated, because its private key must
     * exist in the vault already.
     *
     * @param oldKey    the key pair that is rotated or revoked
     * @param requested the key descriptor specified by the client, which may be incomplete
     */
    public KeyDescriptor create(KeyPairResource oldKey, KeyDescriptor requested) {
        var fragment = UUID.randomUUID().toString();

        var keyId = requested.getKeyId();
        if (keyId == null) {
            keyId = oldKey.getKeyId().split("#", 2)[0] + "#" + fragment;
        }
        var privateKeyAlias = requested.getPrivateKeyAlias();
        if (privateKeyAlias == null && requested.getKeyGeneratorParams() != null) {
            privateKeyAlias = fragment;
        }

        return KeyDescriptor.Builder.newInstance()
                .resourceId(requested.getResourceId())
                .keyId(keyId)
                .privateKeyAlias(privateKeyAlias)
                .publicKeyJwk(requested.getPublicKeyJwk())
                .publicKeyPem(requested.getPublicKeyPem())
                .keyGeneratorParams(requested.getKeyGeneratorParams())
                .type(requested.isTypeSpecified() ? requested.getType() : oldKey.getKeyContext())
                .usage(requested.isUsageSpecified() ? requested.getUsage() : oldKey.getUsage())
                .active(requested.isActive())
                .build();
    }
}
