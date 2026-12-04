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

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.eclipse.edc.issuerservice.api.admin.credentialdefinition.v1.unstable.model.DcpProfileDto;
import org.eclipse.edc.web.spi.ApiErrorDetail;

import java.util.List;

/**
 * Admin API of the IssuerService for the DCP profiles of the runtime.
 */
@OpenAPIDefinition(info = @Info(description = "This API is used to list the DCP profiles of an Issuer Service", title = "Issuer Service DCP Profiles Admin API", version = "1"))
@Tag(name = "Issuer Service DCP Profiles Admin API")
public interface DcpProfilesAdminApi {

    @Operation(description = "Lists the DCP profiles registered in the runtime, in registration order. A profile is 'enabled' if the issuer supports it, " +
            "i.e. credential definitions can use it.",
            operationId = "getDcpProfiles",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The DCP profiles.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = DcpProfileDto.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The request could not be completed, because the required scope is missing.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    List<DcpProfileDto> getDcpProfiles();
}
