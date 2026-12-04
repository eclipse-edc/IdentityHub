/*
 *  Copyright (c) 2026 Metaform Systems Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems Inc. - initial API and implementation
 *
 */

package org.eclipse.edc.identityhub.protocols.dcp.issuer;

import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerProfiles;
import org.eclipse.edc.identityhub.protocols.dcp.spi.DcpProfileRegistry;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.DcpProfile;
import org.eclipse.edc.spi.result.Result;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

import static java.util.stream.Collectors.joining;

/**
 * {@link DcpIssuerProfiles} that supports the configured profiles or, if none are configured, all registered profiles
 * that can be handled. The profiles are looked up in the {@link DcpProfileRegistry} on every call, as they can be
 * registered until the runtime starts.
 */
public class DcpIssuerProfilesImpl implements DcpIssuerProfiles {

    private final DcpProfileRegistry profileRegistry;
    private final List<String> configuredNames;
    private final Predicate<DcpProfile> canHandle;

    /**
     * Creates the profiles.
     *
     * @param profileRegistry the registry the profiles are looked up in
     * @param configuredNames the names of the supported profiles, or an empty list for all registered profiles that can
     *                        be handled
     * @param canHandle       whether a registered profile can be handled, i.e. its credentials can be generated and their
     *                        status can be kept
     */
    public DcpIssuerProfilesImpl(DcpProfileRegistry profileRegistry, List<String> configuredNames, Predicate<DcpProfile> canHandle) {
        this.profileRegistry = profileRegistry;
        this.configuredNames = List.copyOf(configuredNames);
        this.canHandle = canHandle;
    }

    @Override
    public List<DcpProfile> supported() {
        if (configuredNames.isEmpty()) {
            return profileRegistry.getProfiles().stream().filter(canHandle).toList();
        }
        return configuredNames.stream().map(profileRegistry::getProfile).filter(Objects::nonNull).toList();
    }

    @Override
    public Result<DcpProfile> resolve(@Nullable String name) {
        var supported = supported();
        if (name == null) {
            if (supported.size() == 1) {
                return Result.success(supported.get(0));
            }
            return Result.failure("A DCP profile must be given, as the issuer supports %d: [%s]"
                    .formatted(supported.size(), supported.stream().map(DcpProfile::name).collect(joining(","))));
        }
        var profile = profileRegistry.getProfile(name);
        if (profile == null) {
            return Result.failure("The DCP profile '%s' is not registered".formatted(name));
        }
        if (!supported.contains(profile)) {
            return Result.failure("The DCP profile '%s' is not supported by the issuer".formatted(name));
        }
        return Result.success(profile);
    }
}
