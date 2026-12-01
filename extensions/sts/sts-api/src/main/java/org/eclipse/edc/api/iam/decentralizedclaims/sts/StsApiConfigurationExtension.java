/*
 *  Copyright (c) 2023 Bayerische Motoren Werke Aktiengesellschaft (BMW AG)
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Bayerische Motoren Werke Aktiengesellschaft (BMW AG) - initial API and implementation
 *
 */

package org.eclipse.edc.api.iam.decentralizedclaims.sts;

import org.eclipse.edc.identityhub.spi.webcontext.IdentityHubApiContext;
import org.eclipse.edc.runtime.metamodel.annotation.Configuration;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Setting;
import org.eclipse.edc.runtime.metamodel.annotation.Settings;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.spi.system.apiversion.ApiVersionService;
import org.eclipse.edc.spi.system.apiversion.VersionRecord;
import org.eclipse.edc.spi.types.TypeManager;
import org.eclipse.edc.web.jetty.JettyService;
import org.eclipse.edc.web.spi.configuration.PortMapping;
import org.eclipse.edc.web.spi.configuration.PortMappingRegistry;
import tools.jackson.databind.DeserializationFeature;

import java.io.IOException;
import java.util.stream.Stream;

/**
 * Configures the {@link IdentityHubApiContext#STS} web context from the {@code web.http.sts.*} settings: registers its
 * port mapping, binds it to the configured host, if any, and registers the versions of the STS API with the
 * {@link ApiVersionService}.
 */
@Extension(value = StsApiConfigurationExtension.NAME)
public class StsApiConfigurationExtension implements ServiceExtension {

    public static final String NAME = "Secure Token Service API configuration";
    static final int DEFAULT_STS_PORT = 9292;
    static final String DEFAULT_STS_PATH = "/api/sts";

    private static final String API_VERSION_JSON_FILE = "sts-api-version.json";

    @Configuration
    private StsApiConfiguration apiConfiguration;
    @Inject
    private PortMappingRegistry portMappingRegistry;
    @Inject
    private TypeManager typeManager;
    @Inject
    private ApiVersionService apiVersionService;
    @Inject(required = false)
    private JettyService jettyService;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void initialize(ServiceExtensionContext context) {
        portMappingRegistry.register(new PortMapping(IdentityHubApiContext.STS, apiConfiguration.port(), apiConfiguration.path()));
        bindHost(apiConfiguration.host(), context.getMonitor());
        registerVersionInfo(getClass().getClassLoader());
    }

    private void bindHost(String host, Monitor monitor) {
        if (host == null) {
            return;
        }
        if (jettyService == null) {
            monitor.warning("The %s API cannot be bound to host '%s', because the runtime does not use Jetty. It listens on all network interfaces.".formatted(IdentityHubApiContext.STS, host));
            return;
        }
        jettyService.addConnectorConfigurationCallback(connector -> {
            if (IdentityHubApiContext.STS.equals(connector.getName())) {
                connector.setHost(host);
            }
        });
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
                    .forEach(vr -> apiVersionService.addRecord(IdentityHubApiContext.STS, vr));
        } catch (IOException e) {
            throw new EdcException(e);
        }
    }

    @Settings
    record StsApiConfiguration(
            @Setting(key = "web.http." + IdentityHubApiContext.STS + ".port", description = "Port for " + IdentityHubApiContext.STS + " api context", defaultValue = DEFAULT_STS_PORT + "")
            int port,
            @Setting(key = "web.http." + IdentityHubApiContext.STS + ".path", description = "Path for " + IdentityHubApiContext.STS + " api context", defaultValue = DEFAULT_STS_PATH)
            String path,
            @Setting(key = "web.http." + IdentityHubApiContext.STS + ".host", required = false,
                    description = "Host name or IP address of the network interface the " + IdentityHubApiContext.STS + " api context listens on. Listens on all interfaces if not set.")
            String host
    ) {

    }
}
