/*
 *  Copyright (c) 2024 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.core.services.verification;

import org.assertj.core.api.Assertions;
import org.eclipse.edc.iam.did.spi.resolution.DidPublicKeyResolver;
import org.eclipse.edc.identityhub.publickey.KeyPairResourcePublicKeyResolver;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.JwtCreationUtil;
import org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.VerifiableCredentialTestUtil;
import org.eclipse.edc.junit.assertions.AbstractResultAssert;
import org.eclipse.edc.keys.spi.PublicKeyResolver;
import org.eclipse.edc.spi.iam.ClaimToken;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.token.spi.TokenValidationRulesRegistry;
import org.eclipse.edc.token.spi.TokenValidationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.util.Map;

import static org.eclipse.edc.iam.did.spi.document.VerificationRelationship.CAPABILITY_INVOCATION;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SelfIssuedTokenVerifierImplTest {
    public static final String OWN_DID = "did:web:consumer";
    public static final String PARTICIPANT_CONTEXT_ID = "did:web:test_participant";
    private static final String OTHER_PARTICIPANT_DID = "did:web:provider";
    private final TokenValidationService tokenValidationSerivce = mock();
    private final TokenValidationRulesRegistry tokenValidationRulesRegistry = mock();
    private final DidPublicKeyResolver pkResolver = mock();
    private final ClaimToken idToken = ClaimToken.Builder.newInstance()
            .claim("token", "test-at")
            .claim("scope", "org.eclipse.dspace.dcp.vc.type:AlumniCredential:read")
            .build();
    private final KeyPairResourcePublicKeyResolver localPublicKeyResolver = mock();
    private final IdentityHubParticipantContextService participantContextService = mock();
    private final SelfIssuedTokenVerifierImpl verifier = new SelfIssuedTokenVerifierImpl(tokenValidationSerivce, localPublicKeyResolver, tokenValidationRulesRegistry, pkResolver, participantContextService, Clock.systemUTC());

    @BeforeEach
    void beforeEach() {
        when(participantContextService.rejectIfDeactivated(any())).thenCallRealMethod();
        when(participantContextService.getParticipantContext(anyString())).thenReturn(ServiceResult.success(createParticipantContext()));
    }

    @Test
    void verify_validSiToken_validAccessToken() {
        when(tokenValidationSerivce.validate(anyString(), any(), anyList()))
                .thenReturn(Result.success(idToken));
        AbstractResultAssert.assertThat(verifier.verify(JwtCreationUtil.generateSiToken(OWN_DID, OTHER_PARTICIPANT_DID), PARTICIPANT_CONTEXT_ID))
                .isSucceeded()
                .satisfies(strings -> Assertions.assertThat(strings).containsOnly(JwtCreationUtil.TEST_SCOPE));
        verify(tokenValidationSerivce, times(3)).validate(anyString(), any(PublicKeyResolver.class), anyList());

    }

    @Test
    void verify_resolvesSiTokenKeyForCapabilityInvocation() {
        when(tokenValidationSerivce.validate(anyString(), any(), anyList()))
                .thenReturn(Result.success(idToken));
        // the key ID of the generated ID token
        var keyId = OTHER_PARTICIPANT_DID + "#key1";

        verifier.verify(JwtCreationUtil.generateSiToken(OWN_DID, OTHER_PARTICIPANT_DID), PARTICIPANT_CONTEXT_ID);

        // only the validation of the ID token resolves a key of the sender, the access token is validated with local keys
        var resolvers = ArgumentCaptor.forClass(PublicKeyResolver.class);
        verify(tokenValidationSerivce, times(3)).validate(anyString(), resolvers.capture(), anyList());
        resolvers.getAllValues().forEach(resolver -> resolver.resolveKey(keyId));
        verify(pkResolver).resolveKey(keyId, CAPABILITY_INVOCATION);
        verify(pkResolver, never()).resolveKey(anyString());
    }

    @Test
    void verify_participantContextDeactivated_shouldFail() {
        var participantContext = createParticipantContext();
        participantContext.deactivate();
        when(participantContextService.getParticipantContext(anyString())).thenReturn(ServiceResult.success(participantContext));

        AbstractResultAssert.assertThat(verifier.verify(JwtCreationUtil.generateSiToken(OWN_DID, OTHER_PARTICIPANT_DID), PARTICIPANT_CONTEXT_ID)).isFailed()
                .detail().contains("deactivated");
        verifyNoInteractions(tokenValidationSerivce);
    }

    @Test
    void verify_siTokenValidationFails() {
        when(tokenValidationSerivce.validate(anyString(), any(), anyList()))
                .thenReturn(Result.failure("test-failure"));
        AbstractResultAssert.assertThat(verifier.verify(JwtCreationUtil.generateSiToken(OWN_DID, OTHER_PARTICIPANT_DID), PARTICIPANT_CONTEXT_ID)).isFailed()
                .detail().contains("test-failure");
    }

    @Test
    void verify_noAccessTokenClaim() {
        when(tokenValidationSerivce.validate(anyString(), any(PublicKeyResolver.class), anyList()))
                .thenReturn(Result.failure("no access token"));

        AbstractResultAssert.assertThat(verifier.verify(JwtCreationUtil.generateSiToken(OWN_DID, OTHER_PARTICIPANT_DID), PARTICIPANT_CONTEXT_ID)).isFailed()
                .detail().contains("no access token");
        verify(tokenValidationSerivce).validate(anyString(), any(PublicKeyResolver.class), anyList());
    }

    @Test
    void verify_accessTokenValidationFails() {
        var spoofedKey = VerifiableCredentialTestUtil.generateEcKey("spoofed-key");
        var accessToken = JwtCreationUtil.generateJwt(OWN_DID, OWN_DID, OTHER_PARTICIPANT_DID, Map.of("scope", JwtCreationUtil.TEST_SCOPE), spoofedKey);
        var siToken = JwtCreationUtil.generateJwt(OWN_DID, OTHER_PARTICIPANT_DID, OTHER_PARTICIPANT_DID, Map.of("client_id", OTHER_PARTICIPANT_DID, "token", accessToken), JwtCreationUtil.PROVIDER_KEY);

        when(tokenValidationSerivce.validate(anyString(), any(), anyList())).thenReturn(Result.failure("test-failure"));
        AbstractResultAssert.assertThat(verifier.verify(siToken, PARTICIPANT_CONTEXT_ID)).isFailed()
                .detail().isEqualTo("test-failure");
    }

    @Test
    void verify_accessTokenDoesNotContainScopeClaim() {
        var accessToken = JwtCreationUtil.generateJwt(OWN_DID, OWN_DID, OTHER_PARTICIPANT_DID, Map.of(/*scope missing*/), JwtCreationUtil.CONSUMER_KEY);
        var siToken = JwtCreationUtil.generateJwt(OWN_DID, OTHER_PARTICIPANT_DID, OTHER_PARTICIPANT_DID, Map.of("client_id", OTHER_PARTICIPANT_DID, "token", accessToken), JwtCreationUtil.PROVIDER_KEY);

        when(tokenValidationSerivce.validate(anyString(), any(), anyList())).thenReturn(Result.success(idToken));
        when(tokenValidationSerivce.validate(anyString(), any(), anyList())).thenReturn(Result.failure("test-failure"));

        AbstractResultAssert.assertThat(verifier.verify(siToken, PARTICIPANT_CONTEXT_ID))
                .isFailed()
                .detail().contains("test-failure");
    }


    private IdentityHubParticipantContext createParticipantContext(String did) {
        return IdentityHubParticipantContext.Builder.newInstance()
                .apiTokenAlias("token-alias")
                .participantContextId(did)
                .did(did)
                .build();
    }

    private IdentityHubParticipantContext createParticipantContext() {
        return createParticipantContext(PARTICIPANT_CONTEXT_ID);
    }
}