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

package org.eclipse.edc.issuerservice.api.admin.credentialdefinition.v1.unstable;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;
import org.eclipse.edc.api.auth.spi.AuthorizationService;
import org.eclipse.edc.api.auth.spi.RequiredScope;
import org.eclipse.edc.identityhub.api.Versions;
import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerProfile;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.issuerservice.api.admin.credentialdefinition.v1.unstable.model.CredentialDefinitionDto;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.CredentialDefinitionService;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialDefinition;
import org.eclipse.edc.spi.query.QuerySpec;

import java.net.URI;
import java.util.Collection;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.filterByParticipantContextId;
import static org.eclipse.edc.web.spi.exception.ServiceResultHandler.exceptionMapper;

/**
 * Serves the {@link IssuerCredentialDefinitionAdminApi} under
 * {@code /v1/participants/{participantContextId}/credentialdefinitions}. The endpoints require the
 * {@code issuer-admin-api:credentialdefinitions:read} or {@code issuer-admin-api:credentialdefinitions:write} scope,
 * and access to the credential definitions of that participant context is authorized by the
 * {@link AuthorizationService}.
 */
@Consumes(APPLICATION_JSON)
@Produces(APPLICATION_JSON)
@Path(Versions.STABLE + "/participants/{participantContextId}/credentialdefinitions")
public class IssuerCredentialDefinitionAdminApiController implements IssuerCredentialDefinitionAdminApi {

    private final AuthorizationService authorizationService;
    private final CredentialDefinitionService credentialDefinitionService;
    private final DcpIssuerProfile issuerProfile;


    public IssuerCredentialDefinitionAdminApiController(AuthorizationService authorizationService, CredentialDefinitionService credentialDefinitionService,
                                                        DcpIssuerProfile issuerProfile) {
        this.authorizationService = authorizationService;
        this.credentialDefinitionService = credentialDefinitionService;
        this.issuerProfile = issuerProfile;
    }

    @POST
    @RequiredScope("issuer-admin-api:credentialdefinitions:write")
    @Override
    public Response createCredentialDefinition(@PathParam("participantContextId") String participantContextId, CredentialDefinitionDto definitionDto, @Context SecurityContext context) {
        return authorizationService.authorize(context, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .compose(u -> credentialDefinitionService.createCredentialDefinition(definitionDto.toCredentialDefinition(participantContextId, issuerProfile.get().format())))
                .map(v -> Response.created(URI.create(Versions.STABLE + "/participants/%s/credentialdefinitions/%s".formatted(participantContextId, definitionDto.getId()))).build())
                .orElseThrow(exceptionMapper(CredentialDefinition.class, definitionDto.getId()));
    }

    @PUT
    @RequiredScope("issuer-admin-api:credentialdefinitions:write")
    @Override
    public Response updateCredentialDefinition(@PathParam("participantContextId") String participantContextId, CredentialDefinitionDto credentialDefinition, @Context SecurityContext context) {
        return authorizationService.authorize(context, participantContextId, credentialDefinition.getId(), CredentialDefinition.class)
                .compose(u -> credentialDefinitionService.updateCredentialDefinition(credentialDefinition.toCredentialDefinition(participantContextId, issuerProfile.get().format())))
                .map(v -> Response.ok().build())
                .orElseThrow(exceptionMapper(CredentialDefinition.class, credentialDefinition.getId()));
    }

    @GET
    @RequiredScope("issuer-admin-api:credentialdefinitions:read")
    @Path("/{credentialDefinitionId}")
    @Override
    public CredentialDefinition getCredentialDefinitionById(@PathParam("participantContextId") String participantContextId, @PathParam("credentialDefinitionId") String credentialDefinitionId, @Context SecurityContext context) {
        return authorizationService.authorize(context, participantContextId, credentialDefinitionId, CredentialDefinition.class)
                .compose(u -> credentialDefinitionService.findCredentialDefinitionById(participantContextId, credentialDefinitionId))
                .orElseThrow(exceptionMapper(CredentialDefinition.class, credentialDefinitionId));
    }

    @POST
    @RequiredScope("issuer-admin-api:credentialdefinitions:read")
    @Path("/query")
    @Override
    public Collection<CredentialDefinition> queryCredentialDefinitions(@PathParam("participantContextId") String participantContextId, QuerySpec querySpec, @Context SecurityContext context) {
        var spec = querySpec.toBuilder().filter(filterByParticipantContextId(participantContextId)).build();
        var definitions = credentialDefinitionService.queryCredentialDefinitions(spec)
                .orElseThrow(exceptionMapper(CredentialDefinition.class, null));

        return definitions.stream()
                .filter(definition -> authorizationService.authorize(context, participantContextId, definition.getId(), CredentialDefinition.class).succeeded())
                .toList();
    }

    @DELETE
    @RequiredScope("issuer-admin-api:credentialdefinitions:write")
    @Path("/{credentialDefinitionId}")
    @Override
    public void deleteCredentialDefinitionById(@PathParam("participantContextId") String participantContextId, @PathParam("credentialDefinitionId") String credentialDefinitionId, @Context SecurityContext context) {
        authorizationService.authorize(context, participantContextId, credentialDefinitionId, CredentialDefinition.class)
                .compose(u -> credentialDefinitionService.deleteCredentialDefinition(participantContextId, credentialDefinitionId))
                .orElseThrow(exceptionMapper(CredentialDefinition.class, credentialDefinitionId));
    }
}
