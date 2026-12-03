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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;

class KeyIdValidatorTest {

    private static final String DID = "did:web:localhost%3A8080:participant";
    private final KeyIdValidator validator = new KeyIdValidator(DID);

    @ParameterizedTest
    @ValueSource(strings = { "#key-1", "#1", "#key_1.a~b", "#keys/2026?v=1", "#key%201", "#8f2c1a1e-5f0c-4f0e-9a51-6f0d6c0f4e11" })
    void validate_didUrlOfParticipant(String fragment) {
        assertThat(validator.validate(DID + fragment)).isSucceeded();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
            "",
            "key-1",
            "#key-1",
            "did:web:localhost%3A8080:participant",
            "did:web:localhost%3A8080:participant#",
            "did:web:localhost%3A8080:participant#key 1",
            "did:web:localhost%3A8080:participant#key#1",
            "did:web:localhost%3A8080:participant#key%1",
            "did:web:localhost%3A8080:participant/path#key-1",
            "did:web:localhost%3A8080:participant?service=x#key-1",
            "did:web:localhost%3a8080:participant#key-1",
            "did:web:localhost:8080:participant#key-1",
            "did:web:localhost%3A8080:participant2#key-1",
            "did:web:localhost%3A8080:other#key-1",
            " did:web:localhost%3A8080:participant#key-1"
    })
    void validate_notDidUrlOfParticipant(String keyId) {
        assertThat(validator.validate(keyId)).isFailed().detail().contains(DID + "#<fragment>");
    }

    @Test
    void validate_didIsComparedLiterally() {
        assertThat(new KeyIdValidator("did:example:123").validate("did:example:1234#key-1")).isFailed();
        assertThat(new KeyIdValidator("did:example:123").validate("DID:example:123#key-1")).isFailed();
    }
}
