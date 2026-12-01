/*
 *  Copyright (c) 2025 Think-it GmbH
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Think-it GmbH - initial API and implementation
 *
 */

package org.eclipse.edc.issuerservice.issuance.attestation.holder;

import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionValidatorRegistry;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationSourceFactoryRegistry;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.validator.spi.ValidationResult;

/**
 * Registers the {@link HolderAttestationFactory} for attestations of type {@code holder}, together with a validator that
 * accepts every definition of that type.
 */
@Extension(HolderAttestationExtension.NAME)
public class HolderAttestationExtension implements ServiceExtension {

    public static final String NAME = "Holder Attestation";

    @Inject
    private AttestationSourceFactoryRegistry factoryRegistry;
    @Inject
    private AttestationDefinitionValidatorRegistry validatorRegistry;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void initialize(ServiceExtensionContext context) {
        validatorRegistry.registerValidator("holder", attestationDefinition -> ValidationResult.success());
        factoryRegistry.registerFactory("holder", new HolderAttestationFactory());
    }

}
