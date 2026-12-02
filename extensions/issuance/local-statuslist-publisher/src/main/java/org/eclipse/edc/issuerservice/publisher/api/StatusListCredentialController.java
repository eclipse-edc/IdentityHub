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

package org.eclipse.edc.issuerservice.publisher.api;

import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialUsage;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListCredentialUrl;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.web.spi.exception.InvalidRequestException;
import org.eclipse.edc.web.spi.exception.ObjectConflictException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.function.Supplier;

import static jakarta.ws.rs.core.MediaType.APPLICATION_JSON;

/**
 * Serves published status list credentials from the {@link CredentialStore}. A credential is looked up by its public URL,
 * which is the base URL, resolved for each request, plus the last path segment of the request. It is returned as
 * {@code application/vc+jwt}, or as JSON if the {@code Accept} header is {@code application/json}.
 */
@Path("{any:.*}")
public class StatusListCredentialController {
    private static final List<String> SUPPORTED_TYPES = List.of(APPLICATION_JSON, "application/vc+jwt", MediaType.WILDCARD);
    private final CredentialStore store;
    private final Monitor monitor;
    private final Supplier<ObjectMapper> mapper;
    private final Supplier<String> baseUrl;

    public StatusListCredentialController(CredentialStore store, Monitor monitor, Supplier<ObjectMapper> mapper, Supplier<String> baseUrl) {
        this.store = store;
        this.monitor = monitor;
        this.mapper = mapper;
        this.baseUrl = baseUrl;
    }

    @GET
    public Response resolveStatusListCredential(@HeaderParam("Accept") @DefaultValue(MediaType.WILDCARD) String acceptHeader,
                                                @Context ContainerRequestContext context) {

        if (!SUPPORTED_TYPES.contains(acceptHeader)) {
            return Response.status(Response.Status.UNSUPPORTED_MEDIA_TYPE)
                    .entity("Supported media types are: %s".formatted(SUPPORTED_TYPES))
                    .build();
        }

        var httpUrl = context.getUriInfo().getAbsolutePath();
        // status list credentials are identified by their public URL, which differs from the request URL behind a proxy
        var credentialId = StatusListCredentialUrl.createUrl(baseUrl.get(), StatusListCredentialUrl.extractIdFromUrl(httpUrl));

        var query = QuerySpec.Builder.newInstance()
                .filter(new Criterion("verifiableCredential.credential.id", "=", credentialId))
                .filter(new Criterion("metadata.published", "=", true))
                .filter(new Criterion("usage", "=", CredentialUsage.StatusList.toString()))
                .build();
        var statusListCredential = store.query(query)
                .orElseThrow(InvalidRequestException::new);

        if (statusListCredential.isEmpty()) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
        if (statusListCredential.size() > 1) {
            throw new ObjectConflictException("Multiple active status list credentials found for the same ID");
        }

        var selectedCredential = statusListCredential.iterator().next();

        var publicUrl = selectedCredential.getMetadata().get("publicUrl");
        if (!httpUrl.toString().equals(publicUrl)) {
            monitor.warning("The status list credential's public URL property is not equal to the request URL: '%s' <> '%s'"
                    .formatted(publicUrl, httpUrl));
        }
        var body = selectedCredential.getVerifiableCredential().rawVc();

        var contentType = "application/vc+jwt";
        if (acceptHeader.equals(APPLICATION_JSON)) {
            try {
                body = mapper.get().writeValueAsString(selectedCredential.getVerifiableCredential().credential());
                contentType = APPLICATION_JSON;
            } catch (JacksonException e) {
                throw new EdcException(e);
            }
        }

        return Response.ok()
                .header("Content-Type", contentType)
                .entity(body).build();
    }
}
