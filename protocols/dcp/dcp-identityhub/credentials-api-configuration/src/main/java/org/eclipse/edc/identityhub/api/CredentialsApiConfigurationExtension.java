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

import org.eclipse.edc.identityhub.web.RequestBodySizeLimitFilter;
import org.eclipse.edc.jsonld.spi.JsonLd;
import org.eclipse.edc.runtime.metamodel.annotation.Configuration;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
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

import static org.eclipse.edc.iam.decentralizedclaims.spi.DcpConstants.DSPACE_DCP_V_1_0_CONTEXT;
import static org.eclipse.edc.identityhub.api.CredentialsApiConfigurationExtension.NAME;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.DcpConstants.DCP_SCOPE_V_1_0;
import static org.eclipse.edc.identityhub.spi.webcontext.IdentityHubApiContext.CREDENTIALS;

/**
 * Configures the {@code credentials} web context: registers its port mapping and a {@link RequestBodySizeLimitFilter},
 * registers the DCP v1.0 JSON-LD context for the {@code dcp-api:v1.0} scope and adds the version records from
 * {@code credentials-api-version.json} to the {@link ApiVersionService}.
 */
@Extension(value = NAME)
public class CredentialsApiConfigurationExtension implements ServiceExtension {

    public static final String NAME = "Storage API Extension";
    private static final String API_VERSION_JSON_FILE = "credentials-api-version.json";

    @Configuration
    private CredentialsApiConfiguration apiConfiguration;
    @Inject
    private JsonLd jsonLd;
    @Inject
    private TypeManager typeManager;
    @Inject
    private ApiVersionService apiVersionService;
    @Inject
    private PortMappingRegistry portMappingRegistry;
    @Inject
    private WebService webService;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void initialize(ServiceExtensionContext context) {

        portMappingRegistry.register(new PortMapping(CREDENTIALS, apiConfiguration.port(), apiConfiguration.path()));
        webService.registerResource(CREDENTIALS, new RequestBodySizeLimitFilter(apiConfiguration.maxBodySize()));
        jsonLd.registerContext(DSPACE_DCP_V_1_0_CONTEXT, DCP_SCOPE_V_1_0);
        registerVersionInfo(getClass().getClassLoader());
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
                    .forEach(vr -> apiVersionService.addRecord("credentials", vr));
        } catch (IOException e) {
            throw new EdcException(e);
        }
    }

    @Settings
    record CredentialsApiConfiguration(
            @Setting(key = "web.http." + CREDENTIALS + ".port", description = "Port for " + CREDENTIALS + " api context", defaultValue = 13131 + "")
            int port,
            @Setting(key = "web.http." + CREDENTIALS + ".path", description = "Path for " + CREDENTIALS + " api context", defaultValue = "/api/credentials")
            String path,
            @Setting(key = "web.http." + CREDENTIALS + ".maxbodysize", description = "Maximum size in bytes of request bodies accepted by the " + CREDENTIALS + " api context. Larger requests are rejected with 413.",
                    defaultValue = RequestBodySizeLimitFilter.DEFAULT_MAX_REQUEST_BODY_SIZE + "")
            long maxBodySize
    ) {

    }

}
