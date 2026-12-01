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

package org.eclipse.edc.issuerservice.issuance.generator;

import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialSubject;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.DataModelVersion;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.Issuer;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.issuerservice.spi.issuance.generator.CredentialGenerator;
import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialDefinition;
import org.eclipse.edc.jsonld.spi.JsonLdKeywords;
import org.eclipse.edc.spi.iam.TokenRepresentation;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.token.spi.KeyIdDecorator;
import org.eclipse.edc.token.spi.TokenDecorator;
import org.eclipse.edc.token.spi.TokenGenerationService;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.eclipse.edc.issuerservice.issuance.generator.Constants.CREDENTIAL_STATUS;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.CREDENTIAL_SUBJECT;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.DESCRIPTION;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.ID;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.ISSUER;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.NAME;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.TYPE;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.VALID_FROM;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.VERIFIABLE_CREDENTIAL;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.W3C_CREDENTIALS_URL_V2;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.EXPIRATION_TIME;

/**
 * {@link CredentialGenerator} for {@link CredentialFormat#VC2_0_JOSE}. Creates VCDM 2.0 credentials and signs them as
 * JWTs whose {@code typ} header is {@link #VC_JWT_MEDIA_TYPE} and whose claims are the properties of the credential
 * itself. The claims of the credential subject are taken from the {@code credentialSubject} entry of the given claims,
 * which must be present.
 */
public class JoseVcdm20CredentialGenerator implements CredentialGenerator {

    /**
     * Media type of a VCDM 2.0 credential secured with JOSE, see <a href="https://www.w3.org/TR/vc-jose-cose/">VC-JOSE-COSE</a>.
     */
    public static final String VC_JWT_MEDIA_TYPE = "vc+jwt";
    private static final String JWT_TYPE_HEADER = "typ";
    private static final TokenDecorator VC_JWT_TYPE_DECORATOR = builder -> builder.header(JWT_TYPE_HEADER, VC_JWT_MEDIA_TYPE);

    private final TokenGenerationService tokenGenerationService;
    private final Clock clock;
    private final CredentialStatusClaims credentialStatusClaims = new CredentialStatusClaims();

    public JoseVcdm20CredentialGenerator(TokenGenerationService tokenGenerationService, Clock clock) {
        this.tokenGenerationService = tokenGenerationService;
        this.clock = clock;
    }

    @Override
    public Result<VerifiableCredentialContainer> generateCredential(String participantContextId, CredentialDefinition definition,
                                                                    String privateKeyAlias, String publicKeyId, String issuerId,
                                                                    String holderDid, Map<String, Object> claims) {

        var subjectResult = extractCredentialSubject(claims);
        if (subjectResult.failed()) {
            return subjectResult.mapFailure();
        }

        var ctx = new ArrayList<>();
        ctx.add(W3C_CREDENTIALS_URL_V2);
        ctx.addAll(definition.getAdditionalContext());
        //noinspection unchecked
        var builder = VerifiableCredential.Builder.newInstance()
                .id("urn:uuid:" + UUID.randomUUID())
                .issuer(new Issuer(issuerId))
                .contexts(ctx)
                .dataModelVersion(DataModelVersion.V_2_0)
                .issuanceDate(Instant.now(clock))
                .expirationDate(Instant.now(clock).plusSeconds(definition.getValidity()))
                .types(List.of(VERIFIABLE_CREDENTIAL, definition.getCredentialType()))
                .credentialSubject(CredentialSubject.Builder.newInstance()
                        .id(holderDid)
                        .claims(subjectResult.getContent())
                        .build());

        if (claims.containsKey(NAME)) {
            builder.name((String) claims.get(NAME));
        }
        if (claims.containsKey(DESCRIPTION)) {
            builder.description((String) claims.get(DESCRIPTION));
        }

        var credential = builder.build();

        return signCredentialInternal(participantContextId, credential, privateKeyAlias, publicKeyId, issuerId, VERIFIABLE_CREDENTIAL, definition.getCredentialType())
                .map(token -> new VerifiableCredentialContainer(token, CredentialFormat.VC2_0_JOSE, credential));
    }

    @Override
    public Result<String> signCredential(String participantContextId, VerifiableCredential credential, String privateKeyAlias,
                                         String publicKeyId) {

        var issuerId = credential.getIssuer().id();
        var type = credential.getType().toArray(new String[0]);

        return signCredentialInternal(participantContextId, credential, privateKeyAlias, publicKeyId, issuerId, type);
    }

    private Result<String> signCredentialInternal(String participantContextId, VerifiableCredential credential, String privateKeyAlias, String publicKeyId, String issuerId, String... types) {
        var composedKeyId = publicKeyId.startsWith(issuerId)
                ? publicKeyId
                : issuerId + "#" + publicKeyId;

        TokenDecorator decorator = tokenBuilder -> {
            var vcClaim = createVcClaim(credential, types);
            vcClaim.forEach(tokenBuilder::claims);

            if (credential.getExpirationDate() != null) {
                tokenBuilder.claims(EXPIRATION_TIME, Date.from(credential.getExpirationDate()));
            }

            return tokenBuilder;
        };

        return tokenGenerationService
                .generate(participantContextId, privateKeyAlias, decorator, new KeyIdDecorator(composedKeyId), VC_JWT_TYPE_DECORATOR)
                .map(TokenRepresentation::getToken);
    }

    private Map<String, Object> createVcClaim(VerifiableCredential credential, String... types) {
        var ctx = new LinkedHashSet<>();
        ctx.add(W3C_CREDENTIALS_URL_V2);
        ctx.addAll(credential.getContext());
        var claims = new HashMap<>(
                Map.of(JsonLdKeywords.CONTEXT, ctx,
                        TYPE, Arrays.asList(types),
                        ID, credential.getId(),
                        VALID_FROM, credential.getIssuanceDate().toString(),
                        ISSUER, credential.getIssuer().id(),
                        CREDENTIAL_SUBJECT, credentialSubjectClaims(credential)
                ));
        if (credential.getExpirationDate() != null) {
            claims.put("validUntil", credential.getExpirationDate().toString());
        }
        if (credential.getDescription() != null) {
            claims.put(DESCRIPTION, credential.getDescription());
        }
        if (credential.getName() != null) {
            claims.put(NAME, credential.getName());
        }

        credentialStatusClaims.of(credential).ifPresent(status -> claims.put(CREDENTIAL_STATUS, status));
        return claims;
    }

    private List<Map<String, Object>> credentialSubjectClaims(VerifiableCredential verifiableCredential) {
        return verifiableCredential.getCredentialSubject().stream().map(CredentialSubjectClaims::of).toList();
    }

    @SuppressWarnings("unchecked")
    private Result<Map<String, Object>> extractCredentialSubject(Map<String, Object> claims) {
        if (!claims.containsKey(CREDENTIAL_SUBJECT)) {
            return Result.failure("Missing credentialSubject in claims");
        }
        return Result.success((Map<String, Object>) claims.get(CREDENTIAL_SUBJECT));
    }
}
