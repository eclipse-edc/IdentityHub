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

package org.eclipse.edc.identityhub.protocols.dcp.issuer;

import org.eclipse.edc.identityhub.protocols.dcp.spi.DcpProfileRegistry;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.DcpProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat.VC1_0_JWT;
import static org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat.VC2_0_JOSE;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DcpIssuerProfilesImplTest {

    private static final DcpProfile VC20 = new DcpProfile("vc20-bssl/jwt", VC2_0_JOSE, "BitstringStatusListEntry");
    private static final DcpProfile VC11 = new DcpProfile("vc11-sl2021/jwt", VC1_0_JWT, "StatusList2021Entry");
    private static final DcpProfile UNHANDLED = new DcpProfile("vc99-unhandled/jwt", VC2_0_JOSE, "UnknownEntry");

    private final DcpProfileRegistry profileRegistry = mock();

    @BeforeEach
    void setUp() {
        when(profileRegistry.getProfiles()).thenReturn(List.of(VC20, VC11, UNHANDLED));
        when(profileRegistry.getProfile(VC20.name())).thenReturn(VC20);
        when(profileRegistry.getProfile(VC11.name())).thenReturn(VC11);
        when(profileRegistry.getProfile(UNHANDLED.name())).thenReturn(UNHANDLED);
    }

    @Test
    void supported_whenNotConfigured_shouldBeAllRegisteredProfilesThatCanBeHandled() {
        var profiles = new DcpIssuerProfilesImpl(profileRegistry, List.of(), profile -> profile != UNHANDLED);

        assertThat(profiles.supported()).containsExactly(VC20, VC11);
    }

    @Test
    void supported_whenConfigured_shouldBeConfiguredProfiles() {
        var profiles = new DcpIssuerProfilesImpl(profileRegistry, List.of(VC11.name()), profile -> true);

        assertThat(profiles.supported()).containsExactly(VC11);
    }

    @Test
    void resolve_shouldReturnSupportedProfile() {
        var profiles = new DcpIssuerProfilesImpl(profileRegistry, List.of(), profile -> profile != UNHANDLED);

        assertThat(profiles.resolve(VC11.name())).isSucceeded().isEqualTo(VC11);
    }

    @Test
    void resolve_whenProfileNotRegistered_shouldFail() {
        var profiles = new DcpIssuerProfilesImpl(profileRegistry, List.of(), profile -> true);

        assertThat(profiles.resolve("vc99-unknown/jwt")).isFailed().detail().contains("'vc99-unknown/jwt'").contains("not registered");
    }

    @Test
    void resolve_whenProfileNotSupported_shouldFail() {
        var profiles = new DcpIssuerProfilesImpl(profileRegistry, List.of(VC20.name()), profile -> true);

        assertThat(profiles.resolve(VC11.name())).isFailed().detail().contains("'vc11-sl2021/jwt'").contains("not supported");
    }

    @Test
    void resolve_whenProfileCannotBeHandled_shouldFail() {
        var profiles = new DcpIssuerProfilesImpl(profileRegistry, List.of(), profile -> profile != UNHANDLED);

        assertThat(profiles.resolve(UNHANDLED.name())).isFailed().detail().contains("not supported");
    }

    @Test
    void resolve_withoutName_whenOneProfileSupported_shouldReturnIt() {
        var profiles = new DcpIssuerProfilesImpl(profileRegistry, List.of(VC20.name()), profile -> true);

        assertThat(profiles.resolve(null)).isSucceeded().isEqualTo(VC20);
    }

    @Test
    void resolve_withoutName_whenSeveralProfilesSupported_shouldFail() {
        var profiles = new DcpIssuerProfilesImpl(profileRegistry, List.of(), profile -> profile != UNHANDLED);

        assertThat(profiles.resolve(null)).isFailed().detail().contains("vc20-bssl/jwt").contains("vc11-sl2021/jwt");
    }
}
