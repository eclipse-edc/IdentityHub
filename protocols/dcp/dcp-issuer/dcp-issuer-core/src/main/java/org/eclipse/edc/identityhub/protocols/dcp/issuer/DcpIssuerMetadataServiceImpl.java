/*
 *  Copyright (c) 2025 Metaform Systems, Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems, Inc. - initial API and implementation
 *
 */

package org.eclipse.edc.identityhub.protocols.dcp.issuer;

import org.eclipse.edc.iam.verifiablecredentials.spi.model.presentationdefinition.PresentationDefinition;
import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerMetadataService;
import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerProfiles;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialObject;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.IssuerMetadata;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.CredentialDefinitionService;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialDefinition;
import org.eclipse.edc.spi.result.ServiceResult;

import java.util.Collection;
import java.util.List;

import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialObject.OFFER_REASON_REISSUE;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;


/**
 * {@link DcpIssuerMetadataService} that derives the metadata from the credential definitions of the participant
 * context. The DID of the participant context is the issuer. Definitions whose DCP profile the issuer does not support
 * are left out.
 */
public class DcpIssuerMetadataServiceImpl implements DcpIssuerMetadataService {

    private static final String BINDING_METHOD_DID_WEB = "did:web";

    private final CredentialDefinitionService credentialDefinitionService;

    private final DcpIssuerProfiles issuerProfiles;

    public DcpIssuerMetadataServiceImpl(CredentialDefinitionService credentialDefinitionService, DcpIssuerProfiles issuerProfiles) {
        this.credentialDefinitionService = credentialDefinitionService;
        this.issuerProfiles = issuerProfiles;
    }

    @Override
    public ServiceResult<IssuerMetadata> getIssuerMetadata(IdentityHubParticipantContext participantContext) {
        return credentialDefinitionService.queryCredentialDefinitions(queryByParticipantContextId(participantContext.getParticipantContextId()).build())
                .compose(credentialDefinitions -> createIssuerMetadata(participantContext, credentialDefinitions));
    }

    public ServiceResult<IssuerMetadata> createIssuerMetadata(IdentityHubParticipantContext participantContext, Collection<CredentialDefinition> credentialDefinitions) {
        var issuerMetadata = IssuerMetadata.Builder.newInstance().issuer(participantContext.getDid());
        for (var credentialDefinition : credentialDefinitions) {
            var credentialObject = toCredentialObject(credentialDefinition);
            if (credentialObject.failed()) {
                return credentialObject.mapFailure();
            }
            credentialObject.getContent().forEach(issuerMetadata::credentialSupported);
        }
        return ServiceResult.success(issuerMetadata.build());
    }

    /**
     * Creates the {@link CredentialObject} of the credential definition, with the ID and the DCP profile of the
     * definition. The list is empty if the issuer does not support the profile.
     */
    public ServiceResult<List<CredentialObject>> toCredentialObject(CredentialDefinition credentialDefinition) {

        var profile = issuerProfiles.resolve(credentialDefinition.getProfile());
        if (profile.failed()) {
            return ServiceResult.success(List.of());
        }
        var credentialObject = CredentialObject.Builder.newInstance()
                .id(credentialDefinition.getId())
                .credentialType(credentialDefinition.getCredentialType())
                .credentialSchema(credentialDefinition.getJsonSchemaUrl())
                .bindingMethod(BINDING_METHOD_DID_WEB)
                // §6.7 requires every CredentialObject in credentialsSupported to carry all OPTIONAL properties,
                // offerReason among them, even though metadata advertises what can be requested rather than
                // making an offer. Callers of the Credential Offer API supply the reason that actually applies.
                .offerReason(OFFER_REASON_REISSUE)
                .profile(profile.getContent().name())
                // clients cache CredentialObjects by id, so the policy must not change between two fetches. It
                // is derived from the definition instead of freshly generated.
                .issuancePolicy(PresentationDefinition.Builder.newInstance().id(credentialDefinition.getId()).build())
                .build();

        return ServiceResult.success(List.of(credentialObject));
    }


}
