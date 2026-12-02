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

package org.eclipse.edc.issuerservice.publisher;

import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.issuerservice.publisher.api.StatusListCredentialController;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListCredentialPublisher;
import org.eclipse.edc.runtime.metamodel.annotation.Configuration;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Provider;
import org.eclipse.edc.runtime.metamodel.annotation.Setting;
import org.eclipse.edc.runtime.metamodel.annotation.Settings;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.system.Hostname;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.spi.types.TypeManager;
import org.eclipse.edc.web.spi.WebService;
import org.eclipse.edc.web.spi.configuration.PortMapping;
import org.eclipse.edc.web.spi.configuration.PortMappingRegistry;
import org.jetbrains.annotations.NotNull;

import static java.util.Optional.ofNullable;
import static org.eclipse.edc.spi.constants.CoreConstants.JSON_LD;


/**
 * Registers the {@link StatusListCredentialController} on the {@code statuslist} web context and provides the
 * {@link LocalCredentialPublisher} as default {@link StatusListCredentialPublisher}. The base URL of the status list
 * credentials is {@code edc.statuslist.callback.address} if set, otherwise it is built from the host name and the port
 * and path of the web context. It is resolved on each use, so the host name only needs to be known when a status list
 * is served or referenced.
 */
@Extension(value = LocalStatusListCredentialPublisherExtension.NAME)
public class LocalStatusListCredentialPublisherExtension implements ServiceExtension {
    public static final String NAME = "IssuerService Default Services Extension";
    private static final String STATUS_LIST = "statuslist";
    private static final String CALLBACK_ADDRESS_SETTING = "edc.statuslist.callback.address";

    @Inject
    private CredentialStore store;

    @Inject
    private PortMappingRegistry portMappingRegistry;

    @Inject
    private Hostname hostname;

    @Inject
    private WebService webServer;

    @Inject
    private Monitor monitor;

    @Inject
    private TypeManager typeManager;

    @Configuration
    private StatusListCredentialEndpointConfig config;

    @Setting(description = "Configures endpoint for reaching the StatusList API.", key = CALLBACK_ADDRESS_SETTING, required = false)
    private String callbackAddress;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void initialize(ServiceExtensionContext context) {
        portMappingRegistry.register(new PortMapping(STATUS_LIST, config.port(), config.path()));

        webServer.registerResource(STATUS_LIST, new StatusListCredentialController(store, monitor, () -> typeManager.getMapper(JSON_LD), this::baseUrl));

        // holders fetch the status lists from this address to check the status of their credentials. Over plain HTTP,
        // anybody on the path can replace a status list
        if (callbackAddress == null) {
            monitor.warning("Status list credentials are published at 'http://<host name>:%s%s', which does not use https. Set '%s' to an https address."
                    .formatted(config.port(), config.path(), CALLBACK_ADDRESS_SETTING));
        } else if (!callbackAddress.startsWith("https://")) {
            monitor.warning("Status list credentials are published at '%s', which does not use https. Set '%s' to an https address."
                    .formatted(callbackAddress, CALLBACK_ADDRESS_SETTING));
        }
    }

    @Provider(isDefault = true)
    public StatusListCredentialPublisher createInMemoryStatusListCredentialPublisher() {
        return new LocalCredentialPublisher(this::baseUrl);
    }

    private @NotNull String baseUrl() {
        return ofNullable(callbackAddress).orElseGet(() -> "http://%s:%s%s".formatted(hostname.get(), config.port(), config.path()));
    }

    @Settings
    record StatusListCredentialEndpointConfig(
            @Setting(key = "web.http.statuslist.port", defaultValue = "9999", description = "Port of the status list credential web endpoint")
            int port,
            @Setting(key = "web.http.statuslist.path", defaultValue = "/statuslist", description = "Port of the status list credential web endpoint")
            String path
    ) {
    }
}
