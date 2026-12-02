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

package org.eclipse.edc.issuerservice.publisher;

import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialSubject;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.Issuer;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LocalCredentialPublisherTest {

    private final LocalCredentialPublisher publisher = new LocalCredentialPublisher("https://issuer.example.com/statuslist");

    @Test
    void publicUrl() {
        assertThat(publisher.publicUrl("status-list-id")).isEqualTo("https://issuer.example.com/statuslist/status-list-id");
    }

    @Test
    void publish_shouldPublishAtUrlThatIdentifiesIt() {
        var url = publisher.publicUrl("status-list-id");

        assertThat(publisher.publish(statusList(url))).isSucceeded().isEqualTo(url);
    }

    @Test
    void publicUrl_withSupplier() {
        var publisher = new LocalCredentialPublisher(() -> "https://issuer.example.com/statuslist");

        assertThat(publisher.publicUrl("status-list-id")).isEqualTo("https://issuer.example.com/statuslist/status-list-id");
    }

    @Test
    void constructor_shouldNotResolveBaseUrl() {
        Supplier<String> baseUrl = mock();

        new LocalCredentialPublisher(baseUrl);

        verifyNoInteractions(baseUrl);
    }

    @Test
    void publicUrl_shouldResolveBaseUrlOnEachCall() {
        Supplier<String> baseUrl = mock();
        when(baseUrl.get()).thenReturn("https://first.example.com/statuslist", "https://second.example.com/statuslist");
        var publisher = new LocalCredentialPublisher(baseUrl);

        assertThat(publisher.publicUrl("status-list-id")).isEqualTo("https://first.example.com/statuslist/status-list-id");
        assertThat(publisher.publicUrl("status-list-id")).isEqualTo("https://second.example.com/statuslist/status-list-id");
    }

    @Test
    void publicUrl_whenBaseUrlCannotBeResolved_shouldThrow() {
        var publisher = new LocalCredentialPublisher(() -> {
            throw new IllegalStateException("host name not known yet");
        });

        assertThatThrownBy(() -> publisher.publicUrl("status-list-id"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("host name not known yet");
    }

    private VerifiableCredentialResource statusList(String credentialId) {
        var credential = VerifiableCredential.Builder.newInstance()
                .id(credentialId)
                .type("BitstringStatusListCredential")
                .credentialSubject(new CredentialSubject())
                .issuer(new Issuer("did:web:issuer"))
                .issuanceDate(Instant.now())
                .build();
        return VerifiableCredentialResource.Builder.newStatusList()
                .issuerId("did:web:issuer")
                .holderId("did:web:issuer")
                .credential(new VerifiableCredentialContainer("raw-token", CredentialFormat.VC2_0_JOSE, credential))
                .build();
    }
}
