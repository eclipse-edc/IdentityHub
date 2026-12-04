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

/**
 * The <a href="https://eclipse-dataspace-dcp.github.io/decentralized-claims-protocol/HEAD/#profiles-of-the-decentralized-claims-protocol">DCP profiles</a>
 * the issuer supports, as configured. Each credential definition has one of them, which determines the format of its
 * credentials and the kind of status list that holds their status, e.g. a VCDM 1.1 StatusList2021 credential
 * ({@code vc11-sl2021/jwt}) or a VCDM 2.0 Bitstring Status List credential ({@code vc20-bssl/jwt}).
 * <p>
 * The runtime does not start with a profile that is not registered, or that it cannot handle. Other profiles than those
 * of DCP can be supported by extensions, which register the profile, a credential generator for its format and a status
 * list manager for its status list type.
 */
public interface DcpIssuerProfiles {

    /**
     * The supported profiles.
     */
    List<DcpProfile> supported();

    /**
     * Resolves the profile with the given name. Without a name, the profile resolves only if it is the only supported
     * one.
     *
     * @return the profile, or a failure if there is no profile with that name, it is not supported, or no name is given
     *         and there is not exactly one supported profile
     */
    Result<DcpProfile> resolve(@Nullable String name);
}
