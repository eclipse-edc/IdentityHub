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

package org.eclipse.edc.identityhub.core.services.verifiablepresentation.generators;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.jwt.spi.signer.JwsSignerProvider;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.token.JwtGenerationService;
import org.eclipse.edc.token.spi.TokenGenerationService;
import org.eclipse.edc.verifiablecredentials.jwt.JwtCreationUtils;
import org.eclipse.edc.verifiablecredentials.jwt.TestConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.edc.identityhub.core.services.verifiablepresentation.generators.TestData.ENVELOPED_CREDENTIAL_JSON;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtEnvelopedPresentationGeneratorTest extends PresentationGeneratorTest {
    private static final Map<String, Object> ADDITIONAL_DATA = Map.of(
            "controller", "did:web:test"
    );
    private static final Instant NOW = Instant.parse("2020-01-01T10:00:00Z");
    private static final Duration LIFETIME = Duration.ofMinutes(5);
    private final JwsSignerProvider signerProvider = mock();
    private final String participantContextId = "test-participant";
    private final TokenGenerationService tokenGenerator = new JwtGenerationService(signerProvider);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final TypeReference<Map<String, Object>> mapRef = new TypeReference<>() {
    };
    private JwtEnvelopedPresentationGenerator generator;

    @BeforeEach
    void setUp() throws JOSEException {
        var vpSigningKey = createKey(Curve.P_384, "vp-key");
        when(signerProvider.createJwsSigner(eq(participantContextId), anyString())).thenReturn(Result.failure("not found"));
        when(signerProvider.createJwsSigner(eq(participantContextId), eq(PRIVATE_KEY_ALIAS))).thenReturn(Result.success(new ECDSASigner(vpSigningKey)));

        generator = new JwtEnvelopedPresentationGenerator(mock(), Clock.fixed(NOW, ZoneOffset.UTC), tokenGenerator, LIFETIME, false);
    }

    @SuppressWarnings("unchecked")
    @Test
    @Override
    void createPresentation_success() {
        var vcSigningKey = createKey(Curve.P_256, TestConstants.CENTRAL_ISSUER_KEY_ID);
        var jwtVc = JwtCreationUtils.createJwt(vcSigningKey, TestConstants.CENTRAL_ISSUER_DID, "degreeSub", TestConstants.VP_HOLDER_ID, getCredential(ENVELOPED_CREDENTIAL_JSON));
        var vcc = new VerifiableCredentialContainer(jwtVc, CredentialFormat.VC2_0_JOSE, createDummyCredential());

        var vpJwt = generator.generatePresentation(participantContextId, List.of(vcc), PRIVATE_KEY_ALIAS, PUBLIC_KEY_ID, issuerId, ADDITIONAL_DATA);
        assertThat(vpJwt).isNotNull();

        var header = extractJwtHeader(vpJwt);
        assertThat(header.getKeyID()).isEqualTo(PUBLIC_KEY_ID);
        assertThat(header.getType()).hasToString("vp+jwt");
        var claims = extractJwtClaims(vpJwt);

        assertThat(claims.getClaims()).hasSize(7)
                .containsKey("@context")
                .containsKey("id")
                .containsEntry("type", "EnvelopedVerifiablePresentation");

        var envelopedVp = claims.getClaim("id").toString();
        assertThat(envelopedVp).startsWith("data:application/vp+jwt,");

        var vpToken = envelopedVp.replace("data:application/vp+jwt,", "");
        assertThat(extractJwtHeader(vpToken).getType()).hasToString("vp+jwt");
        var vpClaims = extractJwtClaims(vpToken);
        assertThat(vpClaims.getClaims()).hasSize(8)
                .containsEntry("holder", issuerId)
                .containsEntry("type", "VerifiablePresentation")
                .containsKey("@context")
                .containsKey("verifiableCredential");

        // parse the credential tokens contained in the VP
        var credentials = (List<Map<String, Object>>) vpClaims.getClaim("verifiableCredential");

        assertThat(credentials).hasSize(1);
        assertThat(credentials).allSatisfy(c -> {
            assertThat(c.get("type")).isEqualTo("EnvelopedVerifiableCredential");
            assertThat(c).hasEntrySatisfying("id", v -> assertThat(v.toString()).startsWith("data:application/vc+jwt,"));
            var vcToken = c.get("id").toString().replace("data:application/vc+jwt,", "");

            // assert that all VC claims are present in their original form.
            var vcClaims = extractJwtClaims(vcToken);
            assertThat(vcClaims.getClaims())
                    .containsKeys("validFrom", "credentialSubject", "issuer", "type", "id", "@context");
        });
    }

    @Test
    void createPresentation_shouldUseKeyIdAsIs() {
        var vpJwt = generator.generatePresentation(participantContextId, List.of(), PRIVATE_KEY_ALIAS, "key-1", issuerId, ADDITIONAL_DATA);

        assertThat(extractJwtHeader(vpJwt).getKeyID()).isEqualTo("key-1");
    }

    @SuppressWarnings("unchecked")
    @Test
    void createPresentation_plainVpJwt() {
        var plainGenerator = new JwtEnvelopedPresentationGenerator(mock(), Clock.fixed(NOW, ZoneOffset.UTC), tokenGenerator, LIFETIME, true);
        var vcSigningKey = createKey(Curve.P_256, TestConstants.CENTRAL_ISSUER_KEY_ID);
        var jwtVc = JwtCreationUtils.createJwt(vcSigningKey, TestConstants.CENTRAL_ISSUER_DID, "degreeSub", TestConstants.VP_HOLDER_ID, getCredential(ENVELOPED_CREDENTIAL_JSON));
        var vcc = new VerifiableCredentialContainer(jwtVc, CredentialFormat.VC2_0_JOSE, createDummyCredential());

        var vpJwt = plainGenerator.generatePresentation(participantContextId, List.of(vcc), PRIVATE_KEY_ALIAS, PUBLIC_KEY_ID, issuerId, ADDITIONAL_DATA);

        var header = extractJwtHeader(vpJwt);
        assertThat(header.getKeyID()).isEqualTo(PUBLIC_KEY_ID);
        assertThat(header.getType()).hasToString("vp+jwt");

        var vpClaims = extractJwtClaims(vpJwt);
        assertThat(vpClaims.getClaims())
                .containsEntry("holder", issuerId)
                .containsEntry("type", "VerifiablePresentation")
                .containsKeys("@context", "verifiableCredential", "exp", "iat");
        var credentials = (List<Map<String, Object>>) vpClaims.getClaim("verifiableCredential");
        assertThat(credentials).singleElement()
                .satisfies(c -> assertThat(c).containsEntry("id", "data:application/vc+jwt," + jwtVc));
    }

    @Test
    @Override
    void create_whenVcsNotSameFormat() {
        var vcSigningKey = createKey(Curve.P_256, TestConstants.CENTRAL_ISSUER_KEY_ID);
        var jwtVc = JwtCreationUtils.createJwt(vcSigningKey, TestConstants.CENTRAL_ISSUER_DID, "degreeSub", TestConstants.VP_HOLDER_ID, getCredential(ENVELOPED_CREDENTIAL_JSON));
        var vcc = new VerifiableCredentialContainer(jwtVc, CredentialFormat.VC1_0_JWT, createDummyCredential());

        assertThatThrownBy(() -> generator.generatePresentation(participantContextId, List.of(vcc), PRIVATE_KEY_ALIAS, PUBLIC_KEY_ID, issuerId, ADDITIONAL_DATA))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("can only handle credentials that are in VC2_0_JOSE format");
    }

    @Test
    @Override
    void create_whenPrivateKeyNotFound() {
        var vcSigningKey = createKey(Curve.P_256, TestConstants.CENTRAL_ISSUER_KEY_ID);
        var jwtVc = JwtCreationUtils.createJwt(vcSigningKey, TestConstants.CENTRAL_ISSUER_DID, "degreeSub", TestConstants.VP_HOLDER_ID, getCredential(ENVELOPED_CREDENTIAL_JSON));
        var vcc = new VerifiableCredentialContainer(jwtVc, CredentialFormat.VC2_0_JOSE, createDummyCredential());

        assertThatThrownBy(() -> generator.generatePresentation(participantContextId, List.of(vcc), "some-nonexistent-key", PUBLIC_KEY_ID, issuerId, ADDITIONAL_DATA))
                .isInstanceOf(EdcException.class)
                .hasMessage("JWSSigner cannot be generated for private key 'some-nonexistent-key': not found");
    }

    @Test
    @Override
    void create_whenRequiredAdditionalDataMissing_throwsIllegalArgumentException() {
        var vcSigningKey = createKey(Curve.P_256, TestConstants.CENTRAL_ISSUER_KEY_ID);
        var jwtVc = JwtCreationUtils.createJwt(vcSigningKey, TestConstants.CENTRAL_ISSUER_DID, "degreeSub", TestConstants.VP_HOLDER_ID, getCredential(ENVELOPED_CREDENTIAL_JSON));
        var vcc = new VerifiableCredentialContainer(jwtVc, CredentialFormat.VC2_0_JOSE, createDummyCredential());

        assertThatThrownBy(() -> generator.generatePresentation(participantContextId, List.of(vcc), PRIVATE_KEY_ALIAS, PUBLIC_KEY_ID, issuerId, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Must provide additional data: 'controller'");
    }

    @Test
    @Override
    void create_whenEmptyCredentialsList() {
        var vpJwt = generator.generatePresentation(participantContextId, List.of(), PRIVATE_KEY_ALIAS, PUBLIC_KEY_ID, issuerId, ADDITIONAL_DATA);
        assertThat(vpJwt).isNotNull();
        var header = extractJwtHeader(vpJwt);
        assertThat(header.getKeyID()).isEqualTo(PUBLIC_KEY_ID);
        assertThat(header.getType()).hasToString("vp+jwt");
        var claims = extractJwtClaims(vpJwt);

        assertThat(claims.getClaims()).hasSize(7)
                .containsKey("@context")
                .containsKey("id")
                .containsEntry("type", "EnvelopedVerifiablePresentation");

        var envelopedVp = claims.getClaim("id").toString();
        assertThat(envelopedVp).startsWith("data:application/vp+jwt,");

        var vpToken = envelopedVp.replace("data:application/vp+jwt,", "");
        assertThat(extractJwtHeader(vpToken).getType()).hasToString("vp+jwt");
        var vpClaims = extractJwtClaims(vpToken);
        assertThat(vpClaims.getClaims()).hasSize(8)
                .containsEntry("holder", issuerId)
                .containsEntry("type", "VerifiablePresentation")
                .containsKey("@context")
                .containsKey("verifiableCredential");

        // parse the credential tokens contained in the VP
        var credentials = (List<Map<String, Object>>) vpClaims.getClaim("verifiableCredential");

        assertThat(credentials).describedAs("Credentials array should be empty").isEmpty();
    }


    @Test
    void createPresentation_bindsVpTokenAndEnvelopeToAudienceAndLifetime() {
        var additionalData = Map.<String, Object>of("controller", "did:web:test", "aud", "did:web:verifier");

        var vpJwt = generator.generatePresentation(participantContextId, List.of(), PRIVATE_KEY_ALIAS, PUBLIC_KEY_ID, issuerId, additionalData);

        var envelopeClaims = extractJwtClaims(vpJwt);
        var vpClaims = extractJwtClaims(envelopeClaims.getClaim("id").toString().replace("data:application/vp+jwt,", ""));
        assertThat(List.of(envelopeClaims, vpClaims)).allSatisfy(claims -> {
            assertThat(claims.getIssuer()).isEqualTo(issuerId);
            assertThat(claims.getAudience()).containsExactly("did:web:verifier");
            assertThat(claims.getIssueTime()).isEqualTo(Date.from(NOW));
            assertThat(claims.getNotBeforeTime()).isNull();
            assertThat(claims.getExpirationTime()).isEqualTo(Date.from(NOW.plus(LIFETIME)));
            assertThat(claims.getJWTID()).startsWith("urn:uuid:");
        });
        assertThat(envelopeClaims.getJWTID()).isNotEqualTo(vpClaims.getJWTID());
    }

    @Test
    void generatePresentation_noAdditionalData() {
        assertThatThrownBy(() -> generator.generatePresentation(List.of(), "foobar-private", "foobar-public"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private Map<String, Object> getCredential(String credentialString) {

        try {
            return objectMapper.readValue(credentialString, mapRef);
        } catch (JacksonException e) {
            throw new RuntimeException(e);
        }
    }

    private JWTClaimsSet extractJwtClaims(String vpJwt) {
        try {
            return SignedJWT.parse(vpJwt).getJWTClaimsSet();
        } catch (ParseException e) {
            throw new RuntimeException(e);
        }
    }

    private JWSHeader extractJwtHeader(String vpJwt) {
        try {
            return SignedJWT.parse(vpJwt).getHeader();
        } catch (ParseException e) {
            throw new RuntimeException(e);
        }
    }
}