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

package org.eclipse.edc.identityhub.did;

import org.eclipse.edc.iam.did.spi.document.Service;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;

class ServiceEndpointValidatorTest {

    private final ServiceEndpointValidator validator = new ServiceEndpointValidator();

    @ParameterizedTest
    @ValueSource(strings = { "did:web:example.com:participant#credentialservice", "https://example.com/services/1", "urn:uuid:8f2c1a1e-5f0c-4f0e-9a51-6f0d6c0f4e11" })
    void validate(String id) {
        assertThat(validator.validate(new Service(id, "CredentialService", "https://example.com/cs"))).isSucceeded();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", " ", "not a uri", "credentialservice", "#credentialservice", "/services/1" })
    void validate_whenIdIsNotUri(String id) {
        assertThat(validator.validate(new Service(id, "CredentialService", "https://example.com/cs"))).isFailed()
                .detail().contains("must be a URI");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", " " })
    void validate_whenTypeIsMissing(String type) {
        assertThat(validator.validate(new Service("did:web:example.com#cs", type, "https://example.com/cs"))).isFailed()
                .detail().contains("must have a type");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "", " " })
    void validate_whenServiceEndpointIsMissing(String serviceEndpoint) {
        assertThat(validator.validate(new Service("did:web:example.com#cs", "CredentialService", serviceEndpoint))).isFailed()
                .detail().contains("must have a serviceEndpoint");
    }

    @Test
    void validate_whenNull() {
        assertThat(validator.validate((Service) null)).isFailed();
    }

    @Test
    void validateAll() {
        assertThat(validator.validate(List.of())).isSucceeded();
        assertThat(validator.validate(List.of(
                new Service("did:web:example.com#cs", "CredentialService", "https://example.com/cs"),
                new Service("did:web:example.com#dsp", "ProtocolEndpoint", "https://example.com/dsp")))).isSucceeded();
    }

    @Test
    void validateAll_whenIdIsUsedTwice() {
        assertThat(validator.validate(List.of(
                new Service("did:web:example.com#cs", "CredentialService", "https://example.com/cs"),
                new Service("did:web:example.com#cs", "CredentialService", "https://example.org/other")))).isFailed()
                .detail().contains("more than one service endpoint");
    }

    @Test
    void validateAll_whenOneIsInvalid() {
        assertThat(validator.validate(List.of(
                new Service("did:web:example.com#cs", "CredentialService", "https://example.com/cs"),
                new Service("did:web:example.com#dsp", "", "https://example.com/dsp")))).isFailed()
                .detail().contains("must have a type");
    }
}
