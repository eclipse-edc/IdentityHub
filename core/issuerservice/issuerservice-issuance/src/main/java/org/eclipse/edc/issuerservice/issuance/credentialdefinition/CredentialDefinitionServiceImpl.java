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

package org.eclipse.edc.issuerservice.issuance.credentialdefinition;

import org.eclipse.edc.iam.verifiablecredentials.spi.VcConstants;
import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerProfiles;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.DcpProfile;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.CredentialDefinitionService;
import org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.store.CredentialDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.model.AttestationDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.MappingDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.rule.CredentialRuleDefinitionValidatorRegistry;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.eclipse.edc.validator.spi.ValidationResult;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

import static org.eclipse.edc.issuerservice.issuance.generator.Constants.W3C_CREDENTIALS_URL_V2;
import static org.eclipse.edc.spi.result.ServiceResult.from;

/**
 * {@link CredentialDefinitionService} that keeps credential definitions in the {@link CredentialDefinitionStore} and
 * runs every operation in a transaction. The DCP profile of a new definition must be one the issuer supports.
 * Without a profile, it gets the only one the issuer supports. The profile of a definition cannot be
 * changed. A definition is only created or updated if its mappings do not write to
 * properties that the issuer sets itself, its additional contexts are absolute URIs other than the base contexts of the
 * VC Data Model, its attestation definitions exist in the same participant context, and its rules pass the
 * {@link CredentialRuleDefinitionValidatorRegistry}.
 */
public class CredentialDefinitionServiceImpl implements CredentialDefinitionService {
    /**
     * Properties of the credential that the issuer sets itself, which mappings may not write to.
     */
    private static final Set<String> RESERVED_OUTPUTS = Set.of("@context", "id", "type", "issuer", "issuanceDate", "validFrom",
            "expirationDate", "validUntil", "credentialStatus", "proof");

    /**
     * The base contexts of the VC Data Model. The credential generator sets the one of the issued format.
     */
    private static final Set<String> BASE_CONTEXTS = Set.of(VcConstants.W3C_CREDENTIALS_URL, W3C_CREDENTIALS_URL_V2);

    private final TransactionContext transactionContext;
    private final CredentialDefinitionStore credentialDefinitionStore;
    private final AttestationDefinitionStore attestationDefinitionStore;
    private final CredentialRuleDefinitionValidatorRegistry ruleDefinitionValidatorRegistry;
    private final DcpIssuerProfiles issuerProfiles;

    public CredentialDefinitionServiceImpl(TransactionContext transactionContext,
                                           CredentialDefinitionStore credentialDefinitionStore,
                                           AttestationDefinitionStore attestationDefinitionStore,
                                           CredentialRuleDefinitionValidatorRegistry ruleDefinitionValidatorRegistry,
                                           DcpIssuerProfiles issuerProfiles) {
        this.transactionContext = transactionContext;
        this.credentialDefinitionStore = credentialDefinitionStore;
        this.attestationDefinitionStore = attestationDefinitionStore;
        this.ruleDefinitionValidatorRegistry = ruleDefinitionValidatorRegistry;
        this.issuerProfiles = issuerProfiles;
    }

    @Override
    public ServiceResult<Void> createCredentialDefinition(CredentialDefinition credentialDefinition) {
        return transactionContext.execute(() -> internalCreate(credentialDefinition));

    }

    @Override
    public ServiceResult<Void> deleteCredentialDefinition(String participantContextId, String credentialDefinitionId) {
        return transactionContext.execute(() -> from(credentialDefinitionStore.deleteById(participantContextId, credentialDefinitionId)));
    }

    @Override
    public ServiceResult<Void> updateCredentialDefinition(CredentialDefinition credentialDefinition) {
        return transactionContext.execute(() -> internalUpdate(credentialDefinition));
    }

    @Override
    public ServiceResult<Collection<CredentialDefinition>> queryCredentialDefinitions(QuerySpec querySpec) {
        return transactionContext.execute(() -> from(credentialDefinitionStore.query(querySpec)));

    }

    @Override
    public ServiceResult<CredentialDefinition> findCredentialDefinitionById(String participantContextId, String credentialDefinitionId) {
        return transactionContext.execute(() -> from(credentialDefinitionStore.findById(participantContextId, credentialDefinitionId)));

    }

    private ServiceResult<Void> internalCreate(CredentialDefinition credentialDefinition) {
        return resolveProfile(credentialDefinition)
                .compose(profile -> applyProfile(credentialDefinition, profile))
                .compose(u -> validateMappings(credentialDefinition))
                .compose(u -> validateAdditionalContext(credentialDefinition))
                .compose(u -> validateAttestations(credentialDefinition))
                .compose(u -> validateRules(credentialDefinition))
                .compose(u -> from(credentialDefinitionStore.create(credentialDefinition)));
    }

    private ServiceResult<Void> internalUpdate(CredentialDefinition credentialDefinition) {
        return validateMappings(credentialDefinition)
                .compose(u -> validateAdditionalContext(credentialDefinition))
                .compose(u -> validateAttestations(credentialDefinition))
                .compose(u -> validateRules(credentialDefinition))
                .compose(u -> from(credentialDefinitionStore.findById(credentialDefinition.getParticipantContextId(), credentialDefinition.getId())))
                .compose(existing -> keepProfile(credentialDefinition, existing))
                .compose(u -> from(credentialDefinitionStore.update(credentialDefinition)));
    }

    private ServiceResult<DcpProfile> resolveProfile(CredentialDefinition credentialDefinition) {
        var profile = issuerProfiles.resolve(credentialDefinition.getProfile());
        if (profile.failed()) {
            return ServiceResult.badRequest(profile.getFailureDetail());
        }
        return ServiceResult.success(profile.getContent());
    }

    private ServiceResult<Void> applyProfile(CredentialDefinition credentialDefinition, DcpProfile profile) {
        credentialDefinition.toBuilder().profile(profile.name()).build();
        return ServiceResult.success();
    }

    /**
     * Keeps the profile of the existing definition. A definition without a profile gets that of the existing one, any
     * other profile is rejected.
     */
    private ServiceResult<Void> keepProfile(CredentialDefinition credentialDefinition, CredentialDefinition existing) {
        var profile = credentialDefinition.getProfile();
        if (profile != null && !profile.equals(existing.getProfile())) {
            return ServiceResult.badRequest("The DCP profile of credential definition '%s' cannot be changed from '%s' to '%s'"
                    .formatted(existing.getId(), existing.getProfile(), profile));
        }
        credentialDefinition.toBuilder().profile(existing.getProfile()).build();
        return ServiceResult.success();
    }

    private ServiceResult<Void> validateMappings(CredentialDefinition credentialDefinition) {
        var reservedOutputs = credentialDefinition.getMappings().stream()
                .map(MappingDefinition::output)
                .filter(output -> RESERVED_OUTPUTS.contains(output.split("\\.")[0]))
                .toList();
        if (!reservedOutputs.isEmpty()) {
            return ServiceResult.badRequest("Mappings must not write to properties set by the issuer: [%s]".formatted(String.join(",", reservedOutputs)));
        }
        return ServiceResult.success();
    }

    private ServiceResult<Void> validateAdditionalContext(CredentialDefinition credentialDefinition) {
        var invalidContexts = credentialDefinition.getAdditionalContext().stream()
                .filter(context -> !isAbsoluteUri(context) || BASE_CONTEXTS.contains(context))
                .map("'%s'"::formatted)
                .toList();
        if (!invalidContexts.isEmpty()) {
            return ServiceResult.badRequest("Additional contexts must be absolute URIs other than the base contexts of the VC Data Model: [%s]".formatted(String.join(",", invalidContexts)));
        }
        return ServiceResult.success();
    }

    private boolean isAbsoluteUri(String context) {
        if (context == null) {
            return false;
        }
        try {
            return new URI(context).isAbsolute();
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private ServiceResult<Void> validateAttestations(CredentialDefinition credentialDefinition) {
        if (credentialDefinition.getAttestations().isEmpty()) {
            return ServiceResult.success();
        }
        var query = QuerySpec.Builder.newInstance()
                .filter(Criterion.criterion("id", "in", credentialDefinition.getAttestations()))
                .filter(Criterion.criterion("participantContextId", "=", credentialDefinition.getParticipantContextId()))
                .build();
        return from(attestationDefinitionStore.query(query))
                .compose(attestationDefinitions -> checkAttestations(credentialDefinition, attestationDefinitions));
    }

    private ServiceResult<Void> validateRules(CredentialDefinition credentialDefinition) {
        return credentialDefinition.getRules().stream()
                .map(ruleDefinitionValidatorRegistry::validateDefinition)
                .reduce(ValidationResult::merge)
                .map(this::toServiceResult)
                .orElseGet(ServiceResult::success);
    }


    private ServiceResult<Void> toServiceResult(ValidationResult validationResult) {
        return validationResult.failed() ? ServiceResult.badRequest(validationResult.getFailureDetail()) : ServiceResult.success();
    }

    private ServiceResult<Void> checkAttestations(CredentialDefinition credentialDefinition, Collection<AttestationDefinition> attestationDefinitions) {
        if (attestationDefinitions.size() != credentialDefinition.getAttestations().size()) {

            var attestationsIds = attestationDefinitions.stream().map(AttestationDefinition::getId).collect(Collectors.toSet());

            var missingAttestations = credentialDefinition.getAttestations().stream()
                    .filter(attestationId -> !attestationsIds.contains(attestationId))
                    .collect(Collectors.toSet());

            return ServiceResult.badRequest("Attestation definitions [%s] not found".formatted(String.join(",", missingAttestations)));
        }
        return ServiceResult.success();
    }
}
