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

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import org.eclipse.edc.api.auth.spi.RequiredScope;
import org.eclipse.edc.identityhub.api.Versions;
import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerProfiles;
import org.eclipse.edc.identityhub.protocols.dcp.spi.DcpProfileRegistry;
import org.eclipse.edc.issuerservice.api.admin.credentialdefinition.v1.unstable.model.DcpProfileDto;

import java.util.List;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;

/**
 * Serves the {@link DcpProfilesAdminApi} under {@code /v1/dcp-profiles}, which requires the
 * {@code issuer-admin-api:read} scope. The profiles belong to the runtime, not to a participant
 * context.
 */
@Produces(APPLICATION_JSON)
@Path(Versions.STABLE + "/dcp-profiles")
public class DcpProfilesAdminApiController implements DcpProfilesAdminApi {

    private final DcpProfileRegistry profileRegistry;
    private final DcpIssuerProfiles issuerProfiles;

    public DcpProfilesAdminApiController(DcpProfileRegistry profileRegistry, DcpIssuerProfiles issuerProfiles) {
        this.profileRegistry = profileRegistry;
        this.issuerProfiles = issuerProfiles;
    }

    @GET
    @RequiredScope("issuer-admin-api:read")
    @Override
    public List<DcpProfileDto> getDcpProfiles() {
        var supported = issuerProfiles.supported();
        return profileRegistry.getProfiles().stream()
                .map(profile -> new DcpProfileDto(profile.name(), profile.format().name(), profile.statusListType(), supported.contains(profile)))
                .toList();
    }
}
