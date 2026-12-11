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

package org.eclipse.edc.issuerservice.api.admin.issuance.v1.unstable;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.SecurityContext;
import org.eclipse.edc.api.auth.spi.AuthorizationService;
import org.eclipse.edc.api.auth.spi.RequiredScope;
import org.eclipse.edc.identityhub.api.Versions;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.query.QueryLimiter;
import org.eclipse.edc.issuerservice.api.admin.issuance.v1.unstable.model.IssuanceProcessDto;
import org.eclipse.edc.issuerservice.spi.issuance.model.IssuanceProcess;
import org.eclipse.edc.issuerservice.spi.issuance.process.IssuanceProcessService;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.web.spi.exception.ObjectNotFoundException;

import java.util.Collection;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.filterByParticipantContextId;
import static org.eclipse.edc.web.spi.exception.ServiceResultHandler.exceptionMapper;

/**
 * Serves the {@link IssuanceProcessAdminApi} under {@code /v1/participants/{participantContextId}/issuanceprocesses}.
 * The endpoints require the {@code issuer-admin-api:issuanceprocesses:read} scope, and access to the issuance processes
 * of that participant context is authorized by the {@link AuthorizationService}.
 */
@Consumes(APPLICATION_JSON)
@Produces(APPLICATION_JSON)
@Path(Versions.STABLE + "/participants/{participantContextId}/issuanceprocesses")
public class IssuanceProcessAdminApiController implements IssuanceProcessAdminApi {

    private final IssuanceProcessService issuanceProcessService;
    private final AuthorizationService authorizationService;
    private final QueryLimiter queryLimiter = new QueryLimiter();

    public IssuanceProcessAdminApiController(IssuanceProcessService issuanceProcessService, AuthorizationService authorizationService) {
        this.issuanceProcessService = issuanceProcessService;
        this.authorizationService = authorizationService;
    }

    @GET
    @RequiredScope("issuer-admin-api:issuanceprocesses:read")
    @Path("/{issuanceProcessId}")
    @Override
    public IssuanceProcessDto getIssuanceProcessById(@PathParam("participantContextId") String participantContextId,
                                                     @PathParam("issuanceProcessId") String issuanceProcessId,
                                                     @Context SecurityContext securityContext) {

        authorizationService.authorize(securityContext, participantContextId, issuanceProcessId, IssuanceProcess.class)
                .orElseThrow(exceptionMapper(IssuanceProcess.class, issuanceProcessId));

        var issuanceProcess = issuanceProcessService.findById(issuanceProcessId);

        if (issuanceProcess == null) {
            throw new ObjectNotFoundException(IssuanceProcess.class, issuanceProcessId);
        }
        return IssuanceProcessDto.fromIssuanceProcess(issuanceProcess);
    }

    @POST
    @RequiredScope("issuer-admin-api:issuanceprocesses:read")
    @Path("/query")
    @Override
    public Collection<IssuanceProcessDto> queryIssuanceProcesses(@PathParam("participantContextId") String participantContextId, QuerySpec querySpec, @Context SecurityContext securityContext) {
        var spec = queryLimiter.apply(querySpec.toBuilder().filter(filterByParticipantContextId(participantContextId)).build());
        return authorizationService.authorize(securityContext, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .compose(u -> issuanceProcessService.search(spec))
                .map(processes -> processes.stream().map(IssuanceProcessDto::fromIssuanceProcess).toList())
                .orElseThrow(exceptionMapper(IssuanceProcess.class, participantContextId));
    }

}
