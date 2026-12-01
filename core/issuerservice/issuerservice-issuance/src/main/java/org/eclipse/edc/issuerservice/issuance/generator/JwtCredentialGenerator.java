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

package org.eclipse.edc.issuerservice.issuance.generator;

import org.eclipse.edc.iam.verifiablecredentials.spi.VcConstants;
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

import static java.util.Optional.ofNullable;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.CREDENTIAL_STATUS;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.CREDENTIAL_SUBJECT;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.TYPE;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.VERIFIABLE_CREDENTIAL;
import static org.eclipse.edc.issuerservice.issuance.generator.Constants.VERIFIABLE_CREDENTIAL_CLAIM;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.EXPIRATION_TIME;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.ISSUED_AT;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.ISSUER;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.JWT_ID;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.NOT_BEFORE;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.SUBJECT;

/**
 * {@link CredentialGenerator} for {@link CredentialFormat#VC1_0_JWT}. Creates VCDM 1.1 credentials and signs them as
 * JWTs that carry the credential in the {@code vc} claim. The claims of the credential subject are taken from the
 * {@code credentialSubject} entry of the given claims, which must be present. Only credentials with a single subject
 * can be signed.
 */
public class JwtCredentialGenerator implements CredentialGenerator {


    private final TokenGenerationService tokenGenerationService;
    private final Clock clock;
    private final CredentialStatusClaims credentialStatusClaims = new CredentialStatusClaims();

    public JwtCredentialGenerator(TokenGenerationService tokenGenerationService, Clock clock) {
        this.tokenGenerationService = tokenGenerationService;
        this.clock = clock;
    }

    @Override
    public Result<VerifiableCredentialContainer> generateCredential(String participantContextId, CredentialDefinition definition, String privateKeyAlias, String publicKeyId, String issuerId, String holderDid, Map<String, Object> claims) {

        var subjectResult = getCredentialSubject(claims);
        if (subjectResult.failed()) {
            return subjectResult.mapFailure();
        }

        var credential = generateVerifiableCredential(definition.getAdditionalContext(), definition.getCredentialType(), definition.getValidity(), issuerId, holderDid, subjectResult.getContent())
                .build();
        return signCredentialInternal(participantContextId, credential, privateKeyAlias, publicKeyId, issuerId, holderDid, VERIFIABLE_CREDENTIAL, definition.getCredentialType())
                .map(token -> new VerifiableCredentialContainer(token, CredentialFormat.VC1_0_JWT, credential));
    }

    @Override
    public Result<String> signCredential(String participantContextId, VerifiableCredential credential, String privateKeyAlias, String publicKeyId) {
        var issuerId = credential.getIssuer().id();
        var type = credential.getType().toArray(new String[0]);
        var holderDid = credential.getCredentialSubject().iterator().next().getId();

        return signCredentialInternal(participantContextId, credential, privateKeyAlias, publicKeyId, issuerId, holderDid, type);
    }

    private Result<String> signCredentialInternal(String participantContextId, VerifiableCredential credential, String privateKeyAlias, String publicKeyId, String issuerId, String holderDid, String... types) {
        var composedKeyId = publicKeyId.startsWith(issuerId) ? publicKeyId : issuerId + "#" + publicKeyId;

        TokenDecorator tokenDecorator = tokenBuilder -> {
            var builder = tokenBuilder
                    .claims(ISSUER, credential.getIssuer().id())
                    .claims(ISSUED_AT, Date.from(clock.instant()))
                    .claims(NOT_BEFORE, Date.from(credential.getIssuanceDate()))
                    // VC-JWT maps jti to the credential's id
                    .claims(JWT_ID, ofNullable(credential.getId()).orElseGet(() -> "urn:uuid:" + UUID.randomUUID()))
                    .claims(SUBJECT, holderDid)
                    .claims(VERIFIABLE_CREDENTIAL_CLAIM, createVcClaim(credential, types));

            if (credential.getExpirationDate() != null) {
                tokenBuilder.claims(EXPIRATION_TIME, Date.from(credential.getExpirationDate()));
            }

            return builder;
        };

        return tokenGenerationService.generate(participantContextId, privateKeyAlias, tokenDecorator, new KeyIdDecorator(composedKeyId))
                .map(TokenRepresentation::getToken);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private VerifiableCredential.Builder generateVerifiableCredential(List<String> additionalContext, String type, long validity, String issuer, String holderId, Map<String, Object> credentialSubject) {
        var ctx = new LinkedHashSet<>();
        ctx.add(VcConstants.W3C_CREDENTIALS_URL);
        ctx.addAll(additionalContext);
        return VerifiableCredential.Builder.newInstance()
                .id("urn:uuid:" + UUID.randomUUID())
                .contexts(new ArrayList<>(ctx))
                .issuer(new Issuer(issuer))
                .dataModelVersion(DataModelVersion.V_1_1)
                .issuanceDate(Instant.now(clock))
                .expirationDate(Instant.now(clock).plusSeconds(validity))
                .types(List.of(VERIFIABLE_CREDENTIAL, type))
                .credentialSubject(CredentialSubject.Builder.newInstance()
                        .id(holderId)
                        .claims(credentialSubject)
                        .build());
    }

    @SuppressWarnings("unchecked")
    private Result<Map<String, Object>> getCredentialSubject(Map<String, Object> claims) {
        if (!claims.containsKey(CREDENTIAL_SUBJECT)) {
            return Result.failure("Missing credentialSubject in claims");
        }
        return Result.success((Map<String, Object>) claims.get(CREDENTIAL_SUBJECT));
    }

    private Map<String, Object> createVcClaim(VerifiableCredential verifiableCredential, String... type) {
        var ctx = new LinkedHashSet<>();
        ctx.add(VcConstants.W3C_CREDENTIALS_URL);
        ctx.addAll(verifiableCredential.getContext());
        var claims = new HashMap<>(
                Map.of(JsonLdKeywords.CONTEXT, ctx,
                        TYPE, Arrays.asList(type),
                        "id", verifiableCredential.getId(),
                        "issuanceDate", verifiableCredential.getIssuanceDate().toString(),
                        "issuer", verifiableCredential.getIssuer().id(),
                        CREDENTIAL_SUBJECT, credentialSubjectClaims(verifiableCredential)
                ));
        if (verifiableCredential.getExpirationDate() != null) {
            claims.put("expirationDate", verifiableCredential.getExpirationDate().toString());
        }
        if (verifiableCredential.getDescription() != null) {
            claims.put("description", verifiableCredential.getDescription());
        }
        if (verifiableCredential.getName() != null) {
            claims.put("name", verifiableCredential.getName());
        }

        credentialStatusClaims.of(verifiableCredential).ifPresent(status -> claims.put(CREDENTIAL_STATUS, status));
        return claims;
    }

    private Map<String, Object> credentialSubjectClaims(VerifiableCredential verifiableCredential) {
        if (verifiableCredential.getCredentialSubject().size() == 1) {
            return CredentialSubjectClaims.of(verifiableCredential.getCredentialSubject().get(0));
        } else {
            throw new UnsupportedOperationException("Only one credential subject is supported");
        }
    }

}
