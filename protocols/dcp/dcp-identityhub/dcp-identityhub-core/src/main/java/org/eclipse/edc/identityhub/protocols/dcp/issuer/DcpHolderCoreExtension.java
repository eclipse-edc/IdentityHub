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
 *
 */

package org.eclipse.edc.identityhub.protocols.dcp.issuer;

import org.eclipse.edc.iam.did.spi.resolution.DidPublicKeyResolver;
import org.eclipse.edc.identityhub.protocols.dcp.spi.DcpIssuerTokenVerifier;
import org.eclipse.edc.identityhub.verification.IssuerKeyIdRule;
import org.eclipse.edc.identityhub.verification.RequiredJtiValidationRule;
import org.eclipse.edc.identityhub.verification.SelfIssuedTokenPrecheck;
import org.eclipse.edc.jwt.validation.jti.JtiValidationStore;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Provider;
import org.eclipse.edc.runtime.metamodel.annotation.Setting;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.token.rules.AudienceValidationRule;
import org.eclipse.edc.token.rules.ExpirationIssuedAtValidationRule;
import org.eclipse.edc.token.rules.NotBeforeValidationRule;
import org.eclipse.edc.token.spi.TokenValidationRule;
import org.eclipse.edc.token.spi.TokenValidationService;
import org.eclipse.edc.verifiablecredentials.jwt.rules.IssuerEqualsSubjectRule;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import static org.eclipse.edc.iam.did.spi.document.VerificationRelationship.CAPABILITY_INVOCATION;

/**
 * Provides the {@link DcpIssuerTokenVerifier}, with which the Holder-side DCP APIs authenticate Issuers. A token is
 * verified with the key its {@code kid} header names, which must be a key of the DID in {@code iss}. Without a
 * {@code kid} it is verified with the only key of that DID. {@code iss} must
 * equal {@code sub}, the token must be valid at the current time and its audience must be the DID of the participant
 * context. If {@code edc.iam.accesstoken.jti.validation} is enabled, a token must carry a {@code jti} and is accepted
 * only once.
 */
@Extension("DCP Holder Core Extension")
public class DcpHolderCoreExtension implements ServiceExtension {

    static final String ACCESSTOKEN_JTI_VALIDATION_ACTIVATE = "edc.iam.accesstoken.jti.validation";
    private List<TokenValidationRule> rules;
    @Inject
    private Clock clock;
    @Inject
    private TokenValidationService tokenValidationService;
    @Inject
    private DidPublicKeyResolver didPublicKeyResolver;
    @Setting(description = "Activates the JTI check: access tokens can only be used once to guard against replay attacks", defaultValue = "false", key = ACCESSTOKEN_JTI_VALIDATION_ACTIVATE)
    private boolean activateJtiCheck;

    @Inject(required = false)
    private JtiValidationStore jtiValidationStore;

    @Override
    public void initialize(ServiceExtensionContext context) {
        rules = new ArrayList<>();
        if (activateJtiCheck) {
            if (jtiValidationStore == null) {
                throw new EdcException("JTI validation is activated ('%s') but no JtiValidationStore is provided.".formatted(ACCESSTOKEN_JTI_VALIDATION_ACTIVATE));
            }
            rules.add(new RequiredJtiValidationRule(jtiValidationStore, context.getMonitor()));
        }
        rules.addAll(List.of(
                new IssuerEqualsSubjectRule(),
                new NotBeforeValidationRule(clock, 5, true),
                new ExpirationIssuedAtValidationRule(clock, 5, false)
                //todo: add rule to only allow trusted issuers
        ));
    }

    @Provider
    public DcpIssuerTokenVerifier createTokenVerifier() {
        return (participantContext, tokenRepresentation) -> {
            // the signing key is resolved from the DID named in the 'kid' header, while the sender identifies itself
            // with the 'iss' claim. Unless the two are tied together, anyone holding a resolvable DID could sign a
            // message that claims to come from somebody else. Resolving the DID is an outbound request, so the binding is
            // checked on the unverified token before that, and again on the verified one. The key of a token without a
            // 'kid' is resolved from the 'iss' itself.
            var precheck = SelfIssuedTokenPrecheck.check(tokenRepresentation.getToken());
            if (precheck.failed()) {
                return precheck.mapFailure();
            }

            var unverified = precheck.getContent();
            var newRules = new ArrayList<TokenValidationRule>();
            newRules.add(new IssuerKeyIdRule(unverified.keyId()));
            newRules.addAll(rules);
            newRules.add(new AudienceValidationRule(participantContext.getDid()));
            // the key that signs an ID token must have the capabilityInvocation relationship with the DID of the sender
            return tokenValidationService.validate(tokenRepresentation.getToken(), keyId -> didPublicKeyResolver.resolveKey(unverified.signingKeyId(), CAPABILITY_INVOCATION), newRules);
        };
    }
}
