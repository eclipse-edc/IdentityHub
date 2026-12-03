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

package org.eclipse.edc.identityhub.tests.fixtures;

import io.restassured.http.Header;
import org.eclipse.edc.api.authentication.OauthServer;
import org.eclipse.edc.iam.did.spi.document.Service;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialSubject;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.Issuer;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.identityhub.tests.fixtures.credentialservice.IdentityHub;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.eclipse.edc.identityhub.tests.fixtures.common.AbstractIdentityHub.SUPER_USER;

public class TestFunctions {

    /**
     * Create a token-based authorization header for the given participant context id. The participant context is created
     * if it does not yet exist
     */
    public static Header authorizeTokenBased(String participantContextId, IdentityHub identityHub) {
        if (SUPER_USER.equals(participantContextId)) {
            return new Header("x-api-key", identityHub.createSuperUser().apiKey());
        }
        return new Header("x-api-key", identityHub.createParticipant(participantContextId).apiKey());
    }

    /**
     * Create an OAuth2 authorization header for the given participant context id. The participant context is created if it
     * does not yet exist.
     */
    public static Header authorizeOauth2(String participantContextId, IdentityHub identityHub, OauthServer server) {
        String scopes;
        if (SUPER_USER.equals(participantContextId)) {
            identityHub.createSuperUser();
            scopes = "identity-api:admin issuer-admin-api:admin";
        } else {
            identityHub.createParticipant(participantContextId);
            scopes = "identity-api:read identity-api:write issuer-admin-api:read issuer-admin-api:write";
        }

        return new Header("Authorization", "Bearer " + server.createToken(participantContextId, scopes));
    }

    public static ParticipantManifest.Builder createNewParticipant() {
        return createNewParticipant("did:web:another:participant:" + UUID.randomUUID());
    }

    public static ParticipantManifest.Builder createNewParticipant(String did) {
        return ParticipantManifest.Builder.newInstance()
                .participantContextId("another-participant")
                .active(false)
                .did(did)
                .serviceEndpoint(new Service(did + "#test-service", "test-service-type", "https://test.com"))
                .key(createKeyDescriptor(did).build());
    }

    public static KeyDescriptor.Builder createKeyDescriptor(String did) {
        return KeyDescriptor.Builder.newInstance()
                .usage(Set.of(KeyPairUsage.PRESENTATION_SIGNING))
                .privateKeyAlias("another-alias")
                .keyGeneratorParams(Map.of("algorithm", "EdDSA", "curve", "Ed25519"))
                .keyId(did + "#another-keyid");
    }

    public static VerifiableCredential createCredential() {
        return VerifiableCredential.Builder.newInstance()
                .id(UUID.randomUUID().toString())
                .type("test-type")
                .issuanceDate(Instant.now())
                .issuer(new Issuer("did:web:issuer"))
                .context("https://example.com/contexts/v1")
                .credentialSubject(CredentialSubject.Builder.newInstance().id("id").claim("foo", "bar").build())
                .build();
    }
}
