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
 *
 */

package org.eclipse.edc.identityhub.protocols.dcp.issuer.api.v1.credentialrequest;

import jakarta.json.JsonObject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Response;
import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerService;
import org.eclipse.edc.identityhub.protocols.dcp.spi.DcpHolderTokenVerifier;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialRequestMessage;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.jsonld.spi.JsonLdNamespace;
import org.eclipse.edc.spi.iam.TokenRepresentation;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.transform.spi.TypeTransformerRegistry;
import org.eclipse.edc.validator.spi.JsonObjectValidatorRegistry;
import org.eclipse.edc.web.spi.exception.AuthenticationFailedException;
import org.eclipse.edc.web.spi.exception.InvalidRequestException;
import org.eclipse.edc.web.spi.exception.ValidationFailureException;

import java.net.URI;

import static jakarta.ws.rs.core.HttpHeaders.AUTHORIZATION;
import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialRequestMessage.CREDENTIAL_REQUEST_MESSAGE_TERM;
import static org.eclipse.edc.identityhub.verification.AuthenticationFailures.idTokenVerificationFailed;
import static org.eclipse.edc.web.spi.exception.ServiceResultHandler.exceptionMapper;

/**
 * Accepts {@link CredentialRequestMessage}s on the Credential Request API. The Holder is authenticated with its
 * Self-Issued ID token, then the issuance is initiated through the {@link DcpIssuerService}. Answers 201 with the
 * location of the request status, or 409 with that location if the request was received before.
 */
@Consumes(APPLICATION_JSON)
@Produces(APPLICATION_JSON)
@Path("/v1/participants/{participantContextId}/credentials")
public class CredentialRequestApiController implements CredentialRequestApi {

    private final IdentityHubParticipantContextService participantContextService;
    private final DcpIssuerService dcpIssuerService;
    private final DcpHolderTokenVerifier tokenValidator;
    private final JsonObjectValidatorRegistry validatorRegistry;
    private final TypeTransformerRegistry dcpTransformerRegistry;
    private final JsonLdNamespace namespace;
    private final Monitor monitor;

    public CredentialRequestApiController(IdentityHubParticipantContextService participantContextService, DcpIssuerService dcpIssuerService,
                                          DcpHolderTokenVerifier tokenValidator,
                                          JsonObjectValidatorRegistry validatorRegistry,
                                          TypeTransformerRegistry dcpTransformerRegistry,
                                          JsonLdNamespace namespace,
                                          Monitor monitor) {
        this.participantContextService = participantContextService;
        this.dcpIssuerService = dcpIssuerService;
        this.tokenValidator = tokenValidator;
        this.validatorRegistry = validatorRegistry;
        this.dcpTransformerRegistry = dcpTransformerRegistry;
        this.namespace = namespace;
        this.monitor = monitor;
    }


    @POST
    @Path("/")
    @Override
    public Response requestCredential(@PathParam("participantContextId") String participantContextId, JsonObject message, @HeaderParam(AUTHORIZATION) String authHeader) {
        if (authHeader == null) {
            throw new AuthenticationFailedException("Authorization header missing");
        }
        if (!authHeader.startsWith("Bearer ")) {
            throw new AuthenticationFailedException("Invalid authorization header, must start with 'Bearer'");
        }
        var token = authHeader.replace("Bearer", "").trim();

        validatorRegistry.validate(namespace.toIri(CREDENTIAL_REQUEST_MESSAGE_TERM), message).orElseThrow(ValidationFailureException::new);

        var credentialMessage = dcpTransformerRegistry.transform(message, CredentialRequestMessage.class).orElseThrow(InvalidRequestException::new);
        var tokenRepresentation = TokenRepresentation.Builder.newInstance().token(token).build();

        var participantContext = participantContextService.rejectIfDeactivated(participantContextId)
                .orElseThrow(idTokenVerificationFailed(monitor, "Participant context '%s' could not be resolved".formatted(participantContextId)));

        var participant = tokenValidator.verify(participantContext, tokenRepresentation)
                .orElseThrow(idTokenVerificationFailed(monitor, "ID token verification failed"));

        return dcpIssuerService.initiateCredentialsIssuance(participantContext.getParticipantContextId(), credentialMessage, participant)
                .map(response -> {
                    var location = URI.create("/v1/participants/%s/requests/%s".formatted(participantContextId, response.requestId()));
                    // a request that was received before, e.g. because the Holder sent it again, is answered with the
                    // issuance process that handles it, so that the Holder can query its status
                    return response.alreadyReceived()
                            ? Response.status(Response.Status.CONFLICT).location(location).build()
                            : Response.created(location).build();
                })
                .orElseThrow(exceptionMapper(CredentialRequestMessage.class));

    }
}
