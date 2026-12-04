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

import org.eclipse.edc.boot.system.injection.ObjectFactory;
import org.eclipse.edc.identityhub.protocols.dcp.spi.DcpProfileRegistry;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.DcpProfile;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListManagerRegistry;
import org.eclipse.edc.issuerservice.spi.issuance.generator.CredentialGeneratorRegistry;
import org.eclipse.edc.junit.extensions.DependencyInjectionExtension;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.spi.system.configuration.ConfigFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat.VC1_0_JWT;
import static org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat.VC2_0_JOSE;
import static org.eclipse.edc.identityhub.protocols.dcp.issuer.DcpIssuerProfilesExtension.ISSUER_PROFILES;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(DependencyInjectionExtension.class)
class DcpIssuerProfilesExtensionTest {

    private static final DcpProfile VC20 = new DcpProfile("vc20-bssl/jwt", VC2_0_JOSE, "BitstringStatusListEntry");
    private static final DcpProfile VC11 = new DcpProfile("vc11-sl2021/jwt", VC1_0_JWT, "StatusList2021Entry");

    private final DcpProfileRegistry profileRegistry = mock();
    private final CredentialGeneratorRegistry credentialGeneratorRegistry = mock();
    private final StatusListManagerRegistry statusListManagerRegistry = mock();

    @BeforeEach
    void setUp(ServiceExtensionContext context) {
        context.registerService(DcpProfileRegistry.class, profileRegistry);
        context.registerService(CredentialGeneratorRegistry.class, credentialGeneratorRegistry);
        context.registerService(StatusListManagerRegistry.class, statusListManagerRegistry);
        when(profileRegistry.getProfiles()).thenReturn(List.of(VC20, VC11));
        when(profileRegistry.getProfile(VC20.name())).thenReturn(VC20);
        when(profileRegistry.getProfile(VC11.name())).thenReturn(VC11);
        when(credentialGeneratorRegistry.supports(any())).thenReturn(true);
        when(statusListManagerRegistry.getManager(any())).thenReturn(mock());
    }

    @Test
    void issuerProfiles_whenNotConfigured_shouldSupportAllRegisteredProfiles(ObjectFactory factory) {
        var extension = factory.constructInstance(DcpIssuerProfilesExtension.class);

        extension.prepare();

        assertThat(extension.issuerProfiles().supported()).containsExactly(VC20, VC11);
    }

    @Test
    void issuerProfiles_whenNotConfigured_shouldLeaveOutProfilesThatCannotBeHandled(ObjectFactory factory) {
        when(statusListManagerRegistry.getManager(VC11.statusListType())).thenReturn(null);
        var extension = factory.constructInstance(DcpIssuerProfilesExtension.class);

        extension.prepare();

        assertThat(extension.issuerProfiles().supported()).containsExactly(VC20);
    }

    @Test
    void issuerProfiles_shouldBeConfigurableAsList(ServiceExtensionContext context, ObjectFactory factory) {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(ISSUER_PROFILES, " vc11-sl2021/jwt , vc20-bssl/jwt,")));
        var extension = factory.constructInstance(DcpIssuerProfilesExtension.class);

        extension.prepare();

        assertThat(extension.issuerProfiles().supported()).containsExactly(VC20, VC11);
    }

    @Test
    void issuerProfiles_shouldBeRestrictableToOneProfile(ServiceExtensionContext context, ObjectFactory factory) {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(ISSUER_PROFILES, VC11.name())));
        var extension = factory.constructInstance(DcpIssuerProfilesExtension.class);

        extension.prepare();

        assertThat(extension.issuerProfiles().supported()).containsExactly(VC11);
        assertThat(extension.issuerProfiles().resolve(null).getContent()).isEqualTo(VC11);
    }

    @Test
    void prepare_whenProfileNotRegistered_shouldFail(ServiceExtensionContext context, ObjectFactory factory) {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(ISSUER_PROFILES, "vc20-bssl/jwt,vc99-unknown/jwt")));
        var extension = factory.constructInstance(DcpIssuerProfilesExtension.class);

        assertThatThrownBy(extension::prepare).isInstanceOf(EdcException.class).hasMessageContaining("'vc99-unknown/jwt'");
    }

    @Test
    void prepare_whenFormatOfProfileCannotBeGenerated_shouldFail(ServiceExtensionContext context, ObjectFactory factory) {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(ISSUER_PROFILES, VC20.name())));
        when(credentialGeneratorRegistry.supports(VC2_0_JOSE)).thenReturn(false);
        var extension = factory.constructInstance(DcpIssuerProfilesExtension.class);

        assertThatThrownBy(extension::prepare).isInstanceOf(EdcException.class).hasMessageContaining("VC2_0_JOSE");
    }

    @Test
    void prepare_whenStatusListTypeOfProfileHasNoManager_shouldFail(ServiceExtensionContext context, ObjectFactory factory) {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(ISSUER_PROFILES, VC20.name())));
        when(statusListManagerRegistry.getManager("BitstringStatusListEntry")).thenReturn(null);
        var extension = factory.constructInstance(DcpIssuerProfilesExtension.class);

        assertThatThrownBy(extension::prepare).isInstanceOf(EdcException.class)
                .hasMessageContaining("'vc20-bssl/jwt'").hasMessageContaining("BitstringStatusListEntry");
    }

    @Test
    void prepare_whenNoProfileCanBeHandled_shouldFail(ObjectFactory factory) {
        when(credentialGeneratorRegistry.supports(any())).thenReturn(false);
        var extension = factory.constructInstance(DcpIssuerProfilesExtension.class);

        assertThatThrownBy(extension::prepare).isInstanceOf(EdcException.class).hasMessageContaining("no DCP profile");
    }

    @Test
    void prepare_whenProfilesCanBeHandled_shouldSucceed(ObjectFactory factory) {
        var extension = factory.constructInstance(DcpIssuerProfilesExtension.class);

        assertThatNoException().isThrownBy(extension::prepare);
    }
}
