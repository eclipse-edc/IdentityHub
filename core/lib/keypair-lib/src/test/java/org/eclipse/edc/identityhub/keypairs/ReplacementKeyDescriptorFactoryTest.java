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
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ReplacementKeyDescriptorFactoryTest {

    private static final String DID = "did:web:example.com";
    private final ReplacementKeyDescriptorFactory factory = new ReplacementKeyDescriptorFactory();

    @Test
    void create_withGeneratorParams_shouldCompleteDescriptor() {
        var oldKey = createOldKey();
        Map<String, Object> params = Map.of("algorithm", "EC");

        var newKey = factory.create(oldKey, KeyDescriptor.Builder.newInstance().keyGeneratorParams(params).build());

        assertThat(newKey.getKeyId()).startsWith(DID + "#").isNotEqualTo(oldKey.getKeyId());
        assertThat(newKey.getPrivateKeyAlias()).isNotBlank().isNotEqualTo(oldKey.getPrivateKeyAlias());
        assertThat(newKey.getKeyGeneratorParams()).isEqualTo(params);
        assertThat(newKey.getType()).isEqualTo("JsonWebKey");
        assertThat(newKey.getUsage()).containsExactly(KeyPairUsage.TOKEN_SIGNING);
        assertThat(newKey.isActive()).isTrue();
    }

    @Test
    void create_shouldGenerateUniqueValues() {
        var requested = KeyDescriptor.Builder.newInstance().keyGeneratorParams(Map.of()).build();
        var first = factory.create(createOldKey(), requested);
        var second = factory.create(createOldKey(), requested);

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

        assertThat(factory.create(createOldKey(), requested)).usingRecursiveComparison().isEqualTo(requested);
    }

    @Test
    void create_whenPublicKeyGiven_shouldNotGenerateAlias() {
        var requested = KeyDescriptor.Builder.newInstance().publicKeyPem("pem").build();

        var newKey = factory.create(createOldKey(), requested);

        // the private key must exist in the vault, so only the client knows its alias
        assertThat(newKey.getPrivateKeyAlias()).isNull();
        assertThat(newKey.getKeyGeneratorParams()).isNull();
        assertThat(newKey.getPublicKeyPem()).isEqualTo("pem");
        assertThat(newKey.getKeyId()).startsWith(DID + "#");
    }

    private KeyPairResource createOldKey() {
        return KeyPairResource.Builder.newTokenSigning()
                .id("old-id")
                .participantContextId("participant-id")
                .keyId(DID + "#old-key")
                .privateKeyAlias("old-alias")
                .keyContext("JsonWebKey")
                .build();
    }
}
