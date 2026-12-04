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

package org.eclipse.edc.identityhub.protocols.dcp.issuer.spi;

import org.eclipse.edc.identityhub.protocols.dcp.spi.model.DcpProfile;
import org.eclipse.edc.spi.result.Result;
import org.jetbrains.annotations.Nullable;

import java.util.List;

import static java.util.stream.Collectors.joining;

/**
 * The <a href="https://eclipse-dataspace-dcp.github.io/decentralized-claims-protocol/HEAD/#profiles-of-the-decentralized-claims-protocol">DCP profiles</a>
 * the issuer supports. Each credential definition has one of them, which determines the format of its
 * credentials and the kind of status list that holds their status, e.g. a VCDM 1.1 StatusList2021 credential
 * ({@code vc11-sl2021/jwt}) or a VCDM 2.0 Bitstring Status List credential ({@code vc20-bssl/jwt}).
 * <p>
 * Other profiles than those listed in the DCP specification can be supported by extensions, which register the profile in their {@code initialize()}
 * method, a credential generator for its format and a status list manager for its status list type. The supported profiles are determined once, when
 * this is provided: profiles registered in the {@code DcpProfileRegistry} afterwards are not supported.
 *
 * @param supported All DCP profiles supported by this issuer.
 */
public record DcpIssuerProfiles(List<DcpProfile> supported) {

    /**
     * Resolves the supported profile with the given name. Without a name, the profile resolves only if it is the only
     * supported one.
     *
     * @param name The name of the profile to resolve. Can be null if only one profile is supported.
     * @return the profile, or a failure if no supported profile has that name, or no name is given and there is not
     *         exactly one supported profile
     */
    public Result<DcpProfile> resolve(@Nullable String name) {
        if (name == null) {
            if (supported.size() == 1) {
                return Result.success(supported.get(0));
            }
            return Result.failure("A DCP profile name must be given, as the issuer supports %d: [%s]"
                    .formatted(supported.size(), supported.stream().map(DcpProfile::name).collect(joining(","))));
        }
        return supported.stream()
                .filter(profile -> profile.name().equals(name))
                .findFirst()
                .map(Result::success)
                .orElseGet(() -> Result.failure("The DCP profile '%s' is not supported by the issuer".formatted(name)));
    }
}
