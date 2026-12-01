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

package org.eclipse.edc.identityhub.api;

import org.eclipse.edc.api.authorization.filter.ScopeBasedAccessFeature;
import org.eclipse.edc.identityhub.api.authentication.filter.ServicePrincipalAuthenticationFilter;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.webcontext.IdentityHubApiContext;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.spi.security.Vault;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.web.spi.WebService;

import static org.eclipse.edc.identityhub.api.IssuerAdminApiAuthenticationExtension.NAME;

/**
 * Registers the API key authentication of the Issuer Admin API: a {@link ServicePrincipalAuthenticationFilter} that
 * reads the participant context ID from the key in the {@code x-api-key} header and compares the key with the API token
 * that the {@link Vault} holds for that participant context, and the {@link ScopeBasedAccessFeature} that enforces the
 * scope each endpoint requires. The principal gets the scopes of its participant context; deactivated participant
 * contexts cannot authenticate.
 */
@Extension(NAME)
public class IssuerAdminApiAuthenticationExtension implements ServiceExtension {

    public static final String NAME = "Issuer Admin API Authentication Extension";
    @Inject
    private WebService webService;
    @Inject
    private IdentityHubParticipantContextService participantContextService;
    @Inject
    private Vault vault;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void initialize(ServiceExtensionContext context) {
        var alias = IdentityHubApiContext.ISSUERADMIN;
        webService.registerResource(alias, new ScopeBasedAccessFeature(context.getMonitor()));
        webService.registerResource(alias, new ServicePrincipalAuthenticationFilter(new ParticipantServicePrincipalResolver(participantContextService, vault, context.getMonitor())));
    }
}
