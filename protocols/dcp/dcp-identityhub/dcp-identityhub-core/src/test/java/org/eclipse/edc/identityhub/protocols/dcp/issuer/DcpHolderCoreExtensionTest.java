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

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.eclipse.edc.boot.system.injection.ObjectFactory;
import org.eclipse.edc.iam.did.spi.resolution.DidPublicKeyResolver;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.verification.IssuerKeyIdRule;
import org.eclipse.edc.identityhub.verification.RequiredJtiValidationRule;
import org.eclipse.edc.junit.extensions.DependencyInjectionExtension;
import org.eclipse.edc.keys.spi.PublicKeyResolver;
import org.eclipse.edc.spi.iam.ClaimToken;
import org.eclipse.edc.spi.iam.TokenRepresentation;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.spi.system.configuration.ConfigFactory;
import org.eclipse.edc.token.spi.TokenValidationRule;
import org.eclipse.edc.token.spi.TokenValidationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;

import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.iam.did.spi.document.VerificationRelationship.CAPABILITY_INVOCATION;
import static org.eclipse.edc.identityhub.protocols.dcp.issuer.DcpHolderCoreExtension.ACCESSTOKEN_JTI_VALIDATION_ACTIVATE;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(DependencyInjectionExtension.class)
class DcpHolderCoreExtensionTest {

    private static final String HOLDER_DID = "did:web:holder";
    private static final String ISSUER_DID = "did:web:issuer";

    private final TokenValidationService tokenValidationService = mock();
    private final DidPublicKeyResolver didPublicKeyResolver = mock();

    private final IdentityHubParticipantContext participantContext = IdentityHubParticipantContext.Builder.newInstance()
            .participantContextId("holder-context")
            .did(HOLDER_DID)
            .apiTokenAlias("apiAlias")
            .build();

    @BeforeEach
    void setUp(ServiceExtensionContext context) {
        context.registerService(TokenValidationService.class, tokenValidationService);
        context.registerService(DidPublicKeyResolver.class, didPublicKeyResolver);
    }

    // TOK-09: the signing key is resolved from the DID named in the 'kid' header, so a token whose 'kid' points at
    // a different DID than the 'iss' claim must not authenticate as that issuer
    @Test
    @DisplayName("TOK-09: a token whose 'kid' names a verification method outside the 'iss' DID document is rejected")
    void createTokenVerifier_kidFromForeignDid_isRejected(ServiceExtensionContext context, ObjectFactory factory) throws JOSEException {
        var extension = factory.constructInstance(DcpHolderCoreExtension.class);
        extension.initialize(context);
        when(tokenValidationService.validate(anyString(), any(), anyList()))
                .thenAnswer(invocation -> Result.success(ClaimToken.Builder.newInstance()
                        .claim("iss", ISSUER_DID)
                        .build()));

        // signed with an attacker's key, but claiming to come from the issuer
        var token = signedToken(ISSUER_DID, "did:web:attacker#key1");
        var result = extension.createTokenVerifier().verify(participantContext, TokenRepresentation.Builder.newInstance().token(token).build());

        // the attacker's DID is never resolved, because the binding is checked before the token is validated
        assertThat(result.failed()).isTrue();
        verifyNoInteractions(tokenValidationService);
    }

    @Test
    @DisplayName("TOK-09: a token whose 'kid' belongs to the 'iss' DID passes the key binding rule")
    void createTokenVerifier_kidFromIssuerDid_passesBinding(ServiceExtensionContext context, ObjectFactory factory) throws JOSEException {
        var extension = factory.constructInstance(DcpHolderCoreExtension.class);
        extension.initialize(context);
        when(tokenValidationService.validate(anyString(), any(), anyList()))
                .thenAnswer(invocation -> Result.success(ClaimToken.Builder.newInstance().build()));

        var token = signedToken(ISSUER_DID, ISSUER_DID + "#key1");
        extension.createTokenVerifier().verify(participantContext, TokenRepresentation.Builder.newInstance().token(token).build());

        var rulesCaptor = ArgumentCaptor.forClass(List.class);
        verify(tokenValidationService).validate(anyString(), any(), rulesCaptor.capture());
        @SuppressWarnings("unchecked")
        var rules = (List<TokenValidationRule>) rulesCaptor.getValue();
        assertThat(rules.get(0)).as("the key binding rule must run before all other rules").isInstanceOf(IssuerKeyIdRule.class);
        var claims = ClaimToken.Builder.newInstance().claim("iss", ISSUER_DID).build();
        assertThat(keyBindingRule(rules).checkRule(claims, null).succeeded()).isTrue();
    }

    @Test
    void createTokenVerifier_checksJtiByDefault(ServiceExtensionContext context, ObjectFactory factory) throws JOSEException {
        var extension = factory.constructInstance(DcpHolderCoreExtension.class);
        extension.initialize(context);

        assertThat(rulesOf(extension)).hasAtLeastOneElementOfType(RequiredJtiValidationRule.class);
    }

    @Test
    void createTokenVerifier_jtiCheckSwitchedOff(ServiceExtensionContext context, ObjectFactory factory) throws JOSEException {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(ACCESSTOKEN_JTI_VALIDATION_ACTIVATE, "false")));
        var extension = factory.constructInstance(DcpHolderCoreExtension.class);
        extension.initialize(context);

        assertThat(rulesOf(extension)).doesNotHaveAnyElementsOfTypes(RequiredJtiValidationRule.class);
    }

    @SuppressWarnings("unchecked")
    private List<TokenValidationRule> rulesOf(DcpHolderCoreExtension extension) throws JOSEException {
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(ClaimToken.Builder.newInstance().build()));
        var token = signedToken(ISSUER_DID, ISSUER_DID + "#key1");
        extension.createTokenVerifier().verify(participantContext, TokenRepresentation.Builder.newInstance().token(token).build());
        var rules = ArgumentCaptor.forClass(List.class);
        verify(tokenValidationService).validate(anyString(), any(), rules.capture());
        return (List<TokenValidationRule>) rules.getValue();
    }

    @Test
    void createTokenVerifier_resolvesKeyForCapabilityInvocation(ServiceExtensionContext context, ObjectFactory factory) throws JOSEException {
        var keyId = ISSUER_DID + "#key1";
        when(didPublicKeyResolver.resolveKey(keyId, CAPABILITY_INVOCATION)).thenReturn(Result.failure("no 'capabilityInvocation' relationship"));
        var extension = factory.constructInstance(DcpHolderCoreExtension.class);
        extension.initialize(context);
        // stands in for the token validation, which resolves the key named by the token
        when(tokenValidationService.validate(anyString(), any(), anyList()))
                .thenAnswer(invocation -> invocation.getArgument(1, PublicKeyResolver.class).resolveKey(keyId).mapEmpty());

        var result = extension.createTokenVerifier().verify(participantContext, TokenRepresentation.Builder.newInstance().token(signedToken(ISSUER_DID, keyId)).build());

        assertThat(result.failed()).isTrue();
        assertThat(result.getFailureDetail()).contains("no 'capabilityInvocation' relationship");
        verify(didPublicKeyResolver, never()).resolveKey(anyString());
    }

    @Test
    void createTokenVerifier_kidFromLookalikeDid_isRejected(ServiceExtensionContext context, ObjectFactory factory) throws JOSEException {
        var extension = factory.constructInstance(DcpHolderCoreExtension.class);
        extension.initialize(context);

        // the 'iss' must be compared literally, a '.' in it must not match an arbitrary character of the 'kid'
        var token = signedToken("did:web:wallet.acme.com", "did:web:walletxacme.com#key1");
        var result = extension.createTokenVerifier().verify(participantContext, TokenRepresentation.Builder.newInstance().token(token).build());

        assertThat(result.failed()).isTrue();
        verifyNoInteractions(tokenValidationService);
    }

    @Test
    @DisplayName("TOK-11: a token without a 'kid' header is verified with the only key of its issuer")
    void createTokenVerifier_withoutKid_resolvesKeyFromIssuer(ServiceExtensionContext context, ObjectFactory factory) throws JOSEException {
        when(didPublicKeyResolver.resolveKey(ISSUER_DID, CAPABILITY_INVOCATION)).thenReturn(Result.failure("The key ID ('kid') is mandatory if DID contains >1 verification methods."));
        var extension = factory.constructInstance(DcpHolderCoreExtension.class);
        extension.initialize(context);
        // stands in for the token validation, which asks for the key with the 'kid' of the token, here null
        when(tokenValidationService.validate(anyString(), any(), anyList()))
                .thenAnswer(invocation -> invocation.getArgument(1, PublicKeyResolver.class).resolveKey(null).mapEmpty());

        var result = extension.createTokenVerifier().verify(participantContext, TokenRepresentation.Builder.newInstance().token(signedToken(ISSUER_DID, null)).build());

        assertThat(result.failed()).isTrue();
        assertThat(result.getFailureDetail()).contains("'kid') is mandatory");
        verify(didPublicKeyResolver).resolveKey(ISSUER_DID, CAPABILITY_INVOCATION);
    }

    @Test
    void createTokenVerifier_withoutKid_issuerWithFragment_isRejected(ServiceExtensionContext context, ObjectFactory factory) throws JOSEException {
        var extension = factory.constructInstance(DcpHolderCoreExtension.class);
        extension.initialize(context);

        // without a 'kid' the 'iss' is what gets resolved, so it must be a DID and nothing more
        var token = signedToken(ISSUER_DID + "#key1", null);
        var result = extension.createTokenVerifier().verify(participantContext, TokenRepresentation.Builder.newInstance().token(token).build());

        assertThat(result.failed()).isTrue();
        verifyNoInteractions(tokenValidationService, didPublicKeyResolver);
    }

    private TokenValidationRule keyBindingRule(List<TokenValidationRule> rules) {
        return rules.stream()
                .filter(IssuerKeyIdRule.class::isInstance)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no key binding rule was applied"));
    }

    private String signedToken(String issuer, String kid) throws JOSEException {
        var key = new ECKeyGenerator(Curve.P_256).keyID("key1").generate();
        var headerBuilder = new JWSHeader.Builder(JWSAlgorithm.ES256);
        if (kid != null) {
            headerBuilder.keyID(kid);
        }
        var jwt = new SignedJWT(headerBuilder.build(), new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(issuer)
                .audience(HOLDER_DID)
                .expirationTime(new Date(System.currentTimeMillis() + 60_000))
                .build());
        jwt.sign(new ECDSASigner(key.toECPrivateKey()));
        return jwt.serialize();
    }
}
