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

package org.eclipse.edc.test.e2e.tck.presentation;

import com.nimbusds.jose.jwk.ECKey;
import org.eclipse.edc.iam.did.spi.document.Service;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.RevocationServiceRegistry;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderCredentialRequest;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState;
import org.eclipse.edc.identityhub.spi.credential.request.store.HolderCredentialRequestStore;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.participantcontext.model.CreateParticipantContextResponse;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.identityhub.tests.fixtures.DefaultRuntimes;
import org.eclipse.edc.identityhub.tests.fixtures.credentialservice.IdentityHub;
import org.eclipse.edc.junit.extensions.ComponentRuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.junit.utils.Endpoints;
import org.eclipse.edc.spi.monitor.ConsoleMonitor;
import org.eclipse.edc.spi.security.Vault;
import org.eclipse.edc.spi.system.configuration.ConfigFactory;
import org.eclipse.edc.test.e2e.tck.TckTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage.PRESENTATION_SIGNING;
import static org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage.TOKEN_SIGNING;
import static org.eclipse.edc.identityhub.verifiablecredentials.testfixtures.VerifiableCredentialTestUtil.generateEcKey;
import static org.eclipse.edc.util.io.Ports.getFreePort;
import static org.mockito.Mockito.mock;

/**
 * Asserts the correct functionality of the presentation flow according to the Technology Compatibility Kit (TCK).
 * <p>
 * IdentityHub is started in an in-mem runtime, the TCK is started in another runtime, and executes its test cases against
 * IdentityHubs Presentation API.
 *
 * @see <a href="https://github.com/eclipse-dataspacetck/dcp-tck">Eclipse Dataspace TCK - DCP</a>
 */
@TckTest
@Testcontainers
public class DcpPresentationFlowWithDockerTest {
    public static final String ISSUANCE_CORRELATION_ID = UUID.randomUUID().toString();
    private static final String TEST_PARTICIPANT_CONTEXT_ID = "holder";
    private static final RevocationServiceRegistry REVOCATION_LIST_REGISTRY = mock();
    private static final int CALLBACK_PORT = getFreePort();
    private static final Endpoints ENDPOINTS = Endpoints.Builder.newInstance()
            .endpoint("credentials", () -> URI.create("http://host.docker.internal:" + getFreePort() + "/api/credentials"))
            .endpoint("sts", () -> URI.create("http://host.docker.internal:" + getFreePort() + "/api/sts"))
            .endpoint("issuance", () -> URI.create("http://host.docker.internal:" + getFreePort() + "/api/issuance"))
            .endpoint("statuslist", () -> URI.create("http://host.docker.internal:" + getFreePort() + "/api/identity"))
            .endpoint("identity", () -> URI.create("http://host.docker.internal:" + getFreePort() + "/api/statuslist"))
            .endpoint("did", () -> URI.create("http://host.docker.internal:" + getFreePort() + "/"))
            .build();

    @RegisterExtension
    static final RuntimeExtension IDENTITY_HUB_EXTENSION = ComponentRuntimeExtension.Builder.newInstance()
            .name("identity-hub")
            .modules(DefaultRuntimes.IdentityHub.MODULES)
            .endpoints(ENDPOINTS)
            // VC-JOSE-COSE: the VP JWT itself is the secured presentation, which is what the TCK verifies
            .configurationProvider(() -> DefaultRuntimes.IdentityHub.config()
                    .merge(ConfigFactory.fromMap(Map.of("edc.iam.presentation.vcdm20.plain.enabled", "true"))))
            .paramProvider(IdentityHub.class, IdentityHub::forContext)
            .build()
            .registerServiceMock(RevocationServiceRegistry.class, REVOCATION_LIST_REGISTRY);
    // the TCK seeds the credentials through the Storage API, which only accepts them from the Issuer the seeded
    // request was addressed to. The container binds the callback port 1:1, so the Holder reaches the TCK's DID
    // document at localhost; pinning the DID keeps both sides on the same value.
    private static final String ISSUER_DID = "did:web:localhost%%3A%s:issuer".formatted(CALLBACK_PORT);
    public String holderDid;
    private ECKey holderKey;

    @BeforeEach
    void setup(IdentityHub identityHub, HolderCredentialRequestStore requestStore) {

        holderDid = identityHub.didFor(TEST_PARTICIPANT_CONTEXT_ID);
        holderKey = generateEcKey(holderDid + "#key1");

        // fake credentials
        requestStore.save(HolderCredentialRequest.Builder.newInstance()
                .issuerDid(ISSUER_DID)
                .participantContextId(TEST_PARTICIPANT_CONTEXT_ID)
                .requestId(ISSUANCE_CORRELATION_ID)
                .state(HolderRequestState.REQUESTED.code())
                // no issuerPid yet: it is whatever the Issuer reports when it delivers the credentials
                // the TCK delivers VC 1.1 JWT or VC 2.0 JOSE credentials depending on dataspacetck.credential.profile
                // (default since DCP TCK 1.3.0: vc20-bssl/jwt), and only requested formats are stored
                .requestedCredential("membershipCredential-id", "MembershipCredential", "VC1_0_JWT")
                .requestedCredential("sensitiveDataCredential-id", "SensitiveDataCredential", "VC1_0_JWT")
                .requestedCredential("membershipCredential-vc20-id", "MembershipCredential", "VC2_0_JOSE")
                .requestedCredential("sensitiveDataCredential-vc20-id", "SensitiveDataCredential", "VC2_0_JOSE")
                .build());
    }

    @DisplayName("Run TCK Presentation Flow tests (using docker)")
    @Test
    void runPresentationFlowTestsDocker(IdentityHub identityHub) throws InterruptedException {

        var monitor = new ConsoleMonitor("TCK", ConsoleMonitor.Level.DEBUG, true);
        var credentialsPort = identityHub.getCredentialsEndpoint().getUrl().getPort();
        var credentialsPath = identityHub.getCredentialsEndpoint().getUrl().getPath();

        var stsPort = identityHub.getStsEndpoint().getUrl().getPort();
        var stsPath = identityHub.getStsEndpoint().getUrl().getPath();

        var baseCallbackAddress = "http://0.0.0.0:%s".formatted(CALLBACK_PORT);
        var baseCredentialServiceUrl = "http://host.docker.internal:%s%s/v1/participants/%s".formatted(credentialsPort, credentialsPath, TEST_PARTICIPANT_CONTEXT_ID);
        var baseCallbackUri = URI.create(baseCallbackAddress);

        var response = createParticipant(identityHub, baseCredentialServiceUrl);

        try (var tckContainer = new GenericContainer<>("eclipsedataspacetck/dcp-tck-runtime:1.3.0")
                .withExtraHost("host.docker.internal", "host-gateway")
                .withExposedPorts(CALLBACK_PORT)
                .withEnv(Map.ofEntries(
                        entry("dataspacetck.callback.address", baseCallbackAddress),
                        entry("dataspacetck.host", baseCallbackUri.getHost()),
                        entry("dataspacetck.port", String.valueOf(baseCallbackUri.getPort())),
                        entry("dataspacetck.launcher", "org.eclipse.dataspacetck.dcp.system.DcpSystemLauncher"),
                        entry("dataspacetck.did.holder", holderDid),
                        entry("dataspacetck.did.issuer", ISSUER_DID),
                        entry("dataspacetck.sts.url", "http://host.docker.internal:%s%s".formatted(stsPort, stsPath)),
                        entry("dataspacetck.sts.client.id", response.clientId()),
                        entry("dataspacetck.sts.client.secret", response.clientSecret()),
                        entry("dataspacetck.credentials.correlation.id", ISSUANCE_CORRELATION_ID),
                        entry("dataspacetck.test.package", "org.eclipse.dataspacetck.dcp.verification.presentation.cs")
                ))
        ) {
            tckContainer.setPortBindings(List.of("%s:%s".formatted(CALLBACK_PORT, CALLBACK_PORT)));
            tckContainer.start();
            var latch = new CountDownLatch(1);
            var hasFailed = new AtomicBoolean(false);
            tckContainer.followOutput(outputFrame -> {
                monitor.info(outputFrame.getUtf8String());
                if (outputFrame.getUtf8String().toLowerCase().contains("there were failing tests")) {
                    hasFailed.set(true);
                }
                if (outputFrame.getUtf8String().toLowerCase().contains("test run complete")) {
                    latch.countDown();
                }

            });

            assertThat(latch.await(1, TimeUnit.MINUTES)).isTrue();
            assertThat(hasFailed.get()).describedAs("There were failing TCK tests, please check the log output above").isFalse();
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
                        .usage(Set.of(PRESENTATION_SIGNING, TOKEN_SIGNING))
                        .publicKeyJwk(holderKey.toPublicJWK().toJSONObject())
                        .privateKeyAlias(privateKeyAlias)
                        .keyId(holderKey.getKeyID())
                        .build())
                .build();
        return service.createParticipantContext(manifest)
                .orElseThrow(f -> new RuntimeException(f.getFailureDetail()));
    }

}
