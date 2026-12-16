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

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.OctetKeyPairGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import org.eclipse.edc.identityhub.keypairs.KeyPairGenerator;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class SuccessorKeyDescriptorFactoryTest {

    private static final String DID = "did:web:example.com";
    private final SuccessorKeyDescriptorFactory factory = new SuccessorKeyDescriptorFactory();

    @Test
    void create_withoutRequest_shouldUseDefaults() {
        var oldKey = createOldKey(null);

        var successor = factory.create(oldKey, null);

        assertThat(successor.getKeyId()).startsWith(DID + "#").isNotEqualTo(oldKey.getKeyId());
        assertThat(successor.getPrivateKeyAlias()).startsWith("participant-id-").isNotEqualTo(oldKey.getPrivateKeyAlias());
        assertThat(successor.getType()).isEqualTo("JsonWebKey");
        assertThat(successor.getUsage()).containsExactly(KeyPairUsage.TOKEN_SIGNING);
        assertThat(successor.isActive()).isTrue();
        assertThat(successor.getResourceId()).isNotEqualTo(oldKey.getId());
    }

    @Test
    void create_withoutRequest_shouldBeUnique() {
        var first = factory.create(createOldKey(null), null);
        var second = factory.create(createOldKey(null), null);

        assertThat(first.getKeyId()).isNotEqualTo(second.getKeyId());
        assertThat(first.getPrivateKeyAlias()).isNotEqualTo(second.getPrivateKeyAlias());
    }

    @Test
    void create_shouldKeepRequestedValues() {
        var requested = KeyDescriptor.Builder.newInstance()
                .resourceId("resource-id")
                .keyId(DID + "#new-key")
                .privateKeyAlias("new-alias")
                .keyGeneratorParams(Map.of("algorithm", "EdDSA"))
                .type("JsonWebKey2020")
                .usage(Set.of(KeyPairUsage.CREDENTIAL_SIGNING))
                .active(false)
                .build();

        assertThat(factory.create(createOldKey(null), requested)).usingRecursiveComparison().isEqualTo(requested);
    }

    @Test
    void create_whenPublicKeyGiven_shouldNotGenerateAliasOrKey() {
        var requested = KeyDescriptor.Builder.newInstance().publicKeyPem("pem").build();

        var successor = factory.create(createOldKey(null), requested);

        // the private key must exist in the vault, so only the client knows its alias
        assertThat(successor.getPrivateKeyAlias()).isNull();
        assertThat(successor.getKeyGeneratorParams()).isNull();
        assertThat(successor.getPublicKeyPem()).isEqualTo("pem");
        assertThat(successor.getKeyId()).startsWith(DID + "#");
    }

    @ParameterizedTest
    @MethodSource("publicKeys")
    void create_shouldGenerateKeyLikeOldKey(JWK publicKey, Map<String, Object> expected) {
        var params = factory.create(createOldKey(publicKey.toJSONString()), null).getKeyGeneratorParams();

        assertThat(params).isEqualTo(expected);
        assertThat(KeyPairGenerator.generateKeyPair(params).succeeded()).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"-----BEGIN PUBLIC KEY-----", "{\"kty\":\"oct\",\"k\":\"Zm9v\"}"})
    void create_whenOldKeyNotSupported_shouldFallBackToP256(String publicKey) {
        assertThat(factory.create(createOldKey(publicKey), null).getKeyGeneratorParams()).isEqualTo(Map.of("algorithm", "EC", "curve", "secp256r1"));
    }

    private static Stream<Arguments> publicKeys() throws JOSEException {
        return Stream.of(
                Arguments.of(new ECKeyGenerator(Curve.P_256).generate().toPublicJWK(), Map.of("algorithm", "EC", "curve", "secp256r1")),
                Arguments.of(new ECKeyGenerator(Curve.P_384).generate().toPublicJWK(), Map.of("algorithm", "EC", "curve", "secp384r1")),
                Arguments.of(new OctetKeyPairGenerator(Curve.Ed25519).generate().toPublicJWK(), Map.of("algorithm", "EDDSA", "curve", "Ed25519")),
                Arguments.of(new RSAKeyGenerator(3072).generate().toPublicJWK(), Map.of("algorithm", "RSA", "length", 3072)));
    }

    private KeyPairResource createOldKey(String publicKey) {
        return KeyPairResource.Builder.newTokenSigning()
                .id("old-id")
                .participantContextId("participant-id")
                .keyId(DID + "#old-key")
                .privateKeyAlias("old-alias")
                .keyContext("JsonWebKey")
                .serializedPublicKey(publicKey)
                .build();
    }
}
