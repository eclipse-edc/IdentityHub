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

package org.eclipse.edc.identityhub.api.verifiablecredential.v1.unstable.model;

import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class KeyDescriptorTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void verify_serdes() throws JacksonException {
        var descriptor = KeyDescriptor.Builder.newInstance()
                .keyId("key-id")
                .privateKeyAlias("alias")
                .publicKeyJwk(Map.of("foo", "bar"))
                .publicKeyPem("pem formatted text")
                .keyGeneratorParams(Map.of("bar", "baz"))
                .build();

        var json = mapper.writeValueAsString(descriptor);
        assertThat(json).isNotNull();

        var deser = mapper.readValue(json, KeyDescriptor.class);
        // the defaults are serialized as well, so they count as specified afterwards
        assertThat(deser).usingRecursiveComparison().ignoringFields("typeSpecified", "usageSpecified").isEqualTo(descriptor);
    }

    @Test
    void shouldTellDefaultsFromSpecifiedValues() throws JacksonException {
        var defaults = mapper.readValue("{}", KeyDescriptor.class);
        assertThat(defaults.isTypeSpecified()).isFalse();
        assertThat(defaults.isUsageSpecified()).isFalse();
        assertThat(defaults.isActive()).isTrue();
        assertThat(defaults.getUsage()).containsExactlyInAnyOrder(KeyPairUsage.values());

        var specified = mapper.readValue("{\"type\": \"JsonWebKey2020\", \"usage\": [\"sign_token\"]}", KeyDescriptor.class);
        assertThat(specified.isTypeSpecified()).isTrue();
        assertThat(specified.isUsageSpecified()).isTrue();
    }
}