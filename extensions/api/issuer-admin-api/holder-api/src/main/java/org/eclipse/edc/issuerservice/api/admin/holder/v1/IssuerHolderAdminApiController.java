/*
 *  Copyright (c) 2026 Metaform Systems, Inc.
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

package org.eclipse.edc.issuerservice.api.admin.holder.v1;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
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
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.query.QueryLimiter;
import org.eclipse.edc.issuerservice.api.admin.holder.v1.model.HolderDto;
import org.eclipse.edc.issuerservice.api.admin.holder.v1.model.HolderPatchDto;
import org.eclipse.edc.issuerservice.spi.holder.HolderService;
import org.eclipse.edc.issuerservice.spi.holder.model.Holder;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.web.spi.exception.InvalidRequestException;

import java.net.URI;
import java.util.Collection;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.filterByParticipantContextId;
import static org.eclipse.edc.web.spi.exception.ServiceResultHandler.exceptionMapper;

/**
 * Serves the {@link IssuerHolderAdminApi} under {@code /v1/participants/{participantContextId}/holders}. The endpoints
 * require the {@code issuer-admin-api:holders:read} or {@code issuer-admin-api:holders:write} scope, and access to the
 * holders of that participant context is authorized by the {@link AuthorizationService}.
 */
@Consumes(APPLICATION_JSON)
@Produces(APPLICATION_JSON)
@Path(Versions.STABLE + "/participants/{participantContextId}/holders")
public class IssuerHolderAdminApiController implements IssuerHolderAdminApi {

    private final AuthorizationService authorizationService;
    private final HolderService holderService;
    private final QueryLimiter queryLimiter = new QueryLimiter();

    public IssuerHolderAdminApiController(AuthorizationService authorizationService, HolderService holderService) {
        this.authorizationService = authorizationService;
        this.holderService = holderService;
    }

    @POST
    @RequiredScope("issuer-admin-api:holders:write")
    @Override
    public Response addHolder(@PathParam("participantContextId") String participantContextId, HolderDto holder, @Context SecurityContext context) {
        return authorizationService.authorize(context, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .compose(u -> holderService.createHolder(holder.toHolder(participantContextId)))
                .map(v -> Response.created(URI.create(Versions.STABLE + "/participants/%s/holders/%s".formatted(participantContextId, holder.id()))).build())
                .orElseThrow(exceptionMapper(Holder.class, holder.id()));
    }

    @DELETE
    @Path("/{holderId}")
    @RequiredScope("issuer-admin-api:holders:write")
    @Override
    public Response deleteHolder(@PathParam("participantContextId") String participantContextId, @PathParam("holderId") String holderId, @Context SecurityContext context) {
        return authorizationService.authorize(context, participantContextId, holderId, Holder.class)
                .compose(u -> holderService.deleteHolder(participantContextId, holderId))
                .map(v -> Response.noContent().build())
                .orElseThrow(exceptionMapper(Holder.class, holderId));
    }

    @PUT
    @RequiredScope("issuer-admin-api:holders:write")
    @Override
    public Response updateHolder(@PathParam("participantContextId") String participantContextId, HolderDto holder, @Context SecurityContext context) {
        return authorizationService.authorize(context, participantContextId, holder.id(), Holder.class)
                .compose(u -> holderService.updateHolder(holder.toHolder(participantContextId)))
                .map(v -> Response.ok().build())
                .orElseThrow(exceptionMapper(Holder.class, holder.id()));
    }

    @PATCH
    @Path("/{holderId}")
    @RequiredScope("issuer-admin-api:holders:write")
    @Override
    public Holder patchHolder(@PathParam("participantContextId") String participantContextId, @PathParam("holderId") String holderId, HolderPatchDto patch, @Context SecurityContext context) {
        if (patch == null) {
            throw new InvalidRequestException("Request body is missing.");
        }
        patch.validate().orElseThrow(failure -> new InvalidRequestException(failure.getMessages()));

        return authorizationService.authorize(context, participantContextId, holderId, Holder.class)
                .compose(u -> holderService.patchHolder(participantContextId, holderId, patch.did(), patch.name(), patch.properties(), patch.removed()))
                .orElseThrow(exceptionMapper(Holder.class, holderId));
    }

    @GET
    @RequiredScope("issuer-admin-api:holders:read")
    @Path("/{holderId}")
    @Override
    public Holder getHolderById(@PathParam("participantContextId") String participantContextId, @PathParam("holderId") String holderId, @Context SecurityContext context) {

        return authorizationService.authorize(context, participantContextId, holderId, Holder.class)
                .compose(u -> holderService.findById(participantContextId, holderId))
                .orElseThrow(exceptionMapper(Holder.class, holderId));
    }

    @POST
    @RequiredScope("issuer-admin-api:holders:read")
    @Path("/query")
    @Override
    public Collection<Holder> queryHolders(@PathParam("participantContextId") String participantContextId, QuerySpec querySpec, @Context SecurityContext context) {
        var spec = queryLimiter.apply(querySpec.toBuilder().filter(filterByParticipantContextId(participantContextId)).build());
        return authorizationService.authorize(context, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .compose(u -> holderService.queryHolders(spec))
                .orElseThrow(exceptionMapper(Holder.class, participantContextId));
    }
}
