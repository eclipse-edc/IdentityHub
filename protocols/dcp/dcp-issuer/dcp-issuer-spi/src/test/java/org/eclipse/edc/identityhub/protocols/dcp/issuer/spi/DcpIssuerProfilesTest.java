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

package org.eclipse.edc.identityhub.protocols.dcp.issuer.spi;

import org.eclipse.edc.identityhub.protocols.dcp.spi.model.DcpProfile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat.VC1_0_JWT;
import static org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat.VC2_0_JOSE;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;

class DcpIssuerProfilesTest {

    private static final DcpProfile VC20 = new DcpProfile("vc20-bssl/jwt", VC2_0_JOSE, "BitstringStatusListEntry");
    private static final DcpProfile VC11 = new DcpProfile("vc11-sl2021/jwt", VC1_0_JWT, "StatusList2021Entry");

    @Test
    void resolve_shouldReturnSupportedProfile() {
        var profiles = new DcpIssuerProfiles(List.of(VC20, VC11));

        assertThat(profiles.resolve(VC11.name())).isSucceeded().isEqualTo(VC11);
    }

    @Test
    void resolve_whenProfileNotSupported_shouldFail() {
        var profiles = new DcpIssuerProfiles(List.of(VC20));

        assertThat(profiles.resolve(VC11.name())).isFailed().detail().contains("'vc11-sl2021/jwt'").contains("not supported");
    }

    @Test
    void resolve_withoutName_whenOneProfileSupported_shouldReturnIt() {
        var profiles = new DcpIssuerProfiles(List.of(VC20));

        assertThat(profiles.resolve(null)).isSucceeded().isEqualTo(VC20);
    }

    @Test
    void resolve_withoutName_whenSeveralProfilesSupported_shouldFail() {
        var profiles = new DcpIssuerProfiles(List.of(VC20, VC11));

        assertThat(profiles.resolve(null)).isFailed().detail().contains("vc20-bssl/jwt").contains("vc11-sl2021/jwt");
    }
}
