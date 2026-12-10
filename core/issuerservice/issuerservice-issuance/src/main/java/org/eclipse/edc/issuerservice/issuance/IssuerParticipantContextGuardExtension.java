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

import org.eclipse.edc.identityhub.spi.participantcontext.ParticipantContextGuardRegistry;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.issuerservice.issuance.participant.IssuerParticipantContextGuard;
import org.eclipse.edc.issuerservice.spi.holder.store.HolderStore;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.store.CredentialDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.process.store.IssuanceProcessStore;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.transaction.spi.TransactionContext;

import static org.eclipse.edc.issuerservice.issuance.IssuerParticipantContextGuardExtension.NAME;

/**
 * Registers the {@link IssuerParticipantContextGuard}, which keeps issuers with ongoing issuance processes from being
 * deleted, and participant contexts from being created with the ID of a deleted issuer whose data still exists.
 */
@Extension(value = NAME)
public class IssuerParticipantContextGuardExtension implements ServiceExtension {

    public static final String NAME = "Issuer Participant Context Guard Extension";

    @Inject
    private ParticipantContextGuardRegistry guardRegistry;
    @Inject
    private IssuanceProcessStore issuanceProcessStore;
    @Inject
    private HolderStore holderStore;
    @Inject
    private AttestationDefinitionStore attestationDefinitionStore;
    @Inject
    private CredentialDefinitionStore credentialDefinitionStore;
    @Inject
    private CredentialStore credentialStore;
    @Inject
    private TransactionContext transactionContext;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void initialize(ServiceExtensionContext context) {
        guardRegistry.register(new IssuerParticipantContextGuard(issuanceProcessStore, holderStore, attestationDefinitionStore,
                credentialDefinitionStore, credentialStore, transactionContext));
    }
}
