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

package org.eclipse.edc.identityhub.web;

import org.eclipse.edc.web.spi.exception.AuthenticationFailedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BearerTokenReaderTest {

    private final BearerTokenReader reader = new BearerTokenReader();

    @Test
    void read_shouldReturnToken() {
        assertThat(reader.read("Bearer abc.def.ghi")).isEqualTo("abc.def.ghi");
    }

    @Test
    void read_tokenContainsBearer_shouldReturnTokenUnchanged() {
        assertThat(reader.read("Bearer abcBearerdef.Bearer .ghi")).isEqualTo("abcBearerdef.Bearer .ghi");
    }

    @Test
    void read_headerMissing_shouldThrow() {
        assertThatThrownBy(() -> reader.read(null))
                .isInstanceOf(AuthenticationFailedException.class)
                .hasMessage("Authorization header missing");
    }

    @ParameterizedTest
    @ValueSource(strings = { "Bearerabc.def.ghi", "abc.def.ghi", "Basic abc", "bearer abc.def.ghi", " Bearer abc.def.ghi", "" })
    void read_noBearerPrefix_shouldThrow(String header) {
        assertThatThrownBy(() -> reader.read(header))
                .isInstanceOf(AuthenticationFailedException.class)
                .hasMessage("Invalid authorization header, must start with 'Bearer '");
    }
}
