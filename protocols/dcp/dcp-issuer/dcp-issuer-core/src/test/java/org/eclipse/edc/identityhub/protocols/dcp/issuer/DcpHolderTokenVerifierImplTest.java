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
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.eclipse.edc.iam.did.spi.resolution.DidPublicKeyResolver;
import org.eclipse.edc.identityhub.protocols.dcp.spi.DcpHolderTokenVerifier;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.verification.IssuerKeyIdRule;
import org.eclipse.edc.issuerservice.spi.holder.model.Holder;
import org.eclipse.edc.issuerservice.spi.holder.store.HolderStore;
import org.eclipse.edc.keys.spi.PublicKeyResolver;
import org.eclipse.edc.spi.iam.ClaimToken;
import org.eclipse.edc.spi.iam.TokenRepresentation;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceFailure;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.token.spi.TokenValidationRule;
import org.eclipse.edc.token.spi.TokenValidationRulesRegistry;
import org.eclipse.edc.token.spi.TokenValidationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.eclipse.edc.iam.did.spi.document.VerificationRelationship.CAPABILITY_INVOCATION;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.JwtCreationUtil.generateJwt;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.VerifiableCredentialTestUtil.generateEcKey;
import static org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationContext.SELF_ISSUED_TOKEN_CLAIMS;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class DcpHolderTokenVerifierImplTest {

    public static final String ISSUER_DID = "did:web:issuer";
    public static final String PARTICIPANT_DID = "did:web:participant";
    public static final String DID_WEB_PARTICIPANT_KEY_1 = "did:web:participant#key1";
    public static final ECKey PARTICIPANT_KEY = generateEcKey(DID_WEB_PARTICIPANT_KEY_1);
    private static final String ISSUER_PARTICIPANT_CONTEXT_ID = "holderId";
    private final TokenValidationRulesRegistry rulesRegistry = mock();
    private final TokenValidationService tokenValidationService = mock();
    private final DidPublicKeyResolver publicKeyResolver = mock();

    private final HolderStore holderStore = mock();
    private final DcpHolderTokenVerifier dcpIssuerTokenVerifier = new DcpHolderTokenVerifierImpl(rulesRegistry, tokenValidationService, publicKeyResolver, holderStore, false);

    private final IdentityHubParticipantContext participantContext = IdentityHubParticipantContext.Builder.newInstance().participantContextId(ISSUER_PARTICIPANT_CONTEXT_ID)
            .did(PARTICIPANT_DID)
            .apiTokenAlias("apiAlias")
            .build();

    @DisplayName("TOK-01: a valid SI token from a registered holder is accepted")
    @Test
    void verify() {

        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();

        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(ClaimToken.Builder.newInstance().build()));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isSucceeded();
        Mockito.verify(holderStore).query(argThat(qs -> qs.getFilterExpression().stream().anyMatch(c -> c.getOperandRight().equals(PARTICIPANT_DID))));

    }

    @Test
    @DisplayName("IS-DELIV-03: an access token supplied by the Holder is carried on the request context")
    void verify_shouldCaptureAccessToken() {
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();

        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(tokenValidationService.validate(anyString(), any(), anyList()))
                .thenReturn(Result.success(ClaimToken.Builder.newInstance().claim("token", "holder-access-token").build()));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isSucceeded()
                .satisfies(context -> assertThat(context.accessToken()).isEqualTo("holder-access-token"));
    }

    @Test
    @DisplayName("IS-DELIV-03: the request context carries no access token when the Holder did not supply one")
    void verify_whenNoAccessToken_shouldBeNull() {
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();

        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(ClaimToken.Builder.newInstance().build()));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isSucceeded()
                .satisfies(context -> assertThat(context.accessToken()).isNull());
    }

    @Test
    void verify_shouldExposeValidatedClaims() {
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();
        // a claim that is not in the token proves that the claims returned by the validation are exposed
        var validatedClaims = ClaimToken.Builder.newInstance().claim("iss", PARTICIPANT_DID).claim("validated", "yes").build();

        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(validatedClaims));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isSucceeded()
                .satisfies(context -> assertThat(context.claims())
                        .containsExactly(entry(SELF_ISSUED_TOKEN_CLAIMS, validatedClaims)));
    }

    @Test
    void verify_shouldExposeValidatedClaimsToAttestations() {
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();
        var validatedClaims = ClaimToken.Builder.newInstance().claim("iss", PARTICIPANT_DID).build();

        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(validatedClaims));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isSucceeded().satisfies(context -> {
            var attestationContext = new DcpAttestationContext(context);
            assertThat(attestationContext.getClaimToken(SELF_ISSUED_TOKEN_CLAIMS)).isSameAs(validatedClaims);
            assertThat(attestationContext.getClaimToken("unknown")).isNull();
        });
    }

    @Test
    void verify_withAccessToken_shouldExposeAccessTokenAndClaims() {
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();
        var validatedClaims = ClaimToken.Builder.newInstance()
                .claim("token", "holder-access-token")
                .build();

        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(validatedClaims));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isSucceeded().satisfies(context -> {
            assertThat(context.accessToken()).isEqualTo("holder-access-token");
            assertThat(context.claims()).containsExactly(entry(SELF_ISSUED_TOKEN_CLAIMS, validatedClaims));
        });
    }

    @Test
    void verify_withAccessTokenAndOtherClaims_shouldExposeAllClaims() {
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();
        var validatedClaims = ClaimToken.Builder.newInstance()
                .claim("token", "holder-access-token")
                .claim("iss", PARTICIPANT_DID)
                .claim("sub", PARTICIPANT_DID)
                .claim("aud", PARTICIPANT_DID)
                .claim("jti", "token-id")
                .claim("custom", Map.of("nested", "value"))
                .build();

        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(validatedClaims));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isSucceeded().satisfies(context -> {
            assertThat(context.accessToken()).isEqualTo("holder-access-token");
            var claims = new DcpAttestationContext(context).getClaimToken(SELF_ISSUED_TOKEN_CLAIMS);
            assertThat(claims).isNotNull();
            assertThat(claims.getClaims()).containsOnly(
                    entry("token", "holder-access-token"),
                    entry("iss", PARTICIPANT_DID),
                    entry("sub", PARTICIPANT_DID),
                    entry("aud", PARTICIPANT_DID),
                    entry("jti", "token-id"),
                    entry("custom", Map.of("nested", "value")));
        });
    }

    @Test
    void verify_claimsShouldBeImmutable() {
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();

        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(ClaimToken.Builder.newInstance().build()));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isSucceeded().satisfies(context -> assertThatThrownBy(() -> context.claims().put("other", ClaimToken.Builder.newInstance().build()))
                .isInstanceOf(UnsupportedOperationException.class));
    }

    @Test
    void verify_participantNotFound() {

        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();

        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of()));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isFailed();

    }

    @Test
    void verify_tokenValidationFails() {

        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();

        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.failure("failed"));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isFailed();

    }

    @Test
    void verify_resolvesKeyForCapabilityInvocation() {
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(publicKeyResolver.resolveKey(DID_WEB_PARTICIPANT_KEY_1, CAPABILITY_INVOCATION)).thenReturn(Result.failure("no 'capabilityInvocation' relationship"));
        // stands in for the token validation, which resolves the key named by the token
        when(tokenValidationService.validate(anyString(), any(), anyList()))
                .thenAnswer(i -> i.getArgument(1, PublicKeyResolver.class).resolveKey(DID_WEB_PARTICIPANT_KEY_1).mapEmpty());

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isFailed().detail().contains("no 'capabilityInvocation' relationship");
        Mockito.verify(publicKeyResolver, never()).resolveKey(anyString());
    }

    @Test
    void verify_faultyToken() {

        var token = TokenRepresentation.Builder.newInstance().token("faultyToken").build();

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isFailed();

    }

    @DisplayName("TOK-11: a token without a 'kid' JOSE header is verified with the only key of its issuer")
    @Test
    void verify_missingKidHeader_resolvesKeyFromIssuer() throws JOSEException {
        var token = TokenRepresentation.Builder.newInstance().token(signedToken(PARTICIPANT_DID, null)).build();
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(publicKeyResolver.resolveKey(PARTICIPANT_DID, CAPABILITY_INVOCATION)).thenReturn(Result.success(PARTICIPANT_KEY.toPublicKey()));
        // stands in for the token validation, which asks for the key with the 'kid' of the token, here null
        when(tokenValidationService.validate(anyString(), any(), anyList()))
                .thenAnswer(i -> i.getArgument(1, PublicKeyResolver.class).resolveKey(null).map(key -> ClaimToken.Builder.newInstance().build()));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isSucceeded();
        Mockito.verify(publicKeyResolver).resolveKey(PARTICIPANT_DID, CAPABILITY_INVOCATION);
    }

    @Test
    void verify_missingKidHeader_issuerHasSeveralKeys_returnsUnauthorized() throws JOSEException {
        var token = TokenRepresentation.Builder.newInstance().token(signedToken(PARTICIPANT_DID, null)).build();
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(publicKeyResolver.resolveKey(PARTICIPANT_DID, CAPABILITY_INVOCATION)).thenReturn(Result.failure("The key ID ('kid') is mandatory if DID contains >1 verification methods."));
        when(tokenValidationService.validate(anyString(), any(), anyList()))
                .thenAnswer(i -> i.getArgument(1, PublicKeyResolver.class).resolveKey(null).mapEmpty());

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isFailed().detail().contains("'kid') is mandatory");
        assertThat(result.reason()).isEqualTo(ServiceFailure.Reason.UNAUTHORIZED);
    }

    @Test
    void verify_missingKidHeader_participantNotFound_doesNotValidateToken() throws JOSEException {
        var token = TokenRepresentation.Builder.newInstance().token(signedToken(PARTICIPANT_DID, null)).build();
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of()));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isFailed().detail().isEqualTo("Participant not found");
        verifyNoInteractions(tokenValidationService, publicKeyResolver);
    }

    @Test
    void verify_missingKidHeader_issuerWithFragment_shouldBeRejectedBeforeHolderLookup() throws JOSEException {
        var token = TokenRepresentation.Builder.newInstance().token(signedToken(PARTICIPANT_DID + "#key1", null)).build();

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isFailed().detail().isEqualTo("Claim 'iss' is not a valid DID.");
        verifyNoInteractions(holderStore, tokenValidationService, publicKeyResolver);
    }

    @Test
    void verify_holderRegisteredUnderDifferentParticipantContext_shouldBeRejected() {
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();

        // holder is registered under a different issuer participant context than participantContext ("holderId")
        var foreignHolder = Holder.Builder.newInstance()
                .participantContextId("other-issuer-context")
                .holderId("foreignHolderId")
                .did(PARTICIPANT_DID)
                .holderName("foreign holder")
                .build();
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(foreignHolder)));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(ClaimToken.Builder.newInstance().build()));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        // NOTE: currently this SUCCEEDS - the HolderStore query filters only on 'did', not on participantContextId,
        //  so a holder of issuer context A can authenticate against issuer context B (cross-tenant authentication).
        //  Once scoping is implemented, the query must also filter on the addressed issuer's participantContextId.
        assertThat(result).isFailed();
    }

    @Test
    void verify_keyBindingRuleRunsFirst() {
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();

        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of(createHolder(PARTICIPANT_DID, PARTICIPANT_DID, PARTICIPANT_DID))));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(ClaimToken.Builder.newInstance().build()));

        dcpIssuerTokenVerifier.verify(participantContext, token);

        Mockito.verify(tokenValidationService).validate(anyString(), any(), argThat((List<TokenValidationRule> rules) -> rules.get(0) instanceof IssuerKeyIdRule));
    }

    @Test
    void verify_issuerInvalidDid_shouldBeRejectedBeforeHolderLookup() throws JOSEException {
        var token = TokenRepresentation.Builder.newInstance().token(signedToken("(a+)+$", "(a+)+$#key1")).build();

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isFailed().detail().isEqualTo("Claim 'iss' is not a valid DID.");
        verifyNoInteractions(holderStore, tokenValidationService);
    }

    @Test
    void verify_issuerTooLong_shouldBeRejectedBeforeHolderLookup() throws JOSEException {
        var issuer = "did:web:" + "a".repeat(IssuerKeyIdRule.MAX_LENGTH);
        var token = TokenRepresentation.Builder.newInstance().token(signedToken(issuer, issuer + "#key1")).build();

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isFailed();
        verifyNoInteractions(holderStore, tokenValidationService);
    }

    @Test
    void verify_participantNotFound_doesNotValidateToken() {
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of()));

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isFailed();
        verifyNoInteractions(tokenValidationService);
    }

    @Test
    void verify_kidNotBoundToRegisteredHolder_doesNotValidateToken() {
        var foreignKey = generateEcKey("did:web:attacker.internal#key1");
        var token = TokenRepresentation.Builder.newInstance().token(generateJwt(ISSUER_DID, PARTICIPANT_DID, PARTICIPANT_DID, Map.of(), foreignKey)).build();

        var result = dcpIssuerTokenVerifier.verify(participantContext, token);

        assertThat(result).isFailed().detail().startsWith("kid header");
        verifyNoInteractions(tokenValidationService, holderStore);
    }

    @Test
    void verify_anonymousHolder_tokenValidationFails_holderNotCreated() {
        var verifier = new DcpHolderTokenVerifierImpl(rulesRegistry, tokenValidationService, publicKeyResolver, holderStore, true);
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of()));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.failure("failed"));

        var result = verifier.verify(participantContext, token);

        assertThat(result).isFailed();
        Mockito.verify(holderStore, never()).create(any());
    }

    @Test
    void verify_anonymousHolder_tokenValid_holderCreated() {
        var verifier = new DcpHolderTokenVerifierImpl(rulesRegistry, tokenValidationService, publicKeyResolver, holderStore, true);
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of()));
        when(holderStore.create(any())).thenReturn(StoreResult.success());
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(ClaimToken.Builder.newInstance().build()));

        var result = verifier.verify(participantContext, token);

        assertThat(result).isSucceeded()
                .satisfies(context -> assertThat(context.holder().isAnonymous()).isTrue());
        Mockito.verify(holderStore).create(argThat(holder -> holder.getDid().equals(PARTICIPANT_DID) && holder.isAnonymous()));
    }

    @Test
    void verify_anonymousHolder_shouldExposeValidatedClaims() {
        var verifier = new DcpHolderTokenVerifierImpl(rulesRegistry, tokenValidationService, publicKeyResolver, holderStore, true);
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();
        var validatedClaims = ClaimToken.Builder.newInstance().claim("iss", PARTICIPANT_DID).build();
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of()));
        when(holderStore.create(any())).thenReturn(StoreResult.success());
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(validatedClaims));

        var result = verifier.verify(participantContext, token);

        assertThat(result).isSucceeded()
                .satisfies(context -> assertThat(context.claims())
                        .containsExactly(entry(SELF_ISSUED_TOKEN_CLAIMS, validatedClaims)));
    }

    @Test
    void verify_anonymousHolder_creationFails_shouldFail() {
        var verifier = new DcpHolderTokenVerifierImpl(rulesRegistry, tokenValidationService, publicKeyResolver, holderStore, true);
        var token = TokenRepresentation.Builder.newInstance().token(generateToken()).build();
        when(holderStore.query(any())).thenReturn(StoreResult.success(List.of()));
        when(holderStore.create(any())).thenReturn(StoreResult.alreadyExists("exists"));
        when(tokenValidationService.validate(anyString(), any(), anyList())).thenReturn(Result.success(ClaimToken.Builder.newInstance().build()));

        var result = verifier.verify(participantContext, token);

        assertThat(result).isFailed();
    }

    private String signedToken(String issuer, String kid) throws JOSEException {
        var claims = new JWTClaimsSet.Builder()
                .audience(ISSUER_DID)
                .issuer(issuer)
                .subject(issuer)
                .jwtID(UUID.randomUUID().toString())
                .expirationTime(Date.from(Instant.now().plusSeconds(3600)))
                .build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(kid).build(), claims);
        jwt.sign(new ECDSASigner(PARTICIPANT_KEY.toECPrivateKey()));
        return jwt.serialize();
    }

    private Holder createHolder(String id, String did, String name) {
        return Holder.Builder.newInstance()
                .participantContextId(ISSUER_PARTICIPANT_CONTEXT_ID)
                .holderId(id)
                .did(did)
                .holderName(name)
                .build();
    }

    private String generateToken() {
        return generateJwt(ISSUER_DID, PARTICIPANT_DID, PARTICIPANT_DID, Map.of(), PARTICIPANT_KEY);
    }
}
