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

package org.eclipse.edc.identityhub.api.configuration;

import org.eclipse.edc.api.auth.spi.AuthorizationService;
import org.eclipse.edc.identityhub.api.authorization.AllowAllAuthorizationService;
import org.eclipse.edc.identityhub.api.authorization.ApiScopeFilter;
import org.eclipse.edc.identityhub.spi.participantcontext.IssuerAdminApiScopes;
import org.eclipse.edc.runtime.metamodel.annotation.Configuration;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Provider;
import org.eclipse.edc.runtime.metamodel.annotation.Setting;
import org.eclipse.edc.runtime.metamodel.annotation.Settings;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.spi.system.apiversion.ApiVersionService;
import org.eclipse.edc.spi.system.apiversion.VersionRecord;
import org.eclipse.edc.spi.types.TypeManager;
import org.eclipse.edc.web.spi.WebService;
import org.eclipse.edc.web.spi.configuration.PortMapping;
import org.eclipse.edc.web.spi.configuration.PortMappingRegistry;
import tools.jackson.databind.DeserializationFeature;

import java.io.IOException;
import java.util.stream.Stream;

import static org.eclipse.edc.identityhub.api.configuration.IssuerAdminApiConfigurationExtension.NAME;
import static org.eclipse.edc.identityhub.spi.webcontext.IdentityHubApiContext.ISSUERADMIN;

/**
 * Configures the web context of the Issuer Admin API: registers its port mapping, its API version records, the
 * {@link JsonMapperProvider} and an {@link ApiScopeFilter} that narrows the scopes of a principal to those of the
 * {@code issuer-admin-api} namespace. Provides the {@link AllowAllAuthorizationService} as default
 * {@link AuthorizationService}.
 */
@Extension(value = NAME)
public class IssuerAdminApiConfigurationExtension implements ServiceExtension {

    public static final String NAME = "Issuer Admin API Configuration Extension";
    private static final String API_VERSION_JSON_FILE = "issuer-admin-api-version.json";

    @Configuration
    private IdentityApiConfiguration apiConfiguration;

    @Inject
    private TypeManager typeManager;
    @Inject
    private PortMappingRegistry portMappingRegistry;
    @Inject
    private ApiVersionService apiVersionService;
    @Inject
    private WebService webService;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void initialize(ServiceExtensionContext context) {
        portMappingRegistry.register(new PortMapping(ISSUERADMIN, apiConfiguration.port(), apiConfiguration.path()));
        webService.registerResource(ISSUERADMIN, new ApiScopeFilter(IssuerAdminApiScopes.NAMESPACE));

        // TODO: this should be registered by default, upstream.
        webService.registerResource(ISSUERADMIN, new JsonMapperProvider(typeManager));

        registerVersionInfo(getClass().getClassLoader());
    }

    @Provider(isDefault = true)
    public AuthorizationService authorizationService(ServiceExtensionContext context) {
        return new AllowAllAuthorizationService(context.getMonitor(), "Issuer Admin API");
    }

    private void registerVersionInfo(ClassLoader resourceClassLoader) {
        try (var versionContent = resourceClassLoader.getResourceAsStream(API_VERSION_JSON_FILE)) {
            if (versionContent == null) {
                throw new EdcException("Version file not found or not readable.");
            }
            Stream.of(typeManager.getMapper()
                            .readerFor(VersionRecord[].class)
                            .with(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
                            .<VersionRecord[]>readValue(versionContent))
                    .forEach(vr -> apiVersionService.addRecord("issuer-admin-api", vr));
        } catch (IOException e) {
            throw new EdcException(e);
        }
    }

    @Settings
    record IdentityApiConfiguration(
            @Setting(key = "web.http." + ISSUERADMIN + ".port", description = "Port for " + ISSUERADMIN + " api context", defaultValue = 15152 + "")
            int port,
            @Setting(key = "web.http." + ISSUERADMIN + ".path", description = "Path for " + ISSUERADMIN + " api context", defaultValue = "/api/issuer")
            String path
    ) {

    }
}
