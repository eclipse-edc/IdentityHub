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

package org.eclipse.edc.identityhub.api.keypair.v1.unstable;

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
import jakarta.ws.rs.core.SecurityContext;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.web.spi.ApiErrorDetail;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;

/**
 * Identity API of IdentityHub for reading, adding, activating, deactivating, rotating and revoking the key pairs of a
 * participant context.
 */
@OpenAPIDefinition(info = @Info(description = "This is the Identity API for manipulating KeyPairResources", title = "KeyPairResources Identity API", version = "1"))
@Tag(name = "Key Pairs")
public interface KeyPairResourceApi {

    @Operation(description = "Finds a KeyPairResource by ID.",
            operationId = "getKeyPair",
            responses = {
                    @ApiResponse(responseCode = "200", description = "The KeyPairResource.",
                            content = @Content(schema = @Schema(implementation = KeyPairResource.class))),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "A KeyPairResource with the given ID does not exist.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    KeyPairResource getKeyPair(String participantContextId, String id, SecurityContext securityContext);

    @Operation(description = "Finds the KeyPairResources of a particular ParticipantContext, one page at a time, ordered by ID.",
            operationId = "queryKeyPairByParticipantContextId",
            parameters = {
                    @Parameter(name = "offset", description = "The number of KeyPairResources to skip. Defaults to 0."),
                    @Parameter(name = "limit", description = "The maximum number of KeyPairResources to return. Defaults to 50, a limit above 1000 is reduced to 1000.")
            },
            responses = {
                    @ApiResponse(responseCode = "200", description = "The KeyPairResource.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = KeyPairResource.class)))),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "The ParticipantContext does not exist.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    Collection<KeyPairResource> queryKeyPairByParticipantContextId(String participantContextId, int offset, int limit, SecurityContext securityContext);

    @Operation(description = "Adds a new key pair to a ParticipantContext. Note that the key pair is either generated, or the private key is expected to be found in the vault. " +
            "An inactive key pair is only accepted if the participant has another active key pair for each of its usages.",
            operationId = "addKeyPair",
            requestBody = @RequestBody(content = @Content(schema = @Schema(implementation = KeyDescriptor.class), mediaType = "application/json")),
            parameters = @Parameter(name = "makeDefault", description = "Make the new key pair the default key pair. It must be active, and replaces other default key pairs that share a usage with it."),
            responses = {
                    @ApiResponse(responseCode = "201", description = "The KeyPairResource was successfully created and linked to the participant."),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "A KeyPairResource with the given ID does not exist.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    void addKeyPair(String participantContextId, KeyDescriptor keyDescriptor, boolean makeDefault, SecurityContext securityContext);


    @Operation(description = "Sets a KeyPairResource to the ACTIVE state. Will fail if the current state is anything other than ACTIVE or CREATED.",
            operationId = "activateKeyPair",
            responses = {
                    @ApiResponse(responseCode = "204", description = "The KeyPairResource."),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "A KeyPairResource with the given ID does not exist.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    void activateKeyPair(String participantContextId, String keyPairResourceId, SecurityContext securityContext);

    @Operation(description = "Moves an active KeyPairResource back to the CREATED state, and removes it from the DID document. It stops being the default key pair, and can be activated again. " +
            "Does nothing if the KeyPairResource is in the CREATED state.",
            operationId = "deactivateKeyPair",
            responses = {
                    @ApiResponse(responseCode = "204", description = "The KeyPairResource was successfully deactivated."),
                    @ApiResponse(responseCode = "400", description = "The KeyPairResource was rotated or revoked, or it is the last active key pair of the participant for one of its usages.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "A KeyPairResource with the given ID does not exist.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    void deactivateKeyPair(String participantContextId, String keyPairResourceId, SecurityContext securityContext);

    @Operation(description = "Rotates (=retires) a particular key pair, identified by their ID, and adds a new key pair if one is specified, as if it was added with a separate request. Fails if the key pair was rotated or revoked before. " +
            "If a new key pair is specified, it must have the same usages as the old key pair, and must be active unless other active key pairs cover them. " +
            "Without a new key pair, the participant may be left without an active key pair for these usages.",
            operationId = "rotateKeyPair",
            requestBody = @RequestBody(description = "The new key pair. It is only added if its public key, or the parameters to generate a key pair (keyGeneratorParams), are specified. " +
                    "Its key ID is generated by default, as is the private key alias of a generated key pair, its type and usage default to those of the old key pair, and it is " +
                    "active by default. The private key alias is required if a public key is given. If keys are managed by the Transit engine of HashiCorp Vault, a key pair is always added, unless the old one was rotated before.",
                    required = false, content = @Content(schema = @Schema(implementation = KeyDescriptor.class), mediaType = "application/json")),
            parameters = {
                    @Parameter(name = "duration", description = "Indicates for how long the public key of the rotated/retired key pair should still be available "),
            },
            responses = {
                    @ApiResponse(responseCode = "204", description = "The KeyPairResource was successfully rotated and linked to the participant."),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "A KeyPairResource with the given ID does not exist.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    void rotateKeyPair(String participantContextId, String id, @Nullable KeyDescriptor newKey, long duration, SecurityContext securityContext);

    @Operation(description = "Revokes (=removes) a particular key pair, identified by their ID, and adds a new key pair if one is specified, as if it was added with a separate request. Has no effect if the key pair is revoked already. " +
            "If a new key pair is specified, it must have the same usages as the old key pair, and must be active unless other active key pairs cover them. " +
            "Without a new key pair, the participant may be left without an active key pair for these usages.",
            operationId = "revokeKeyPair",
            requestBody = @RequestBody(description = "The new key pair. It is only added if its public key, or the parameters to generate a key pair (keyGeneratorParams), are specified. " +
                    "Its key ID is generated by default, as is the private key alias of a generated key pair, its type and usage default to those of the old key pair, and it is " +
                    "active by default. The private key alias is required if a public key is given. If keys are managed by the Transit engine of HashiCorp Vault, a key pair is always added, unless the old one was rotated before.",
                    required = false, content = @Content(schema = @Schema(implementation = KeyDescriptor.class), mediaType = "application/json")),
            responses = {
                    @ApiResponse(responseCode = "204", description = "The KeyPairResource was successfully rotated and linked to the participant."),
                    @ApiResponse(responseCode = "400", description = "Request body was malformed, or the request could not be processed",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "401", description = "The request could not be completed, because either the authentication was missing or was not valid.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json")),
                    @ApiResponse(responseCode = "404", description = "A KeyPairResource with the given ID does not exist.",
                            content = @Content(array = @ArraySchema(schema = @Schema(implementation = ApiErrorDetail.class)), mediaType = "application/json"))
            }
    )
    void revokeKeyPair(String participantContextId, String id, @Nullable KeyDescriptor newKey, SecurityContext securityContext);


}
