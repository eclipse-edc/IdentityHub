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

package org.eclipse.edc.identityhub.api.keypair.validation;

import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;

class ReplacementKeyDescriptorValidatorTest {
    private static final Map<String, Object> PUBLIC_JWK = Map.of("kty", "OKP", "crv", "Ed25519", "x", "11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo");
    private static final Map<String, Object> PRIVATE_JWK = Map.of("kty", "OKP", "crv", "Ed25519", "x", "11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo",
            "d", "nWGxne_9WmC6hEr0kuwsxERJxWl7MmkZcDusAxyuf2A");
    private final ReplacementKeyDescriptorValidator validator = new ReplacementKeyDescriptorValidator();

    @Test
    void validate_incompleteDescriptor_shouldSucceed() {
        assertThat(validator.validate(descriptor().build())).isSucceeded();
        assertThat(validator.validate(descriptor().keyGeneratorParams(Map.of()).build())).isSucceeded();
        assertThat(validator.validate(descriptor().publicKeyJwk(PUBLIC_JWK).privateKeyAlias("alias").build())).isSucceeded();
    }

    @ParameterizedTest
    @MethodSource("invalidDescriptors")
    void validate_invalidDescriptor_shouldFail(KeyDescriptor descriptor, String message) {
        assertThat(validator.validate(descriptor)).isFailed().detail().contains(message);
    }

    private static Stream<Arguments> invalidDescriptors() {
        return Stream.of(
                Arguments.of(descriptor().keyId(" ").build(), "keyId cannot be blank"),
                Arguments.of(descriptor().privateKeyAlias("").build(), "privateKeyAlias cannot be blank"),
                Arguments.of(descriptor().publicKeyPem("pem").build(), "privateKeyAlias must be specified"),
                Arguments.of(descriptor().publicKeyPem("pem").publicKeyJwk(PUBLIC_JWK).privateKeyAlias("alias").build(), "not both"),
                Arguments.of(descriptor().publicKeyPem("pem").keyGeneratorParams(Map.of()).privateKeyAlias("alias").build(), "not both"),
                Arguments.of(descriptor().publicKeyJwk(PRIVATE_JWK).privateKeyAlias("alias").build(), "private key material"),
                Arguments.of(descriptor().keyGeneratorParams(Map.of()).usage(Set.of()).build(), "usage cannot be empty"));
    }

    private static KeyDescriptor.Builder descriptor() {
        return KeyDescriptor.Builder.newInstance();
    }
}
