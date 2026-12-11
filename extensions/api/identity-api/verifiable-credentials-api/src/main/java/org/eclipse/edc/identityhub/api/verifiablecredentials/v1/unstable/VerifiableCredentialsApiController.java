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
 *       Amadeus IT Group - adds endpoints to create and updates verifiable credentials
 *
 */

package org.eclipse.edc.identityhub.api.verifiablecredentials.v1.unstable;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;
import org.eclipse.edc.api.auth.spi.AuthorizationService;
import org.eclipse.edc.api.auth.spi.RequiredScope;
import org.eclipse.edc.identityhub.api.Versions;
import org.eclipse.edc.identityhub.api.verifiablecredential.validation.VerifiableCredentialManifestValidator;
import org.eclipse.edc.identityhub.api.verifiablecredentials.v1.unstable.model.CredentialRequestDto;
import org.eclipse.edc.identityhub.api.verifiablecredentials.v1.unstable.model.HolderCredentialRequestDto;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderCredentialRequest;
import org.eclipse.edc.identityhub.spi.credential.request.model.RequestedCredential;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.query.QueryLimiter;
import org.eclipse.edc.identityhub.spi.transformation.DiscriminatorMappingRegistry;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.CredentialRequestManager;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialManifest;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.transform.spi.TypeTransformerRegistry;
import org.eclipse.edc.util.string.StringUtils;
import org.eclipse.edc.web.spi.exception.InvalidRequestException;
import org.eclipse.edc.web.spi.exception.ObjectNotFoundException;
import org.eclipse.edc.web.spi.exception.ValidationFailureException;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;
import static java.util.Optional.ofNullable;
import static org.eclipse.edc.identityhub.spi.authorization.AuthorizationResultHandler.exceptionMapper;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;
import static org.eclipse.edc.spi.query.QuerySpec.DEFAULT_PAGE_SIZE;
import static org.eclipse.edc.spi.result.ServiceResult.badRequest;

/**
 * Serves the {@link VerifiableCredentialsApi} under {@code /v1/participants/{participantContextId}/credentials}. The
 * endpoints require the {@code identity-api:credentials:read} or {@code identity-api:credentials:write} scope, and
 * access to the credentials of that participant context is authorized by the {@link AuthorizationService}.
 */
@Consumes(APPLICATION_JSON)
@Produces(APPLICATION_JSON)
@Path(Versions.STABLE + "/participants/{participantContextId}/credentials")
public class VerifiableCredentialsApiController implements VerifiableCredentialsApi {

    private final CredentialStore credentialStore;
    private final AuthorizationService authorizationService;
    private final VerifiableCredentialManifestValidator validator;
    private final TypeTransformerRegistry typeTransformerRegistry;
    private final CredentialRequestManager credentialRequestService;
    private final DiscriminatorMappingRegistry discriminatorMappingRegistry;
    private final QueryLimiter queryLimiter = new QueryLimiter();

    public VerifiableCredentialsApiController(CredentialStore credentialStore,
                                              AuthorizationService authorizationService,
                                              VerifiableCredentialManifestValidator validator,
                                              TypeTransformerRegistry typeTransformerRegistry,
                                              CredentialRequestManager credentialRequestService,
                                              DiscriminatorMappingRegistry discriminatorMappingRegistry) {
        this.credentialStore = credentialStore;
        this.authorizationService = authorizationService;
        this.validator = validator;
        this.typeTransformerRegistry = typeTransformerRegistry;
        this.credentialRequestService = credentialRequestService;
        this.discriminatorMappingRegistry = discriminatorMappingRegistry;
    }

    @GET
    @Path("/{credentialId}")
    @RequiredScope("identity-api:credentials:read")
    @Override
    public VerifiableCredentialResource getCredential(@PathParam("participantContextId") String participantContextId, @PathParam("credentialId") String id, @Context SecurityContext securityContext) {
        authorizationService.authorize(securityContext, participantContextId, id, VerifiableCredentialResource.class)
                .orElseThrow(exceptionMapper(VerifiableCredentialResource.class, id));

        return credentialStore.findById(participantContextId, id)
                .orElseThrow(f -> new ObjectNotFoundException(VerifiableCredentialResource.class, id));
    }

    @POST
    @RequiredScope("identity-api:credentials:write")
    @Override
    public void addCredential(@PathParam("participantContextId") String participantContextId, VerifiableCredentialManifest manifest, @Context SecurityContext securityContext) {
        validator.validate(manifest).orElseThrow(ValidationFailureException::new);
        if (!participantContextId.equals(manifest.getParticipantContextId())) {
            throw new InvalidRequestException(PARTICIPANT_CONTEXT_ID_MISMATCH);
        }

        authorizationService.authorize(securityContext, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .compose(u -> typeTransformerRegistry.transform(manifest, VerifiableCredentialResource.class)
                        .map(ServiceResult::success)
                        .orElse(failure -> badRequest(failure.getFailureDetail())))
                .compose(vcr -> ServiceResult.from(credentialStore.create(vcr)))
                .orElseThrow(exceptionMapper(VerifiableCredentialResource.class));
    }

    @PUT
    @RequiredScope("identity-api:credentials:write")
    @Override
    public void updateCredential(@PathParam("participantContextId") String participantContextId, VerifiableCredentialManifest manifest, @Context SecurityContext securityContext) {
        validator.validate(manifest).orElseThrow(ValidationFailureException::new);
        if (!participantContextId.equals(manifest.getParticipantContextId())) {
            throw new InvalidRequestException(PARTICIPANT_CONTEXT_ID_MISMATCH);
        }

        authorizationService.authorize(securityContext, participantContextId, manifest.getId(), VerifiableCredentialResource.class)
                .compose(u -> typeTransformerRegistry.transform(manifest, VerifiableCredentialResource.class)
                        .map(ServiceResult::success)
                        .orElse(failure -> badRequest(failure.getFailureDetail())))
                .compose(vcr -> ServiceResult.from(credentialStore.update(vcr)))
                .orElseThrow(exceptionMapper(VerifiableCredentialResource.class));
    }

    @GET
    @RequiredScope("identity-api:credentials:read")
    @Override
    public Collection<VerifiableCredentialResource> queryCredentialsByType(@PathParam("participantContextId") String participantContextId,
                                                                           @Nullable @QueryParam("type") String type,
                                                                           @QueryParam("offset") @DefaultValue("0") int offset,
                                                                           @QueryParam("limit") @DefaultValue("" + DEFAULT_PAGE_SIZE) int limit,
                                                                           @Context SecurityContext securityContext) {
        var queryBuilder = queryByParticipantContextId(participantContextId)
                .sortField("id")
                .offset(offset)
                .limit(limit);
        if (!StringUtils.isNullOrEmpty(type)) {
            queryBuilder.filter(new Criterion("verifiableCredential.credential.type", "contains", type));
        }
        var query = queryLimiter.apply(queryBuilder.build());

        return authorizationService.authorize(securityContext, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .compose(u -> ServiceResult.from(credentialStore.query(query)))
                .orElseThrow(exceptionMapper(IdentityHubParticipantContext.class, participantContextId));
    }

    @DELETE
    @Path("/{credentialId}")
    @RequiredScope("identity-api:credentials:write")
    @Override
    public void deleteCredential(@PathParam("participantContextId") String participantContextId, @PathParam("credentialId") String id, @Context SecurityContext securityContext) {
        authorizationService.authorize(securityContext, participantContextId, id, VerifiableCredentialResource.class)
                .orElseThrow(exceptionMapper(VerifiableCredentialResource.class, id));
        var res = credentialStore.deleteById(participantContextId, id);
        if (res.failed()) {
            throw exceptionMapper(VerifiableCredentialResource.class, id).apply(ServiceResult.fromFailure(res).getFailure());
        }
    }

    @POST
    @Path("/request")
    @RequiredScope("identity-api:credentials:write")
    @Override
    public Response requestCredential(@PathParam("participantContextId") String participantContextId, CredentialRequestDto credentialRequestDto, @Context SecurityContext securityContext) {
        authorizationService.authorize(securityContext, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .orElseThrow(exceptionMapper(IdentityHubParticipantContext.class, participantContextId));

        validateCredentialRequest(credentialRequestDto);

        // the holderPid identifies the request across all participant contexts, and at the Issuer, so it is never chosen by the caller
        var holderPid = UUID.randomUUID().toString();
        var requestParameters = credentialRequestDto.credentials().stream().map(cd -> new RequestedCredential(cd.id(), cd.type(), cd.format())).toList();

        return credentialRequestService.initiateRequest(participantContextId, credentialRequestDto.issuerDid(), holderPid, requestParameters)
                .map(id -> Response.created(URI.create(Versions.STABLE + "/participants/%s/credentials/request/%s".formatted(participantContextId, id))).build())
                .orElseThrow(exceptionMapper(CredentialRequestDto.class));
    }

    @GET
    @Path("/request/{holderPid}")
    @RequiredScope("identity-api:credentials:read")
    @Override
    public HolderCredentialRequestDto getCredentialRequest(@PathParam("participantContextId") String participantContextId,
                                                           @PathParam("holderPid") String holderPid,
                                                           @Context SecurityContext securityContext) {

        authorizationService.authorize(securityContext, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .orElseThrow(exceptionMapper(IdentityHubParticipantContext.class, participantContextId));

        return ofNullable(credentialRequestService.findById(holderPid))
                // requests of other participant contexts must not be visible here
                .filter(req -> participantContextId.equals(req.getParticipantContextId()))
                .map(req -> new HolderCredentialRequestDto(req.getIssuerDid(), req.getHolderPid(), req.getIssuerPid(), req.stateAsString(), req.getIdsAndFormats()))
                .orElseThrow(() -> new ObjectNotFoundException(HolderCredentialRequest.class, holderPid));
    }

    @POST
    @Path("/discriminator")
    @RequiredScope("identity-api:credentials:write")
    @Override
    public void addDiscriminatorMapping(@PathParam("participantContextId") String participantContextId,
                                        Map<String, String> discriminatorMappings,
                                        @Context SecurityContext securityContext) {

        authorizationService.authorize(securityContext, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .orElseThrow(exceptionMapper(IdentityHubParticipantContext.class, participantContextId));

        // mappings only ever apply to the participant context that defined them
        discriminatorMappings.forEach((alias, discriminator) -> discriminatorMappingRegistry.addMapping(participantContextId, alias, discriminator));
    }

    /**
     * Asserts that a credential request carries everything needed to send a DCP credential request to the Issuer.
     */
    private void validateCredentialRequest(@Nullable CredentialRequestDto credentialRequestDto) {
        if (credentialRequestDto == null) {
            throw new InvalidRequestException("Request body is missing");
        }
        if (StringUtils.isNullOrBlank(credentialRequestDto.issuerDid())) {
            throw new InvalidRequestException("Property 'issuerDid' is required");
        }
        if (credentialRequestDto.holderPid() != null) {
            throw new InvalidRequestException("Property 'holderPid' must not be set, it is assigned by IdentityHub");
        }
        if (credentialRequestDto.credentials() == null || credentialRequestDto.credentials().isEmpty()) {
            throw new InvalidRequestException("Property 'credentials' must contain at least one entry");
        }
        credentialRequestDto.credentials().forEach(credential -> {
            if (credential == null || StringUtils.isNullOrBlank(credential.id())) {
                throw new InvalidRequestException("Every entry of 'credentials' must contain a non-empty 'id'");
            }
            if (StringUtils.isNullOrBlank(credential.format())) {
                throw new InvalidRequestException("Every entry of 'credentials' must contain a non-empty 'format'");
            }
        });
    }

}
