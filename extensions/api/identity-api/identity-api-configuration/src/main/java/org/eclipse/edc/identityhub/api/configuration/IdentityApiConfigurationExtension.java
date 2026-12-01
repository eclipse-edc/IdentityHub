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

package org.eclipse.edc.identityhub.api.configuration;

import org.eclipse.edc.api.auth.spi.AuthorizationService;
import org.eclipse.edc.identityhub.api.authorization.AllowAllAuthorizationService;
import org.eclipse.edc.identityhub.api.authorization.ApiScopeFilter;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityApiScopes;
import org.eclipse.edc.identityhub.spi.webcontext.IdentityHubApiContext;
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

import static org.eclipse.edc.identityhub.api.configuration.IdentityApiConfigurationExtension.NAME;
import static org.eclipse.edc.identityhub.spi.webcontext.IdentityHubApiContext.IDENTITY;

/**
 * Configures the web context of the Identity API: registers its port mapping, its API version records and an
 * {@link ApiScopeFilter} that narrows the scopes of a principal to those of the {@code identity-api} namespace.
 * Provides the {@link AllowAllAuthorizationService} as default {@link AuthorizationService}.
 */
@Extension(value = NAME)
public class IdentityApiConfigurationExtension implements ServiceExtension {

    public static final String NAME = "Identity API Extension";
    private static final String API_VERSION_JSON_FILE = "identity-api-version.json";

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
        portMappingRegistry.register(new PortMapping(IDENTITY, apiConfiguration.port(), apiConfiguration.path()));
        webService.registerResource(IDENTITY, new ApiScopeFilter(IdentityApiScopes.NAMESPACE));

        registerVersionInfo(getClass().getClassLoader());
    }

    @Provider(isDefault = true)
    public AuthorizationService authorizationService(ServiceExtensionContext context) {
        return new AllowAllAuthorizationService(context.getMonitor(), "Identity API");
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
                    .forEach(vr -> apiVersionService.addRecord(IdentityHubApiContext.IDENTITY, vr));
        } catch (IOException e) {
            throw new EdcException(e);
        }
    }

    @Settings
    record IdentityApiConfiguration(
            @Setting(key = "web.http." + IDENTITY + ".port", description = "Port for " + IDENTITY + " api context", defaultValue = 15151 + "")
            int port,
            @Setting(key = "web.http." + IDENTITY + ".path", description = "Path for " + IDENTITY + " api context", defaultValue = "/api/identity")
            String path
    ) {

    }
}
