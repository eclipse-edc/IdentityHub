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
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListManagerRegistry;
import org.eclipse.edc.issuerservice.spi.issuance.generator.CredentialGeneratorRegistry;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Provider;
import org.eclipse.edc.runtime.metamodel.annotation.Setting;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.system.ServiceExtension;

import java.util.Arrays;
import java.util.List;

import static org.eclipse.edc.identityhub.protocols.dcp.issuer.DcpIssuerProfilesExtension.NAME;

/**
 * Provides the {@link DcpIssuerProfiles} of the issuer. It is an extension of its own, so that the services that
 * validate credential definitions against the profiles do not depend on the services of the DCP issuer, which in turn
 * depend on them.
 */
@Extension(NAME)
public class DcpIssuerProfilesExtension implements ServiceExtension {

    public static final String NAME = "DCP Issuer Profiles Extension";
    static final String ISSUER_PROFILES = "edc.issuer.dcp.profile";

    @Setting(description = "Comma-separated list of the DCP profiles the issuer supports, e.g. 'vc20-bssl/jwt' (VCDM 2.0 Bitstring Status List) " +
            "or 'vc11-sl2021/jwt' (VCDM 1.1 StatusList2021). Each credential definition has one of them, which determines the format " +
            "of its credentials and the kind of status list that holds their status. If omitted, all registered profiles that can be handled are supported.",
            key = ISSUER_PROFILES, required = false)
    private String profileNames;
    @Inject
    private DcpProfileRegistry profileRegistry;
    @Inject
    private CredentialGeneratorRegistry credentialGeneratorRegistry;
    @Inject
    private StatusListManagerRegistry statusListManagerRegistry;

    private DcpIssuerProfiles issuerProfiles;

    @Override
    public String name() {
        return NAME;
    }

    @Provider
    public DcpIssuerProfiles issuerProfiles() {
        if (issuerProfiles == null) {
            var configuredNames = configuredNames();
            var supported = profileRegistry.getProfiles().stream()
                    .filter(this::canHandle)
                    .filter(profile -> configuredNames.isEmpty() || configuredNames.contains(profile.name()))
                    .toList();
            issuerProfiles = new DcpIssuerProfiles(supported);
        }
        return issuerProfiles;
    }

    /**
     * Rejects a configured profile that is not registered, whose format cannot be generated, or whose status list type
     * has no status list manager, so that the runtime does not start with it. It does not start without any profile
     * either. Profiles can be registered by other extensions until now.
     */
    @Override
    public void prepare() {
        for (var allowedProfileName : configuredNames()) {
            var allowedProfile = profileRegistry.getProfile(allowedProfileName);
            if (allowedProfile == null) {
                throw new EdcException("The DCP profile '%s' is configured in '%s' but is not registered in the runtime. To register it, add an extension that calls 'DcpProfileRegistry.registerProfile()'."
                        .formatted(allowedProfileName, ISSUER_PROFILES));
            }
            if (!credentialGeneratorRegistry.supports(allowedProfile.format())) {
                throw new EdcException("The DCP profile '%s' is configured in '%s' but cannot be handled, because there is no credential generator for its VC format %s"
                        .formatted(allowedProfileName, ISSUER_PROFILES, allowedProfile.format()));
            }
            if (statusListManagerRegistry.getManager(allowedProfile.statusListType()) == null) {
                throw new EdcException("The DCP profile '%s' is configured in '%s' but cannot be handled, there is no status list manager for its status list type %s"
                        .formatted(allowedProfileName, ISSUER_PROFILES, allowedProfile.statusListType()));
            }
        }
        if (issuerProfiles().supported().isEmpty()) {
            throw new EdcException("There is no DCP profile the issuer can support");
        }
    }

    private List<String> configuredNames() {
        if (profileNames == null) {
            return List.of();
        }
        return Arrays.stream(profileNames.split(",")).map(String::trim).filter(name -> !name.isEmpty()).distinct().toList();
    }

    /**
     * Evaluates whether a certain profile can be handled, i.e. whether there is a credential generator for its format, and
     * a status list manager for its statuslist type
     *
     * @param profile the DCP Profile in question
     * @return true if can be handled, false otherwise
     */
    private boolean canHandle(DcpProfile profile) {
        return credentialGeneratorRegistry.supports(profile.format()) && statusListManagerRegistry.getManager(profile.statusListType()) != null;
    }
}
