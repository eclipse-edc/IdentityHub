/*
 *  Copyright (c) 2025 Amadeus IT Group.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Amadeus IT Group - initial API and implementation
 *
 */

package org.eclipse.edc.issuerservice.publisher;

import org.eclipse.edc.boot.system.injection.ObjectFactory;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialSubject;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.Issuer;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.junit.extensions.DependencyInjectionExtension;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.spi.system.Hostname;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.spi.system.configuration.ConfigFactory;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.eclipse.edc.web.spi.WebService;
import org.eclipse.edc.web.spi.configuration.PortMappingRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(DependencyInjectionExtension.class)
class LocalStatusListCredentialPublisherExtensionTest {

    private static final String CUSTOM_STATUS_LIST_CALLBACK_ADDRESS = "edc.statuslist.callback.address";
    private static final String DEFAULT_HOST = "localhost";
    private static final int DEFAULT_PORT = 9999;
    private static final String DEFAULT_STATUS_LIST_PATH = "/statuslist";
    private static final String CUSTOM_CALLBACK_ADDRESS = "http://example.com" + DEFAULT_STATUS_LIST_PATH;
    private static final String RAW_CREDENTIAL = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIiwibmFtZSI6IkpvaG4gRG9lIiwiaWF0IjoxNTE2MjM5MDIyfQ.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c";
    private static final String CREDENTIAL_ID = "credentialId";
    private static final String TEST_CREDENTIAL = "TestCredential";
    private static final String DID_WEB_ISSUER = "did:web:issuer";
    private final Monitor monitor = mock();
    private final Hostname hostname = mock();
    private final VerifiableCredential credential = VerifiableCredential.Builder.newInstance()
            .type(TEST_CREDENTIAL)
            .credentialSubject(new CredentialSubject())
            .issuer(new Issuer(DID_WEB_ISSUER))
            .issuanceDate(Instant.now())
            .id(CREDENTIAL_ID)
            .build();

    private final VerifiableCredentialResource credentialResource = VerifiableCredentialResource.Builder.newStatusList()
            .issuerId(DID_WEB_ISSUER)
            .holderId(DID_WEB_ISSUER)
            .credential(new VerifiableCredentialContainer(RAW_CREDENTIAL, CredentialFormat.VC1_0_JWT, credential))
            .build();

    private static String getStatusListPublicUrl(ObjectFactory factory) {
        var localStatusListCredentialPublisherExtension = factory.constructInstance(LocalStatusListCredentialPublisherExtension.class);
        var statusListCredentialPublisher = localStatusListCredentialPublisherExtension.createInMemoryStatusListCredentialPublisher();
        assertThat(statusListCredentialPublisher).isInstanceOf(LocalCredentialPublisher.class);
        return statusListCredentialPublisher.publicUrl(CREDENTIAL_ID);
    }

    @BeforeEach
    void setUp(ServiceExtensionContext context) {
        TransactionContext transactionContext = spy(TransactionContext.class);
        CredentialStore credentialStore = mock(CredentialStore.class);
        context.registerService(TransactionContext.class, transactionContext);
        context.registerService(CredentialStore.class, credentialStore);
        context.registerService(Hostname.class, hostname);
        context.registerService(Monitor.class, monitor);
        context.registerService(PortMappingRegistry.class, mock());
        context.registerService(WebService.class, mock());

        when(transactionContext.execute((TransactionContext.ResultTransactionBlock<String>) any())).thenAnswer(invocation -> {
            TransactionContext.ResultTransactionBlock<String> block = invocation.getArgument(0);
            return block.execute();
        });
        StoreResult<VerifiableCredentialResource> verifiableCredentialResourceStoreResult = StoreResult.success(credentialResource);
        when(credentialStore.findById(any(), any())).thenReturn(verifiableCredentialResourceStoreResult);
        when(credentialStore.update(credentialResource)).thenReturn(StoreResult.success());
        when(hostname.get()).thenReturn(DEFAULT_HOST);
    }

    @DisplayName("Verifies if custom callback address is set for status list")
    @Test
    void createInMemoryStatusListCredentialPublisher_whenCustomStatusListCallbackAddressIsSet_shouldSetStatusListWithCustomAddress(ServiceExtensionContext context, ObjectFactory factory) {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(CUSTOM_STATUS_LIST_CALLBACK_ADDRESS, CUSTOM_CALLBACK_ADDRESS)));
        assertEquals(CUSTOM_CALLBACK_ADDRESS + "/" + CREDENTIAL_ID, getStatusListPublicUrl(factory));
    }

    @DisplayName("Verifies if default callback address is set for status list")
    @Test
    void createInMemoryStatusListCredentialPublisher_whenCustomStatusListCallbackAddressIsNotSet_shouldSetStatusListWithDefaultAddress(ObjectFactory factory) {
        String defaultUrl = "http://%s:%s%s".formatted(DEFAULT_HOST, DEFAULT_PORT, DEFAULT_STATUS_LIST_PATH);
        assertEquals(defaultUrl + "/" + CREDENTIAL_ID, getStatusListPublicUrl(factory));
    }

    @Test
    void initialize_whenCallbackAddressIsNotSet_shouldWarn(ServiceExtensionContext context, ObjectFactory factory) {
        factory.constructInstance(LocalStatusListCredentialPublisherExtension.class).initialize(context);

        verify(monitor).warning(contains("'http://<host name>:%s%s', which does not use https".formatted(DEFAULT_PORT, DEFAULT_STATUS_LIST_PATH)));
    }

    @Test
    void initialize_whenCallbackAddressUsesHttps_shouldNotWarn(ServiceExtensionContext context, ObjectFactory factory) {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(CUSTOM_STATUS_LIST_CALLBACK_ADDRESS, "https://example.com" + DEFAULT_STATUS_LIST_PATH)));

        factory.constructInstance(LocalStatusListCredentialPublisherExtension.class).initialize(context);

        verify(monitor, never()).warning(anyString());
    }

    @Test
    void initialize_whenCallbackAddressIsSet_shouldNotResolveHostname(ServiceExtensionContext context, ObjectFactory factory) {
        when(hostname.get()).thenThrow(new IllegalStateException("host name not known yet"));
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(CUSTOM_STATUS_LIST_CALLBACK_ADDRESS, "https://example.com" + DEFAULT_STATUS_LIST_PATH)));

        var extension = factory.constructInstance(LocalStatusListCredentialPublisherExtension.class);

        assertThatNoException().isThrownBy(() -> extension.initialize(context));
        verify(hostname, never()).get();
    }

    @Test
    void createInMemoryStatusListCredentialPublisher_whenCallbackAddressIsSet_shouldNotResolveHostname(ServiceExtensionContext context, ObjectFactory factory) {
        when(hostname.get()).thenThrow(new IllegalStateException("host name not known yet"));
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(CUSTOM_STATUS_LIST_CALLBACK_ADDRESS, CUSTOM_CALLBACK_ADDRESS)));

        assertThat(getStatusListPublicUrl(factory)).isEqualTo(CUSTOM_CALLBACK_ADDRESS + "/" + CREDENTIAL_ID);
        verify(hostname, never()).get();
    }

    @Test
    void initialize_whenCallbackAddressIsNotSet_shouldNotResolveHostname(ServiceExtensionContext context, ObjectFactory factory) {
        when(hostname.get()).thenThrow(new IllegalStateException("host name not known yet"));

        var extension = factory.constructInstance(LocalStatusListCredentialPublisherExtension.class);

        assertThatNoException().isThrownBy(() -> extension.initialize(context));
        assertThatNoException().isThrownBy(extension::createInMemoryStatusListCredentialPublisher);
        verify(hostname, never()).get();
    }

    @Test
    void initialize_whenCallbackAddressUsesHttp_shouldWarnWithAddress(ServiceExtensionContext context, ObjectFactory factory) {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(CUSTOM_STATUS_LIST_CALLBACK_ADDRESS, CUSTOM_CALLBACK_ADDRESS)));

        factory.constructInstance(LocalStatusListCredentialPublisherExtension.class).initialize(context);

        verify(monitor).warning(contains(CUSTOM_CALLBACK_ADDRESS));
    }

    @Test
    void publicUrl_whenCallbackAddressIsNotSet_shouldFailWhileHostnameIsUnknown(ServiceExtensionContext context, ObjectFactory factory) {
        when(hostname.get()).thenThrow(new IllegalStateException("host name not known yet"));
        var extension = factory.constructInstance(LocalStatusListCredentialPublisherExtension.class);
        extension.initialize(context);
        var publisher = extension.createInMemoryStatusListCredentialPublisher();

        assertThatThrownBy(() -> publisher.publicUrl(CREDENTIAL_ID))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("host name not known yet");
    }

    @Test
    void publicUrl_whenCallbackAddressIsNotSet_shouldUseHostnameKnownAfterStart(ServiceExtensionContext context, ObjectFactory factory) {
        when(hostname.get()).thenThrow(new IllegalStateException("host name not known yet"));
        var extension = factory.constructInstance(LocalStatusListCredentialPublisherExtension.class);
        extension.initialize(context);
        var publisher = extension.createInMemoryStatusListCredentialPublisher();

        doReturn("issuer.example.com").when(hostname).get();

        assertThat(publisher.publicUrl(CREDENTIAL_ID))
                .isEqualTo("http://issuer.example.com:%s%s/%s".formatted(DEFAULT_PORT, DEFAULT_STATUS_LIST_PATH, CREDENTIAL_ID));
    }

    @Test
    void publicUrl_whenCallbackAddressIsNotSet_shouldFollowHostnameChanges(ObjectFactory factory) {
        var publisher = factory.constructInstance(LocalStatusListCredentialPublisherExtension.class).createInMemoryStatusListCredentialPublisher();

        when(hostname.get()).thenReturn("first.example.com", "second.example.com");

        assertThat(publisher.publicUrl(CREDENTIAL_ID)).startsWith("http://first.example.com:");
        assertThat(publisher.publicUrl(CREDENTIAL_ID)).startsWith("http://second.example.com:");
    }
}
