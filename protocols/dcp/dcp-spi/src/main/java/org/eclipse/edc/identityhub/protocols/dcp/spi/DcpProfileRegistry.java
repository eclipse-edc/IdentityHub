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

package org.eclipse.edc.identityhub.protocols.dcp.spi;

import org.eclipse.edc.identityhub.protocols.dcp.spi.model.DcpProfile;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Registry for {@link DcpProfile} entries. Each extension, that implements a DCP profile, must register it here.
 * To implement a DCP profile, three things must be selected:
 * <ul>
 *     <li>a Verifiable Credential Data Model: currently, VC DataModel 1.1 and VC DataModel 2.0 are available</li>
 *     <li>a Status List implementation. Currently, StatusList2021 and BitStringStatusList are available, see {@link org.eclipse.edc.issuerservice.credentials.statuslist.bitstring.StatusListType}</li>
 *     <li>a proof format. Usually, VC data models define several proof formats, for example "jwt" or "jose"</li>
 * </ul>
 * Profiles also require a name which should hint at the combination of the selected things, for example "vc20-bssl/jose".
 *
 *
 * @see DcpProfile
 *
 */
public interface DcpProfileRegistry {

    /**
     * Registers a profile under its name. A profile registered under the same name is replaced. The built-in profiles are
     * registered when the registry is created, other profiles must be registered in
     * {@link ServiceExtension#initialize(org.eclipse.edc.spi.system.ServiceExtensionContext)}.
     */
    void registerProfile(DcpProfile profile);

    /**
     * Returns all registered profiles, in the order they were first registered.
     */
    List<DcpProfile> getProfiles();

    /**
     * Returns the profile registered under the given name, or {@code null} if there is none.
     */
    @Nullable
    DcpProfile getProfile(String name);
}
