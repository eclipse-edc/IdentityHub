/*
 *  Copyright (c) 2024 Metaform Systems, Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems, Inc. - initial API and implementation
 *
 */

package org.eclipse.edc.identityhub.api.verifiablecredentials.v1.unstable;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;
import org.eclipse.edc.identityhub.api.verifiablecredentials.v1.unstable.model.CredentialRequestDto;
import org.eclipse.edc.identityhub.api.verifiablecredentials.v1.unstable.model.HolderCredentialRequestDto;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialManifest;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.web.spi.ApiErrorDetail;

import java.util.Collection;
import java.util.Map;

/**
 * Identity API of IdentityHub for the verifiable credentials of a participant context, for requesting credentials from
 * an issuer and for defining scope discriminator mappings.
 */
@OpenAPIDefinition(info = @Info(description = "This is the Identity API for manipulating VerifiableCredentials", title = "VerifiableCredentials Identity API", version = "1"))
@Tag(name = "Verifiable Credentials")
public interface VerifiableCredentialsApi {

    String PARTICIPANT_CONTEXT_ID_MISMATCH = "participantContextId in the request body must match the participantContextId in the path";


    @Operation(description = "Finds a VerifiableCredential by ID.",
            operationId = "getCredential",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The VerifiableCredential.",
                            content = @Content(schema = @Schema(implementation = VerifiableCredentialResource.class))),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "A VerifiableCredential with the given ID does not exist.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    VerifiableCredentialResource getCredential(String participantContextId, String id, SecurityContext securityContext);

    @Operation(description = "Adds a new VerifiableCredential into the system. The participantContextId in the request body must match the one in the path.",
            operationId = "addCredential",
            requestBody = @RequestBody(content = @Content(schema = @Schema(implementation = VerifiableCredentialManifest.class))),
            responses = {
                    @ApiResponse(responseCode = "204", description = "The VerifiableCredential was successfully created."),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "409", description = "Could not create VerifiableCredential, because a VerifiableCredential with that ID already exists",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    void addCredential(String participantContextId, VerifiableCredentialManifest manifest, SecurityContext securityContext);

    @Operation(description = "Update an existing VerifiableCredential. The participantContextId in the request body must match the one in the path.",
            operationId = "updateCredential",
            requestBody = @RequestBody(content = @Content(schema = @Schema(implementation = VerifiableCredentialManifest.class))),
            responses = {
                    @ApiResponse(responseCode = "204", description = "The VerifiableCredential was updated successfully."),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "VerifiableCredential could not be updated because it does not exist.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    void updateCredential(String participantContextId, VerifiableCredentialManifest manifest, SecurityContext securityContext);


    @Operation(description = "Query VerifiableCredentials by type, one page at a time, ordered by ID.",
            operationId = "queryCredentialsByType",
            parameters = {
                    @Parameter(name = "type", description = "Credential type. If omitted, credentials of all types are returned."),
                    @Parameter(name = "offset", description = "The number of credentials to skip. Defaults to 0."),
                    @Parameter(name = "limit", description = "The maximum number of credentials to return. Defaults to 50, a limit above 1000 is reduced to 1000.")
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The list of VerifiableCredentials.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = VerifiableCredentialResource.class)))),
                    @ApiResponse(responseCode = "403", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "400", description = "The query was malformed or was not understood by the server.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
            }
    )
    Collection<VerifiableCredentialResource> queryCredentialsByType(String participantContextId, String type, int offset, int limit, SecurityContext securityContext);

    @Operation(description = "Delete a VerifiableCredential.",
            operationId = "deleteCredential",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The VerifiableCredential was deleted successfully", content = { @Content(schema = @Schema(implementation = String.class)) }),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "A VerifiableCredential with the given ID does not exist.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    void deleteCredential(String participantContextId, String id, SecurityContext securityContext);

    @Operation(description = "Triggers a credential request that is send to the issuer via the DCP protocol.",
            operationId = "requestCredential",
            requestBody = @RequestBody(content = @Content(schema = @Schema(implementation = CredentialRequestDto.class))),
            responses = {
                    @ApiResponse(responseCode = "201", description = "The request was processed and sent to the issuer. Its URL, which ends with the \"holderPid\" that IdentityHub assigned to it, is returned in the Location header."),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, e.g. it contained a \"holderPid\", or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    Response requestCredential(String participantContextId, CredentialRequestDto credentialRequestDto, SecurityContext securityContext);

    @Operation(description = "Finds a credential request by ID.",
            operationId = "getCredentialRequest",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The VerifiableCredential.",
                            content = @Content(schema = @Schema(implementation = VerifiableCredentialResource.class))),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "A VerifiableCredential with the given ID does not exist.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    HolderCredentialRequestDto getCredentialRequest(String participantContextId, String holderPid, SecurityContext securityContext);

    @Operation(description = "Define a scope discriminator mapping (=short-hand) for the fully-qualified credential type. " +
            "The mapping only applies to presentation queries of this participant context and takes precedence over mappings defined in the runtime configuration.",
            operationId = "addDiscriminatorMapping",
            requestBody = @RequestBody(description = "Mapping between alias (short-hand) and discriminator (fully-qualified credential type)", required = true),
            responses = {
                    @ApiResponse(responseCode = "204", description = "Discriminator mapping added successfully"),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
            })
    void addDiscriminatorMapping(String participantContextId, Map<String, String> mappings, SecurityContext securityContext);
}
