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

package org.eclipse.edc.issuerservice.api.admin.credentialdefinition.v1.unstable;

import org.eclipse.edc.identityhub.api.Versions;
import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerProfiles;
import org.eclipse.edc.identityhub.protocols.dcp.spi.DcpProfileRegistry;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.DcpProfile;
import org.eclipse.edc.issuerservice.api.admin.credentialdefinition.v1.unstable.model.DcpProfileDto;
import org.eclipse.edc.junit.annotations.ComponentTest;
import org.eclipse.edc.web.jersey.testfixtures.RestControllerTestBase;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat.VC1_0_JWT;
import static org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat.VC2_0_JOSE;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ComponentTest
class DcpProfilesAdminApiControllerTest extends RestControllerTestBase {

    private static final DcpProfile VC20 = new DcpProfile("vc20-bssl/jwt", VC2_0_JOSE, "BitstringStatusListEntry");
    private static final DcpProfile VC11 = new DcpProfile("vc11-sl2021/jwt", VC1_0_JWT, "StatusList2021Entry");

    private final DcpProfileRegistry profileRegistry = mock();
    private final DcpIssuerProfiles issuerProfiles = mock();

    @Test
    void getDcpProfiles_shouldListRegisteredProfilesAndWhetherTheyAreEnabled() {
        when(profileRegistry.getProfiles()).thenReturn(List.of(VC20, VC11));
        when(issuerProfiles.supported()).thenReturn(List.of(VC11));

        var profiles = given()
                .baseUri("http://localhost:" + port + Versions.STABLE + "/dcp-profiles")
                .get()
                .then()
                .log().ifValidationFails()
                .statusCode(200)
                .extract().body().as(DcpProfileDto[].class);

        assertThat(profiles).containsExactly(
                new DcpProfileDto("vc20-bssl/jwt", "VC2_0_JOSE", "BitstringStatusListEntry", false),
                new DcpProfileDto("vc11-sl2021/jwt", "VC1_0_JWT", "StatusList2021Entry", true));
    }

    @Override
    protected Object controller() {
        return new DcpProfilesAdminApiController(profileRegistry, issuerProfiles);
    }
}
