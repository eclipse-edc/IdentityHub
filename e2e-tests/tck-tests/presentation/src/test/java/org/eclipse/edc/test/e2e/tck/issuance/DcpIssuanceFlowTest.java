/*
 *  Copyright (c) 2025 Metaform Systems Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems Inc. - initial API and implementation
 *       Sopra Steria SE - run the DCP TCK 1.3.0
 *
 */

package org.eclipse.edc.test.e2e.tck.issuance;

import com.nimbusds.jose.jwk.ECKey;
import org.assertj.core.api.Assertions;
import org.eclipse.dataspacetck.core.system.ConsoleMonitor;
import org.eclipse.dataspacetck.runtime.TckRuntime;
import org.eclipse.edc.iam.did.spi.document.Service;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.RevocationServiceRegistry;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderCredentialRequest;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState;
import org.eclipse.edc.identityhub.spi.credential.request.store.HolderCredentialRequestStore;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.participantcontext.model.CreateParticipantContextResponse;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.identityhub.tests.fixtures.DefaultRuntimes;
import org.eclipse.edc.identityhub.tests.fixtures.credentialservice.IdentityHub;
import org.eclipse.edc.junit.extensions.ComponentRuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.spi.security.Vault;
import org.eclipse.edc.test.e2e.tck.TckTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.VerifiableCredentialTestUtil.generateEcKey;
import static org.eclipse.edc.util.io.Ports.getFreePort;
import static org.mockito.Mockito.mock;

@TckTest
public class DcpIssuanceFlowTest {
    private static final String ISSUANCE_CORRELATION_ID = "issuance-correlation-id";
    private static final String TEST_PARTICIPANT_CONTEXT_ID = "holder";
    private static final RevocationServiceRegistry REVOCATION_LIST_REGISTRY = mock();
    private static final int CALLBACK_PORT = getFreePort();
    @RegisterExtension
    static final RuntimeExtension IDENTITY_HUB_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
            .name("identity-hub")
            .modules(DefaultRuntimes.IdentityHub.MODULES)
            .endpoints(DefaultRuntimes.IdentityHub.ENDPOINTS.build())
            .configurationProvider(DefaultRuntimes.IdentityHub::config)
            .paramProvider(IdentityHub.class, IdentityHub::forContext)
            .build()
            .registerServiceMock(RevocationServiceRegistry.class, REVOCATION_LIST_REGISTRY);

    private static final List<String> HOLDER_REQUESTS = List.of(
            ISSUANCE_CORRELATION_ID
    );
    // the TCK derives its Issuer DID from the callback address, and it must stay resolvable there. Pinning it explicitly
    // keeps the DID the TCK signs and delivers with identical to the one the seeded credential request was addressed to.
    private static final String ISSUER_DID = "did:web:localhost%%3A%s:issuer".formatted(CALLBACK_PORT);
    public String holderDid;
    private ECKey holderKey;

    @BeforeEach
    void setup(IdentityHub identityHub, HolderCredentialRequestStore requestStore) {

        holderDid = identityHub.didFor(TEST_PARTICIPANT_CONTEXT_ID);
        holderKey = generateEcKey(holderDid + "#key1");

        HOLDER_REQUESTS.forEach(requestId -> {
            // fake credentials
            requestStore.save(HolderCredentialRequest.Builder.newInstance()
                    .issuerDid(ISSUER_DID)
                    .participantContextId(TEST_PARTICIPANT_CONTEXT_ID)
                    .requestId(requestId)
                    .state(HolderRequestState.REQUESTED.code())
                    // no issuerPid yet: it is whatever the Issuer reports when it delivers the credentials
                    // the TCK delivers VC 1.1 JWT or VC 2.0 JOSE credentials depending on dataspacetck.credential.profile
                    // (default since DCP TCK 1.3.0: vc20-bssl/jwt), and only requested formats are stored
                    .requestedCredential("membershipCredential-id", "MembershipCredential", "VC1_0_JWT")
                    .requestedCredential("sensitiveDataCredential-id", "SensitiveDataCredential", "VC1_0_JWT")
                    .requestedCredential("membershipCredential-vc20-id", "MembershipCredential", "VC2_0_JOSE")
                    .requestedCredential("sensitiveDataCredential-vc20-id", "SensitiveDataCredential", "VC2_0_JOSE")
                    .build());
        });
    }

    @DisplayName("Run TCK Issuance Flow tests")
    @Test
    void runIssuanceFlowTests(IdentityHub identityHub) {
        var monitor = new ConsoleMonitor(true, true);

        var credentialsPort = identityHub.getCredentialsEndpoint().getUrl().getPort();
        var credentialsPath = identityHub.getCredentialsEndpoint().getUrl().getPath();

        var stsPort = identityHub.getStsEndpoint().getUrl().getPort();
        var stsPath = identityHub.getStsEndpoint().getUrl().getPath();

        var baseCallbackUrl = "http://localhost:%s".formatted(CALLBACK_PORT);
        var baseCredentialServiceUrl = "http://localhost:%s%s/v1/participants/%s".formatted(credentialsPort, credentialsPath, TEST_PARTICIPANT_CONTEXT_ID);
        var baseCallbackUri = URI.create(baseCallbackUrl);
        var response = createParticipant(identityHub, baseCredentialServiceUrl);

        var properties = new HashMap<String, String>();
        properties.put("dataspacetck.callback.address", baseCallbackUrl);
        properties.put("dataspacetck.host", baseCallbackUri.getHost());
        properties.put("dataspacetck.port", String.valueOf(baseCallbackUri.getPort()));
        properties.put("dataspacetck.launcher", "org.eclipse.dataspacetck.dcp.system.DcpSystemLauncher");
        properties.put("dataspacetck.did.holder", holderDid);
        properties.put("dataspacetck.did.issuer", ISSUER_DID);
        properties.put("dataspacetck.sts.url", "http://localhost:%s%s".formatted(stsPort, stsPath));
        properties.put("dataspacetck.sts.client.id", response.clientId());
        properties.put("dataspacetck.sts.client.secret", response.clientSecret());
        properties.put("dataspacetck.credentials.correlation.id", ISSUANCE_CORRELATION_ID);

        var result = TckRuntime.Builder.newInstance()
                .properties(properties)
                .addPackage("org.eclipse.dataspacetck.dcp.verification.issuance.cs")
                .monitor(monitor)
                .build()
                .execute();

        if (!result.getFailures().isEmpty()) {
            var failures = result.getFailures().stream()
                    .map(f -> "- " + f.getTestIdentifier().getDisplayName() + " (" + f.getException() + ")")
                    .collect(Collectors.joining("\n"));
            Assertions.fail(result.getTotalFailureCount() + " TCK test cases failed:\n" + failures);
        }
    }

    private CreateParticipantContextResponse createParticipant(IdentityHub identityHub, String credentialServiceUrl) {
        var service = identityHub.getService(IdentityHubParticipantContextService.class);
        var vault = identityHub.getService(Vault.class);

        var privateKeyAlias = "%s-privatekey-alias".formatted(TEST_PARTICIPANT_CONTEXT_ID);
        vault.storeSecret(TEST_PARTICIPANT_CONTEXT_ID, privateKeyAlias, holderKey.toJSONString());
        var manifest = ParticipantManifest.Builder.newInstance()
                .participantContextId(TEST_PARTICIPANT_CONTEXT_ID)
                .did(holderDid)
                .active(true)
                .serviceEndpoint(new Service(holderDid + "#credential-service", "CredentialService", credentialServiceUrl))
                .key(KeyDescriptor.Builder.newInstance()
                        .usage(Set.of(KeyPairUsage.PRESENTATION_SIGNING))
                        .publicKeyJwk(holderKey.toPublicJWK().toJSONObject())
                        .privateKeyAlias(privateKeyAlias)
                        .keyId(holderKey.getKeyID())
                        .build())
                .build();
        return service.createParticipantContext(manifest)
                .orElseThrow(f -> new RuntimeException(f.getFailureDetail()));
    }

}
