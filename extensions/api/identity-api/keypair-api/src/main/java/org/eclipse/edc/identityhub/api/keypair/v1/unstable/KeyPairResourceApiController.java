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

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.SecurityContext;
import org.eclipse.edc.api.auth.spi.AuthorizationService;
import org.eclipse.edc.api.auth.spi.RequiredScope;
import org.eclipse.edc.identityhub.api.Versions;
import org.eclipse.edc.identityhub.api.keypair.SuccessorKeyDescriptorFactory;
import org.eclipse.edc.identityhub.api.keypair.validation.KeyDescriptorValidator;
import org.eclipse.edc.identityhub.spi.keypair.KeyPairService;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.query.QueryLimiter;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.web.spi.exception.ObjectNotFoundException;
import org.eclipse.edc.web.spi.exception.ValidationFailureException;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;
import static org.eclipse.edc.identityhub.spi.authorization.AuthorizationResultHandler.exceptionMapper;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;
import static org.eclipse.edc.spi.query.QuerySpec.DEFAULT_PAGE_SIZE;

/**
 * Serves the {@link KeyPairResourceApi} under {@code /v1/participants/{participantContextId}/keypairs}. The endpoints
 * require the {@code identity-api:keypairs:read} or {@code identity-api:keypairs:write} scope, and access to the key
 * pairs of that participant context is authorized by the {@link AuthorizationService}.
 */
@Consumes(APPLICATION_JSON)
@Produces(APPLICATION_JSON)
@Path(Versions.STABLE + "/participants/{participantContextId}/keypairs")
public class KeyPairResourceApiController implements KeyPairResourceApi {

    private final AuthorizationService authorizationService;
    private final KeyPairService keyPairService;
    private final KeyDescriptorValidator keyDescriptorValidator;
    private final SuccessorKeyDescriptorFactory successorFactory = new SuccessorKeyDescriptorFactory();
    private final QueryLimiter queryLimiter = new QueryLimiter();

    public KeyPairResourceApiController(AuthorizationService authorizationService, KeyPairService keyPairService, KeyDescriptorValidator keyDescriptorValidator) {
        this.authorizationService = authorizationService;
        this.keyPairService = keyPairService;
        this.keyDescriptorValidator = keyDescriptorValidator;
    }

    @GET
    @Path("/{keyPairId}")
    @RequiredScope("identity-api:keypairs:read")
    @Override
    public KeyPairResource getKeyPair(@PathParam("participantContextId") String participantContextId, @PathParam("keyPairId") String id, @Context SecurityContext securityContext) {
        return findAuthorized(securityContext, participantContextId, id);
    }

    @GET
    @RequiredScope("identity-api:keypairs:read")
    @Override
    public Collection<KeyPairResource> queryKeyPairByParticipantContextId(@PathParam("participantContextId") String participantContextId,
                                                                          @QueryParam("offset") @DefaultValue("0") int offset,
                                                                          @QueryParam("limit") @DefaultValue("" + DEFAULT_PAGE_SIZE) int limit,
                                                                          @Context SecurityContext securityContext) {
        var query = queryLimiter.apply(queryByParticipantContextId(participantContextId)
                .sortField("id")
                .offset(offset)
                .limit(limit)
                .build());

        return authorizationService.authorize(securityContext, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .compose(u -> keyPairService.query(query))
                .orElseThrow(exceptionMapper(KeyPairResource.class, participantContextId));
    }

    @PUT
    @RequiredScope("identity-api:keypairs:write")
    @Override
    public void addKeyPair(@PathParam("participantContextId") String participantContextId, KeyDescriptor keyDescriptor, @QueryParam("makeDefault") boolean makeDefault, @Context SecurityContext securityContext) {
        keyDescriptorValidator.validate(keyDescriptor).orElseThrow(ValidationFailureException::new);

        authorizationService.authorize(securityContext, participantContextId, participantContextId, IdentityHubParticipantContext.class)
                .compose(u -> keyPairService.addKeyPair(participantContextId, keyDescriptor, makeDefault))
                .orElseThrow(exceptionMapper(KeyPairResource.class));
    }

    @POST
    @Path("/{keyPairId}/activate")
    @RequiredScope("identity-api:keypairs:write")
    @Override
    public void activateKeyPair(@PathParam("participantContextId") String participantContextId, @PathParam("keyPairId") String keyPairResourceId, @Context SecurityContext context) {
        authorizationService.authorize(context, participantContextId, keyPairResourceId, KeyPairResource.class)
                .compose(u -> keyPairService.activate(keyPairResourceId)).orElseThrow(exceptionMapper(KeyPairResource.class, keyPairResourceId));

    }

    @POST
    @Path("/{keyPairId}/deactivate")
    @RequiredScope("identity-api:keypairs:write")
    @Override
    public void deactivateKeyPair(@PathParam("participantContextId") String participantContextId, @PathParam("keyPairId") String keyPairResourceId, @Context SecurityContext context) {
        authorizationService.authorize(context, participantContextId, keyPairResourceId, KeyPairResource.class)
                .compose(u -> keyPairService.deactivate(keyPairResourceId)).orElseThrow(exceptionMapper(KeyPairResource.class, keyPairResourceId));
    }

    @POST
    @Path("/{keyPairId}/rotate")
    @RequiredScope("identity-api:keypairs:write")
    @Override
    public void rotateKeyPair(@PathParam("participantContextId") String participantContextId, @PathParam("keyPairId") String keyPairId, @Nullable KeyDescriptor newKey, @QueryParam("duration") long duration, @Context SecurityContext securityContext) {
        var oldKey = findAuthorized(securityContext, participantContextId, keyPairId);
        keyPairService.rotateKeyPair(keyPairId, createSuccessor(oldKey, newKey), duration)
                .orElseThrow(exceptionMapper(KeyPairResource.class, keyPairId));
    }

    @POST
    @Path("/{keyPairId}/revoke")
    @RequiredScope("identity-api:keypairs:write")
    @Override
    public void revokeKeyPair(@PathParam("participantContextId") String participantContextId, @PathParam("keyPairId") String id, @Nullable KeyDescriptor newKey, @Context SecurityContext securityContext) {
        var oldKey = findAuthorized(securityContext, participantContextId, id);
        // a rotated key pair already got its successor when it was rotated, and revoking a revoked one has no effect
        var needsSuccessor = newKey != null || (oldKey.getState() != KeyPairState.ROTATED.code() && oldKey.getState() != KeyPairState.REVOKED.code());
        var newKeySpec = needsSuccessor ? createSuccessor(oldKey, newKey) : null;
        keyPairService.revokeKey(id, newKeySpec)
                .orElseThrow(exceptionMapper(KeyPairResource.class, id));
    }

    private KeyDescriptor createSuccessor(KeyPairResource oldKey, @Nullable KeyDescriptor requested) {
        var successor = successorFactory.create(oldKey, requested);
        keyDescriptorValidator.validate(successor).orElseThrow(ValidationFailureException::new);
        return successor;
    }

    /**
     * Looks for the key pair with the given ID for the given participant context, checking that the participant context has
     * access to that key pair.
     *
     * @param securityContext The web security context
     * @param participantContextId The ID of the participant context supposedly owning the key pair
     * @param id the ID of the Key Pair
     * @return Returns the {@link KeyPairResource}, or throws an exception if the key pair was not found or the requestor
     *         does not have access to it.
     */
    private KeyPairResource findAuthorized(SecurityContext securityContext, String participantContextId, String id) {
        authorizationService.authorize(securityContext, participantContextId, id, KeyPairResource.class).orElseThrow(exceptionMapper(KeyPairResource.class, id));

        var result = keyPairService.query(KeyPairResource.queryById(id).build())
                .orElseThrow(exceptionMapper(KeyPairResource.class, id));
        if (result.isEmpty()) {
            throw new ObjectNotFoundException(KeyPairResource.class, id);
        }
        if (result.size() > 1) {
            throw new EdcException("Expected only 1 result, but got %s".formatted(result.size()));
        }
        return result.iterator().next();
    }
}
