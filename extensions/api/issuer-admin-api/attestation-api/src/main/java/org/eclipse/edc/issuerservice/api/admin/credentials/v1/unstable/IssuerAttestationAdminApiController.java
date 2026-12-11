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
 *       Metaform Systems Inc. - authorize list requests once per participant context
 *
 */

package org.eclipse.edc.issuerservice.api.admin.credentials.v1.unstable;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;
import org.eclipse.edc.api.auth.spi.AuthorizationService;
import org.eclipse.edc.api.auth.spi.RequiredScope;
import org.eclipse.edc.identityhub.api.Versions;
import org.eclipse.edc.identityhub.spi.authorization.AuthorizationResultHandler;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.query.QueryLimiter;
import org.eclipse.edc.issuerservice.api.admin.credentials.v1.unstable.model.AttestationDefinitionRequest;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionService;
import org.eclipse.edc.issuerservice.spi.issuance.model.AttestationDefinition;
import org.eclipse.edc.spi.query.QuerySpec;

import java.net.URI;
import java.util.Collection;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.filterByParticipantContextId;
import static org.eclipse.edc.web.spi.exception.ServiceResultHandler.exceptionMapper;

/**
 * Serves the {@link IssuerAttestationAdminApi} under {@code /v1/participants/{participantContextId}/attestations}. The
 * endpoints require the {@code issuer-admin-api:attestations:read} or {@code issuer-admin-api:attestations:write}
 * scope, and access to the attestation definitions of that participant context is authorized by the
 * {@link AuthorizationService}.
 */
@Consumes(APPLICATION_JSON)
@Produces(APPLICATION_JSON)
@Path(Versions.STABLE + "/participants/{participantContextId}/attestations")
public class IssuerAttestationAdminApiController implements IssuerAttestationAdminApi {

    private final AuthorizationService authorizationService;
    private final AttestationDefinitionService attestationDefinitionService;
    private final QueryLimiter queryLimiter = new QueryLimiter();

    public IssuerAttestationAdminApiController(AuthorizationService authorizationService, AttestationDefinitionService attestationDefinitionService) {
        this.authorizationService = authorizationService;
        this.attestationDefinitionService = attestationDefinitionService;
    }

    @POST
    @RequiredScope("issuer-admin-api:attestations:write")
    @Override
    public Response createAttestationDefinition(@PathParam("participantContextId") String participantContextId, AttestationDefinitionRequest attestationRequest, @Context SecurityContext securityContext) {


        return authorizationService.authorize(securityContext, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .compose(u -> attestationDefinitionService.createAttestation(createAttestationDefinition(participantContextId, attestationRequest)))
                .map(u -> Response.created(URI.create(Versions.STABLE + "/participants/%s/attestations/%s".formatted(participantContextId, attestationRequest.id()))).build())
                .orElseThrow(AuthorizationResultHandler.exceptionMapper(AttestationDefinition.class));
    }

    @DELETE
    @RequiredScope("issuer-admin-api:attestations:write")
    @Path("/{attestationDefinitionId}")
    @Override
    public void deleteAttestationDefinition(@PathParam("participantContextId") String participantContextId, @PathParam("attestationDefinitionId") String attestationDefinitionId, @Context SecurityContext context) {
        authorizationService.authorize(context, participantContextId, attestationDefinitionId, AttestationDefinition.class)
                .compose(u -> attestationDefinitionService.deleteAttestation(participantContextId, attestationDefinitionId))
                .orElseThrow(exceptionMapper(AttestationDefinition.class, attestationDefinitionId));
    }

    @POST
    @RequiredScope("issuer-admin-api:attestations:read")
    @Path("/query")
    @Override
    public Collection<AttestationDefinition> queryAttestationDefinitions(@PathParam("participantContextId") String participantContextId, QuerySpec query, @Context SecurityContext context) {
        var spec = queryLimiter.apply(query.toBuilder().filter(filterByParticipantContextId(participantContextId)).build());

        return authorizationService.authorize(context, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .compose(u -> attestationDefinitionService.queryAttestations(spec))
                .orElseThrow(exceptionMapper(AttestationDefinition.class, participantContextId));
    }

    private AttestationDefinition createAttestationDefinition(String participantContextId, AttestationDefinitionRequest attestationRequest) {
        return AttestationDefinition.Builder.newInstance()
                .participantContextId(participantContextId)
                .attestationType(attestationRequest.attestationType())
                .id(attestationRequest.id())
                .configuration(attestationRequest.configuration())
                .privateProperties(attestationRequest.privateProperties())
                .build();
    }
}
