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
 *       Metaform Systems Inc. - multiple DCP profiles per issuer
 *
 */

package org.eclipse.edc.issuerservice.api.admin.credentialdefinition;

import org.eclipse.edc.api.auth.spi.AuthorizationService;
import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerProfiles;
import org.eclipse.edc.identityhub.protocols.dcp.spi.DcpProfileRegistry;
import org.eclipse.edc.identityhub.spi.webcontext.IdentityHubApiContext;
import org.eclipse.edc.issuerservice.api.admin.credentialdefinition.v1.unstable.DcpProfilesAdminApiController;
import org.eclipse.edc.issuerservice.api.admin.credentialdefinition.v1.unstable.IssuerCredentialDefinitionAdminApiController;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.CredentialDefinitionService;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialDefinition;
import org.eclipse.edc.participantcontext.spi.types.ParticipantResource;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.web.spi.WebService;

import static org.eclipse.edc.issuerservice.api.admin.credentialdefinition.IssuerCredentialDefinitionAdminApiExtension.NAME;

/**
 * Registers the {@link IssuerCredentialDefinitionAdminApiController} and the {@link DcpProfilesAdminApiController} on
 * the Issuer Admin API, and the
 * {@link CredentialDefinition} lookup function on the {@link AuthorizationService}.
 */
@Extension(value = NAME)
public class IssuerCredentialDefinitionAdminApiExtension implements ServiceExtension {

    public static final String NAME = "Issuer Service Credential Definition Admin API Extension";
    @Inject
    private WebService webService;
    @Inject
    private CredentialDefinitionService credentialDefinitionService;
    @Inject
    private AuthorizationService authorizationService;
    @Inject
    private DcpProfileRegistry profileRegistry;
    @Inject
    private DcpIssuerProfiles issuerProfiles;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void initialize(ServiceExtensionContext context) {
        authorizationService.addLookupFunction(CredentialDefinition.class, this::findById);
        var controller = new IssuerCredentialDefinitionAdminApiController(authorizationService, credentialDefinitionService);
        webService.registerResource(IdentityHubApiContext.ISSUERADMIN, controller);
        webService.registerResource(IdentityHubApiContext.ISSUERADMIN, new DcpProfilesAdminApiController(profileRegistry, issuerProfiles));
    }

    private ParticipantResource findById(String owner, String id) {

        var query = QuerySpec.Builder.newInstance()
                .filter(new Criterion("id", "=", id))
                .filter(new Criterion("participantContextId", "=", owner))
                .build();
        return credentialDefinitionService.queryCredentialDefinitions(query)
                .map(list -> list.stream().findFirst().orElse(null))
                .orElse(null);
    }
}
