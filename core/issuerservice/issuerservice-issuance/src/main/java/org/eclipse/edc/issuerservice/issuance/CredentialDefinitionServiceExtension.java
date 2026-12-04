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

package org.eclipse.edc.issuerservice.issuance;

import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerProfiles;
import org.eclipse.edc.issuerservice.issuance.credentialdefinition.CredentialDefinitionServiceImpl;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.CredentialDefinitionService;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.store.CredentialDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.rule.CredentialRuleDefinitionValidatorRegistry;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Provider;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.transaction.spi.TransactionContext;

import static org.eclipse.edc.issuerservice.issuance.CredentialDefinitionServiceExtension.NAME;

/**
 * Provides the {@link CredentialDefinitionService}. It is an extension of its own, because it needs the
 * {@link DcpIssuerProfiles}, which in turn need the credential generators of the {@link IssuanceServicesExtension}.
 */
@Extension(NAME)
public class CredentialDefinitionServiceExtension implements ServiceExtension {

    public static final String NAME = "IssuerService Credential Definition Service Extension";

    @Inject
    private TransactionContext transactionContext;
    @Inject
    private CredentialDefinitionStore store;
    @Inject
    private AttestationDefinitionStore attestationDefinitionStore;
    @Inject
    private CredentialRuleDefinitionValidatorRegistry ruleDefinitionValidatorRegistry;
    @Inject
    private DcpIssuerProfiles issuerProfiles;

    @Override
    public String name() {
        return NAME;
    }

    @Provider
    public CredentialDefinitionService credentialDefinitionService() {
        return new CredentialDefinitionServiceImpl(transactionContext, store, attestationDefinitionStore, ruleDefinitionValidatorRegistry, issuerProfiles);
    }
}
