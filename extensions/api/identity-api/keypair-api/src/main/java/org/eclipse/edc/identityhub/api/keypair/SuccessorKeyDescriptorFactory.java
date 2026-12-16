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

package org.eclipse.edc.identityhub.api.keypair;

import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.OctetKeyPair;
import com.nimbusds.jose.jwk.RSAKey;
import org.eclipse.edc.identityhub.keypairs.KeyPairGenerator;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.jetbrains.annotations.Nullable;

import java.text.ParseException;
import java.util.Map;
import java.util.UUID;

/**
 * Creates the {@link KeyDescriptor} of the key pair that succeeds a rotated or revoked one. What the client does not specify
 * is derived from the old key pair, or generated.
 */
public class SuccessorKeyDescriptorFactory {
    private static final Map<String, Object> DEFAULT_GENERATOR_PARAMS = ecParams(Curve.P_256);

    private static Map<String, Object> ecParams(Curve curve) {
        return Map.of("algorithm", KeyPairGenerator.ALGORITHM_EC, "curve", curve.getStdName());
    }

    /**
     * Completes the key descriptor of a successor. The alias of an imported key is not generated, because its private key must
     * exist in the vault already.
     *
     * @param oldKey    the key pair that is rotated or revoked
     * @param requested the key descriptor specified by the client, which may be incomplete, or null
     */
    public KeyDescriptor create(KeyPairResource oldKey, @Nullable KeyDescriptor requested) {
        var descriptor = requested == null ? KeyDescriptor.Builder.newInstance().build() : requested;
        var isImported = descriptor.getPublicKeyJwk() != null || descriptor.getPublicKeyPem() != null;
        var fragment = UUID.randomUUID().toString();

        var keyId = descriptor.getKeyId();
        if (keyId == null) {
            keyId = oldKey.getKeyId().split("#", 2)[0] + "#" + fragment;
        }
        var privateKeyAlias = descriptor.getPrivateKeyAlias();
        if (privateKeyAlias == null && !isImported) {
            privateKeyAlias = oldKey.getParticipantContextId() + "-" + fragment;
        }
        var keyGeneratorParams = descriptor.getKeyGeneratorParams();
        if (keyGeneratorParams == null && !isImported) {
            keyGeneratorParams = keyGeneratorParams(oldKey.getSerializedPublicKey());
        }

        return KeyDescriptor.Builder.newInstance()
                .resourceId(descriptor.getResourceId())
                .keyId(keyId)
                .privateKeyAlias(privateKeyAlias)
                .publicKeyJwk(descriptor.getPublicKeyJwk())
                .publicKeyPem(descriptor.getPublicKeyPem())
                .keyGeneratorParams(keyGeneratorParams)
                .type(descriptor.isTypeSpecified() ? descriptor.getType() : oldKey.getKeyContext())
                .usage(descriptor.isUsageSpecified() ? descriptor.getUsage() : oldKey.getUsage())
                .active(descriptor.isActive())
                .build();
    }

    /**
     * Derives the parameters to generate a key of the same algorithm and curve or length. Falls back to EC with P-256 if the
     * public key is not a JWK, or if such a key cannot be generated.
     */
    private Map<String, Object> keyGeneratorParams(@Nullable String serializedPublicKey) {
        if (serializedPublicKey == null) {
            return DEFAULT_GENERATOR_PARAMS;
        }
        JWK jwk;
        try {
            jwk = JWK.parse(serializedPublicKey);
        } catch (ParseException e) {
            return DEFAULT_GENERATOR_PARAMS;
        }
        if (jwk instanceof ECKey ecKey && KeyPairGenerator.SUPPORTED_EC_CURVES.contains(ecKey.getCurve().getStdName())) {
            return ecParams(ecKey.getCurve());
        }
        if (jwk instanceof OctetKeyPair octetKeyPair && KeyPairGenerator.SUPPORTED_EDDSA_CURVES.contains(octetKeyPair.getCurve().getName().toLowerCase())) {
            return Map.of("algorithm", KeyPairGenerator.ALGORITHM_EDDSA, "curve", octetKeyPair.getCurve().getName());
        }
        if (jwk instanceof RSAKey rsaKey && KeyPairGenerator.SUPPORTED_RSA_LENGTHS.contains(rsaKey.size())) {
            return Map.of("algorithm", KeyPairGenerator.ALGORITHM_RSA, "length", rsaKey.size());
        }
        return DEFAULT_GENERATOR_PARAMS;
    }
}
