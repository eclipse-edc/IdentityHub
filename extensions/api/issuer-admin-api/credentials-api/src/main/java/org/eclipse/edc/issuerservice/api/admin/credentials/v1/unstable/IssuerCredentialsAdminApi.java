/*
 *  Copyright (c) 2025 Cofinity-X
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Cofinity-X - initial API and implementation
 *       Metaform Systems Inc. - deleting credentials
 *       Metaform Systems Inc. - authorize list requests once per participant context
 *
 */

package org.eclipse.edc.issuerservice.api.admin.credentials.v1.unstable;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;
import org.eclipse.edc.issuerservice.api.admin.credentials.v1.unstable.model.CredentialOfferDto;
import org.eclipse.edc.issuerservice.api.admin.credentials.v1.unstable.model.CredentialStatusResponse;
import org.eclipse.edc.issuerservice.api.admin.credentials.v1.unstable.model.VerifiableCredentialResourceDto;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.web.spi.ApiErrorDetail;

import java.util.Collection;

/**
 * Admin API of the IssuerService for querying and revoking the credentials of a participant context, checking their
 * status and sending credential offers to holders.
 */
@OpenAPIDefinition(info = @Info(description = "This API is used to manipulate VerifiableCredentials for participants in an Issuer Service", title = "Issuer Service Credentials Admin API", version = "1"))
@Tag(name = "Issuer Service Credentials Admin API")
public interface IssuerCredentialsAdminApi {


    @Operation(description = "Query the credentials of a participant context. A limit above 1000 is reduced to 1000.",
            operationId = "queryCredentials",
            requestBody = @RequestBody(content = @Content(schema = @Schema(implementation = QuerySpec.class), mediaType = "application/json")),
            responses = {
                    @ApiResponse(responseCode = "200", description = "A list of verifiable credential metadata. Note that these are not actual VerifiableCredentials.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = VerifiableCredentialResourceDto.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    Collection<VerifiableCredentialResourceDto> queryCredentials(String participantContextId, QuerySpec query, SecurityContext context);

    @Operation(description = "Revokes a credential with the given ID for the given participant. Revoked credentials will be added to the Revocation List",
            operationId = "revokeCredential",
            responses = {
                    @ApiResponse(responseCode = "204", description = "The credential was revoked successfully. Check the Revocation List credential to confirm."),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "The credential or the participant was not found.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    void revokeCredential(String participantContextId, String credentialId, SecurityContext context);

    @Operation(description = "Suspending a credential is not implemented yet, so this endpoint always returns 501.",
            operationId = "suspendCredential",
            responses = {
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "501", description = "Not implemented")
            }
    )
    Response suspendCredential(String participantContextId, String credentialId);

    @Operation(description = "Resuming a credential is not implemented yet, so this endpoint always returns 501.",
            operationId = "resumeCredential",
            responses = {
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "501", description = "Not implemented")
            }
    )
    Response resumeCredential(String participantContextId, String credentialId);

    @Operation(description = "Checks the revocation status of a credential with the given ID for the given participant.",
            operationId = "checkCredentialStatus",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The credential status."),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "The credential or the participant was not found.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    CredentialStatusResponse checkRevocationStatus(String participantContextId, String credentialId, SecurityContext context);

    @Operation(description = "Deletes a status list credential of the issuer. It is taken offline, so the credentials that have an entry on it cannot be verified anymore. " +
            "Only status list credentials can be deleted: the issuer's records of the credentials it issued cannot.",
            operationId = "deleteCredential",
            responses = {
                    @ApiResponse(responseCode = "204", description = "The credential was deleted successfully."),
                    @ApiResponse(responseCode = "400", description = "The credential is not a status list credential, so it cannot be deleted.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "The credential or the participant was not found.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    Response deleteCredential(String participantContextId, String credentialId, SecurityContext context);

    @Operation(description = "Triggers a DCP CredentialOffer message being sent to the holder.",
            operationId = "sendCredentialOffer",
            requestBody = @RequestBody(content = @Content(schema = @Schema(implementation = CredentialOfferDto.class), mediaType = "application/json")),
            responses = {
                    @ApiResponse(responseCode = "204", description = "The CredentialOfferMessage was sent to the holder successfully."),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed. For example when the holder DID is not resolvable, or the credential type, format, etc. is not known/invalid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "403", description = "The participant context (=issuer) is not permitted to interact with the specified holder.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    void sendCredentialOffer(String participantContextId, CredentialOfferDto credentialOffer, SecurityContext context);
}
