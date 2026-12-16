/*
 *  Copyright (c) 2023 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.did;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.OctetSequenceKeyGenerator;
import org.eclipse.edc.iam.did.spi.document.DidDocument;
import org.eclipse.edc.iam.did.spi.document.Service;
import org.eclipse.edc.iam.did.spi.document.VerificationMethod;
import org.eclipse.edc.identityhub.spi.did.DidDocumentPublisher;
import org.eclipse.edc.identityhub.spi.did.DidDocumentPublisherRegistry;
import org.eclipse.edc.identityhub.spi.did.model.DidResource;
import org.eclipse.edc.identityhub.spi.did.model.DidState;
import org.eclipse.edc.identityhub.spi.did.store.DidResourceStore;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairActivated;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairDeactivated;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairRevoked;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextUpdated;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.identityhub.transaction.TrackingTransactionContext;
import org.eclipse.edc.keys.KeyParserRegistryImpl;
import org.eclipse.edc.keys.keyparsers.JwkParser;
import org.eclipse.edc.keys.keyparsers.PemParser;
import org.eclipse.edc.participantcontext.spi.store.ParticipantContextStore;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContext;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContextState;
import org.eclipse.edc.spi.event.Event;
import org.eclipse.edc.spi.event.EventEnvelope;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.query.SortOrder;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceFailure;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.spi.telemetry.Telemetry;
import org.eclipse.edc.transaction.spi.NoopTransactionContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatcher;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.list;
import static org.eclipse.edc.iam.did.spi.document.DidConstants.JSON_WEB_KEY_2020;
import static org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext.API_TOKEN_ALIAS;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class DidDocumentServiceImplTest {
    public static final String TEST_DID = "did:web:testdid";
    private static final String TEST_PARTICIPANT_ID = "test-participant";
    private final DidResourceStore didResourceStoreMock = mock();
    private final DidDocumentPublisherRegistry publisherRegistry = mock();
    private final DidDocumentPublisher publisherMock = mock();
    private final ParticipantContextStore participantContextServiceMock = mock();
    private DidDocumentServiceImpl service;
    private Monitor monitorMock;

    @BeforeEach
    void setUp() {
        var trx = new NoopTransactionContext();
        when(publisherRegistry.getPublisher(startsWith("did:web:"))).thenReturn(publisherMock);

        var registry = new KeyParserRegistryImpl();
        registry.register(new JwkParser(new ObjectMapper(), mock()));
        registry.register(new PemParser(mock()));
        monitorMock = mock();
        service = new DidDocumentServiceImpl(trx, didResourceStoreMock, publisherRegistry, participantContextServiceMock, monitorMock, registry, new Telemetry());

        when(participantContextServiceMock.findById(any())).thenReturn(StoreResult.success(ParticipantContext.Builder.newInstance()
                .participantContextId(TEST_PARTICIPANT_ID)
                .identity("did:web:testdid")
                .property(API_TOKEN_ALIAS, "token")
                .state(ParticipantContextState.ACTIVATED)
                .build()));
    }

    @Test
    void store() {
        var doc = createDidDocument().build();
        when(didResourceStoreMock.save(argThat(dr -> dr.getDocument().equals(doc)))).thenReturn(StoreResult.success());
        assertThat(service.store(doc, "test-participant")).isSucceeded();
        verify(didResourceStoreMock).save(argThat(didResource -> didResource.getState() == DidState.GENERATED.code()));
    }

    @Test
    void store_whenServiceEndpointIsInvalid_shouldFail() {
        var invalid = List.of(
                new Service("not a uri", "test-type", "https://test.com"),
                new Service("test-service", "test-type", "https://test.com"),
                new Service(null, null, null),
                new Service(TEST_DID + "#service", "", "https://test.com"),
                new Service(TEST_DID + "#service", "test-type", ""));

        assertThat(invalid).allSatisfy(endpoint -> {
            var doc = DidDocument.Builder.newInstance().id(TEST_DID).service(List.of(endpoint)).build();
            assertThat(service.store(doc, "test-participant")).isFailed()
                    .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        });
        verifyNoInteractions(didResourceStoreMock, publisherMock);
    }

    @Test
    void store_whenServiceEndpointIdIsUsedTwice_shouldFail() {
        var doc = DidDocument.Builder.newInstance().id(TEST_DID)
                .service(List.of(
                        new Service(TEST_DID + "#service", "test-type", "https://test.com"),
                        new Service(TEST_DID + "#service", "test-type", "https://other.com")))
                .build();

        assertThat(service.store(doc, "test-participant")).isFailed()
                .satisfies(failure -> {
                    assertThat(failure.getReason()).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
                    assertThat(failure.getFailureDetail()).contains("more than one service endpoint");
                });
        verifyNoInteractions(didResourceStoreMock, publisherMock);
    }

    @Test
    void addEndpoint_whenInvalid_shouldFail() {
        assertThat(service.addService(TEST_DID, new Service("new-id", "test-type", "https://test.com"))).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        assertThat(service.addService(TEST_DID, new Service(TEST_DID + "#new-id", null, "https://test.com"))).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        verifyNoInteractions(didResourceStoreMock, publisherMock);
    }

    @Test
    void replaceEndpoint_whenInvalid_shouldFail() {
        assertThat(service.replaceService(TEST_DID, new Service(TEST_DID + "#test-service", "test-type", " "))).isFailed()
                .extracting(ServiceFailure::getReason).isEqualTo(ServiceFailure.Reason.BAD_REQUEST);
        verifyNoInteractions(didResourceStoreMock, publisherMock);
    }

    @Test
    void store_alreadyExists() {
        var doc = createDidDocument().build();
        when(didResourceStoreMock.save(argThat(dr -> dr.getDocument().equals(doc)))).thenReturn(StoreResult.alreadyExists("foo"));
        assertThat(service.store(doc, "test-participant")).isFailed().detail().isEqualTo("foo");
        verify(didResourceStoreMock).save(any());
        verifyNoInteractions(publisherMock);
    }

    @Test
    void deleteById() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).state(DidState.UNPUBLISHED).document(doc).build()));
        when(didResourceStoreMock.deleteById(any())).thenReturn(StoreResult.success());

        assertThat(service.deleteById(did)).isSucceeded();

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verify(didResourceStoreMock).deleteById(did);
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock, publisherRegistry);
    }

    @Test
    void deleteById_alreadyPublished() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).state(DidState.PUBLISHED).document(doc).build()));

        assertThat(service.deleteById(did)).isFailed()
                .detail()
                .isEqualTo("Cannot delete DID '%s' because it is already published. Un-publish first!".formatted(did));

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock, publisherRegistry);
    }

    @Test
    void deleteById_notExists() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).state(DidState.UNPUBLISHED).document(doc).build()));
        when(didResourceStoreMock.deleteById(any())).thenReturn(StoreResult.notFound("test-message"));

        assertThat(service.deleteById(did)).isFailed().detail().isEqualTo("test-message");

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verify(didResourceStoreMock).deleteById(did);
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock, publisherRegistry);
    }

    @Test
    void publish() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).document(doc).build()));
        when(publisherMock.publish(did)).thenReturn(Result.success());

        assertThat(service.publish(did)).isSucceeded();

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verify(publisherMock).publish(did);
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock);
    }

    @Test
    void publish_notExist() {
        var did = "did:web:test-did";
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of());

        assertThat(service.publish(did)).isFailed()
                .detail().isEqualTo(service.notFoundMessage(did));

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock);
    }

    @Test
    void publish_noPublisherFound() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(publisherRegistry.getPublisher(any())).thenReturn(null);
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).document(doc).build()));

        assertThat(service.publish(did)).isFailed().detail()
                .isEqualTo(service.noPublisherFoundMessage(did));

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verify(publisherRegistry).getPublisher(did);
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock, publisherRegistry);
    }

    @Test
    void publish_publisherReportsError() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).document(doc).build()));
        when(publisherMock.publish(did)).thenReturn(Result.failure("test-failure"));

        assertThat(service.publish(did)).isFailed()
                .detail()
                .isEqualTo("test-failure");

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verify(publisherMock).publish(did);
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock);
    }

    @Test
    void unpublish() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).state(DidState.PUBLISHED).document(doc).build()));
        when(publisherMock.unpublish(did)).thenReturn(Result.success());
        when(participantContextServiceMock.findById(any())).thenReturn(StoreResult.success(ParticipantContext.Builder.newInstance()
                .participantContextId(TEST_PARTICIPANT_ID)
                .identity("did:web:testdid")
                .property(API_TOKEN_ALIAS, "token")
                .state(ParticipantContextState.DEACTIVATED)
                .build()));

        assertThat(service.unpublish(did)).isSucceeded();

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verify(publisherMock).unpublish(did);
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock);
    }

    @Test
    void unpublish_notExist() {
        var did = "did:web:test-did";
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of());

        assertThat(service.unpublish(did)).isFailed()
                .detail().isEqualTo(service.notFoundMessage(did));

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock);
    }

    @Test
    void unpublish_noPublisherFound() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(publisherRegistry.getPublisher(any())).thenReturn(null);
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).state(DidState.PUBLISHED).document(doc).build()));
        when(participantContextServiceMock.findById(any())).thenReturn(StoreResult.success(ParticipantContext.Builder.newInstance()
                .participantContextId(TEST_PARTICIPANT_ID)
                .identity("did:web:testdid")
                .property(API_TOKEN_ALIAS, "token")
                .state(ParticipantContextState.DEACTIVATED)
                .build()));

        assertThat(service.unpublish(did)).isFailed().detail()
                .isEqualTo(service.noPublisherFoundMessage(did));

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verify(publisherRegistry).getPublisher(did);
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock, publisherRegistry);
    }

    @Test
    void unpublish_publisherReportsError() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).state(DidState.PUBLISHED).document(doc).build()));
        when(publisherMock.unpublish(did)).thenReturn(Result.failure("test-failure"));
        when(participantContextServiceMock.findById(any())).thenReturn(StoreResult.success(ParticipantContext.Builder.newInstance()
                .participantContextId(TEST_PARTICIPANT_ID)
                .identity("did:web:testdid")
                .property(API_TOKEN_ALIAS, "token")
                .state(ParticipantContextState.DEACTIVATED)
                .build()));

        assertThat(service.unpublish(did)).isFailed()
                .detail()
                .isEqualTo("test-failure");

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verify(publisherMock).unpublish(did);
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock);
    }

    @Test
    void queryDocuments() {
        var q = QuerySpec.none();
        var doc = createDidDocument().build();
        var res = DidResource.Builder.newInstance().did(doc.getId()).state(DidState.PUBLISHED).document(doc).build();
        when(didResourceStoreMock.query(any())).thenReturn(List.of(res));

        assertThat(service.queryDocuments(q)).isSucceeded();

        verify(didResourceStoreMock).query(eq(q));
        verifyNoMoreInteractions(publisherMock, didResourceStoreMock, publisherRegistry);
    }

    @Test
    void addEndpoint() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).document(doc).build()));
        when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());
        var res = service.addService(did, new Service("did:web:testdid#new-id", "test-type", "https://test.com"));
        assertThat(res).isSucceeded();

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verify(didResourceStoreMock).update(any());
        verifyNoMoreInteractions(didResourceStoreMock, publisherMock);
    }

    @Test
    void addEndpoint_alreadyExists() {
        var newService = new Service("did:web:testdid#new-id", "test-type", "https://test.com");
        var doc = createDidDocument().service(List.of(newService)).build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).document(doc).build()));
        var res = service.addService(did, newService);
        assertThat(res).isFailed()
                .detail()
                .isEqualTo("DID 'did:web:testdid' already contains a service endpoint with ID 'did:web:testdid#new-id'.");

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verifyNoMoreInteractions(didResourceStoreMock, publisherMock);
    }

    @Test
    void addEndpoint_didNotFound() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of());
        var res = service.addService(did, new Service("did:web:testdid#test-id", "test-type", "https://test.com"));
        assertThat(res).isFailed()
                .detail()
                .isEqualTo("DID 'did:web:testdid' not found.");

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verifyNoMoreInteractions(didResourceStoreMock, publisherMock);
    }

    @Nested
    class Replace {

        @Test
        void shouldReplaceService() {
            var doc = DidDocument.Builder.newInstance().id(UUID.randomUUID().toString())
                    .service(List.of(new Service("did:web:testdid#service-id", "test-type", "https://test.com")))
                    .build();
            var did = doc.getId();
            when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).document(doc).build()));
            when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());
            var updatedService = new Service("did:web:testdid#service-id", "new-type", "https://new.com");

            var res = service.replaceService(did, updatedService);

            assertThat(res).isSucceeded();

            verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
            var captor = ArgumentCaptor.forClass(DidResource.class);
            verify(didResourceStoreMock).update(captor.capture());
            assertThat(captor.getValue()).extracting(DidResource::getDocument).extracting(DidDocument::getService)
                    .asInstanceOf(list(Service.class)).hasSize(1)
                    .first().usingRecursiveComparison().isEqualTo(updatedService);
            verifyNoMoreInteractions(didResourceStoreMock, publisherMock);
        }

        @Test
        void shouldFail_whenServiceDoesNotExist() {
            var replace = new Service("did:web:testdid#new-id", "test-type", "https://test.com");
            var doc = createDidDocument().build();
            var did = doc.getId();
            when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).document(doc).build()));

            var res = service.replaceService(did, replace);

            assertThat(res).isFailed()
                    .detail()
                    .isEqualTo("DID 'did:web:testdid' does not contain a service endpoint with ID 'did:web:testdid#new-id'.");
            verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
            verifyNoMoreInteractions(didResourceStoreMock, publisherMock);
        }

        @Test
        void shouldFail_whenDocumentNotFound() {
            var doc = createDidDocument().build();
            var did = doc.getId();
            when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of());

            var result = service.replaceService(did, new Service("did:web:testdid#test-id", "test-type", "https://test.com"));

            assertThat(result).isFailed()
                    .detail()
                    .isEqualTo("DID 'did:web:testdid' not found.");
            verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
            verifyNoMoreInteractions(didResourceStoreMock, publisherMock);
        }
    }

    @Test
    void removeEndpoint() {
        var toRemove = new Service("did:web:testdid#new-id", "test-type", "https://test.com");
        var doc = createDidDocument().service(List.of(toRemove)).build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).document(doc).build()));
        when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());

        var res = service.removeService(did, toRemove.getId());
        assertThat(res).isSucceeded();

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verify(didResourceStoreMock).update(any());
        verifyNoMoreInteractions(didResourceStoreMock, publisherMock);
    }

    @Test
    void removeEndpoint_doesNotExist() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(DidResource.Builder.newInstance().did(did).document(doc).build()));

        var res = service.removeService(did, "not-exist-id");
        assertThat(res).isFailed()
                .detail().isEqualTo("DID 'did:web:testdid' does not contain a service endpoint with ID 'not-exist-id'.");

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verifyNoMoreInteractions(didResourceStoreMock, publisherMock);
    }

    @Test
    void removeEndpoint_didNotFound() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of());
        var res = service.removeService(did, "does-not-matter-id");
        assertThat(res).isFailed()
                .detail()
                .isEqualTo("DID 'did:web:testdid' not found.");

        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verifyNoMoreInteractions(didResourceStoreMock, publisherMock);
    }

    @SuppressWarnings("unchecked")
    @Test
    void onParticipantContextUpdated_whenDeactivates_shouldUnpublish() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        var participantId = "test-id";
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.PUBLISHED).document(doc).build();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.query(any())).thenReturn(List.of(didResource));
        when(publisherMock.unpublish(anyString())).thenReturn(Result.success());

        when(participantContextServiceMock.findById(any())).thenReturn(StoreResult.success(ParticipantContext.Builder.newInstance()
                .participantContextId(TEST_PARTICIPANT_ID)
                .identity("did:web:testdid")
                .property(API_TOKEN_ALIAS, "token")
                .state(ParticipantContextState.DEACTIVATED)
                .build()));

        service.on(EventEnvelope.Builder.newInstance()
                .payload(ParticipantContextUpdated.Builder.newInstance()
                        .newState(ParticipantContextState.DEACTIVATED)
                        .participantContextId(participantId)
                        .build())
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .build());

        verify(publisherMock).unpublish(eq(did));
    }

    @SuppressWarnings("unchecked")
    @Test
    void onParticipantContextUpdated_whenDeactivated_notPublished_shouldBeNoop() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        var participantId = "test-id";
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.GENERATED).document(doc).build();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.query(any())).thenReturn(List.of(didResource));
        when(publisherMock.unpublish(anyString())).thenReturn(Result.success());

        service.on(EventEnvelope.Builder.newInstance()
                .payload(ParticipantContextUpdated.Builder.newInstance()
                        .newState(ParticipantContextState.DEACTIVATED)
                        .participantContextId(participantId)
                        .build())
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .build());

        verifyNoInteractions(publisherMock);
    }

    @SuppressWarnings("unchecked")
    @Test
    void onParticipantContextUpdated_whenDeactivated_published_shouldBeNoop() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        var participantId = "test-id";
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.PUBLISHED).document(doc).build();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.query(any())).thenReturn(List.of(didResource));
        when(publisherMock.unpublish(anyString())).thenReturn(Result.success());

        when(participantContextServiceMock.findById(any())).thenReturn(StoreResult.success(ParticipantContext.Builder.newInstance()
                .participantContextId(TEST_PARTICIPANT_ID)
                .identity("did:web:testdid")
                .property(API_TOKEN_ALIAS, "token")
                .state(ParticipantContextState.DEACTIVATED)
                .build()));

        service.on(EventEnvelope.Builder.newInstance()
                .payload(ParticipantContextUpdated.Builder.newInstance()
                        .newState(ParticipantContextState.DEACTIVATED)
                        .participantContextId(participantId)
                        .build())
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .build());

        verify(publisherMock).unpublish(eq(did));
    }

    @SuppressWarnings("unchecked")
    @Test
    void onParticipantContextUpdated_whenActivated_shouldPublish() {
        var doc = createDidDocument().build();
        var did = doc.getId();
        var participantId = "test-id";
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.GENERATED).document(doc).build();
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.query(any())).thenReturn(List.of(didResource));
        when(publisherMock.publish(anyString())).thenReturn(Result.success());

        service.on(EventEnvelope.Builder.newInstance()
                .payload(ParticipantContextUpdated.Builder.newInstance()
                        .newState(ParticipantContextState.ACTIVATED)
                        .participantContextId(participantId)
                        .build())
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .build());

        verify(publisherMock).publish(eq(did));
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("CS-PRES-13: an activated key is declared for authentication, as a verifier requires of a VP signing key")
    void onKeyPairActivated() throws JOSEException {
        var keyId = "key-id";
        var key = new ECKeyGenerator(Curve.P_256).keyID(keyId).generate();
        var doc = createDidDocument().build();
        var did = doc.getId();
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.GENERATED).document(doc).build();

        when(didResourceStoreMock.queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(didResource));
        when(publisherMock.publish(did)).thenReturn(Result.success());

        var event = EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairActivated.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(KeyPairResource.Builder.newPresentationSigning().id(UUID.randomUUID().toString()).build())
                        .participantContextId("test-participant")
                        .publicKey(key.toPublicJWK().toJSONString(), JSON_WEB_KEY_2020)
                        .build())
                .build();

        service.on(event);

        verify(didResourceStoreMock).queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)));
        verify(didResourceStoreMock).update(argThat(dr -> dr.getDocument().getVerificationMethod().stream().anyMatch(vm -> vm.getId().equals(keyId))));
        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did))); // happens during the publishing
        verifyNoMoreInteractions(didResourceStoreMock);
        verify(publisherMock).publish(eq(did));
        // CS-PRES-13: a verifier only accepts a VP whose signing key the DID document declares for authentication
        assertThat(doc.getAuthentication()).containsExactly(keyId);
        assertThat(doc.getAssertionMethod()).isEmpty();
        assertThat(doc.getCapabilityInvocation()).isEmpty();
    }

    @Test
    void onKeyPairActivated_credentialSigningKey_shouldOnlyBeAssertionMethod() throws JOSEException {
        var keyId = "key-id";
        var doc = activateKeyPair(keyId, KeyPairResource.Builder.newCredentialSigning());

        assertThat(doc.getAssertionMethod()).containsExactly(keyId);
        assertThat(doc.getAuthentication()).isEmpty();
        assertThat(doc.getCapabilityInvocation()).isEmpty();
    }

    @Test
    void onKeyPairActivated_tokenSigningKey_shouldOnlyBeCapabilityInvocation() throws JOSEException {
        var keyId = "key-id";
        var doc = activateKeyPair(keyId, KeyPairResource.Builder.newTokenSigning());

        // DCP v1.0 §4.3.3: the signing key of a self-issued ID token MUST have the capabilityInvocation relationship
        assertThat(doc.getCapabilityInvocation()).containsExactly(keyId);
        assertThat(doc.getAssertionMethod()).isEmpty();
        assertThat(doc.getAuthentication()).isEmpty();
    }

    @Test
    void onKeyPairActivated_keyWithAllUsages_shouldHaveAllRelationships() throws JOSEException {
        var keyId = "key-id";
        var doc = activateKeyPair(keyId, KeyPairResource.Builder.newInstance()
                .usage(KeyPairUsage.CREDENTIAL_SIGNING, KeyPairUsage.PRESENTATION_SIGNING, KeyPairUsage.TOKEN_SIGNING));

        assertThat(doc.getAssertionMethod()).containsExactly(keyId);
        assertThat(doc.getAuthentication()).containsExactly(keyId);
        assertThat(doc.getCapabilityInvocation()).containsExactly(keyId);
    }

    @SuppressWarnings("unchecked")
    @Test
    void onKeyPairActivated_whenParticipantContextNotActivated_shouldUpdateButNotPublish() throws JOSEException {
        var keyId = "key-id";
        var key = new ECKeyGenerator(Curve.P_256).keyID(keyId).generate();
        var doc = createDidDocument().build();
        var did = doc.getId();
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.GENERATED).document(doc).build();

        // e.g. a participant context that is created as active, whose key pairs are added before it is activated
        when(participantContextServiceMock.findById(any())).thenReturn(StoreResult.success(ParticipantContext.Builder.newInstance()
                .participantContextId(TEST_PARTICIPANT_ID)
                .identity(did)
                .property(API_TOKEN_ALIAS, "token")
                .state(ParticipantContextState.CREATED)
                .build()));
        when(didResourceStoreMock.queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());

        var event = EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairActivated.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(KeyPairResource.Builder.newPresentationSigning().id(UUID.randomUUID().toString()).build())
                        .participantContextId(TEST_PARTICIPANT_ID)
                        .publicKey(key.toPublicJWK().toJSONString(), JSON_WEB_KEY_2020)
                        .build())
                .build();

        service.on(event);

        verify(didResourceStoreMock).update(argThat(dr -> dr.getDocument().getVerificationMethod().stream().anyMatch(vm -> vm.getId().equals(keyId))));
        verifyNoInteractions(publisherMock);
        verify(monitorMock, never()).warning(anyString());
    }

    @SuppressWarnings("unchecked")
    @Test
    void onKeyPairActivated_whenVerificationMethodWithSameIdExists_shouldReplaceIt() throws JOSEException {
        var keyId = "key-id";
        var previousKey = new ECKeyGenerator(Curve.P_256).keyID(keyId).generate();
        var key = new ECKeyGenerator(Curve.P_256).keyID(keyId).generate();
        var doc = createDidDocument().build();
        var did = doc.getId();
        // e.g. added by an earlier activation of the same key pair
        doc.getVerificationMethod().add(VerificationMethod.Builder.newInstance()
                .id(keyId)
                .publicKeyJwk(previousKey.toPublicJWK().toJSONObject())
                .controller(did)
                .type(JSON_WEB_KEY_2020)
                .build());
        doc.getAssertionMethod().add(keyId);
        doc.getCapabilityInvocation().add(keyId);
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.GENERATED).document(doc).build();

        when(didResourceStoreMock.queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(didResource));
        when(publisherMock.publish(did)).thenReturn(Result.success());

        var event = EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairActivated.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(KeyPairResource.Builder.newPresentationSigning().id(UUID.randomUUID().toString()).build())
                        .participantContextId("test-participant")
                        .publicKey(key.toPublicJWK().toJSONString(), JSON_WEB_KEY_2020)
                        .build())
                .build();

        service.on(event);

        // verifiers reject a DID document whose verification methods do not have unique IDs
        assertThat(doc.getVerificationMethod()).filteredOn(vm -> vm.getId().equals(keyId))
                .singleElement()
                .satisfies(vm -> assertThat(vm.getPublicKeyJwk()).isEqualTo(key.toPublicJWK().toJSONObject()));
        // the relationships follow the usages of the latest activation
        assertThat(doc.getAuthentication()).containsExactly(keyId);
        assertThat(doc.getAssertionMethod()).isEmpty();
        assertThat(doc.getCapabilityInvocation()).isEmpty();
        verify(didResourceStoreMock).update(any());
        verify(publisherMock).publish(eq(did));
    }

    @SuppressWarnings("unchecked")
    @Test
    void onKeyPairActivated_withRsaKey() throws NoSuchAlgorithmException {
        var keyId = "key-id";
        var keyPairGenerator = KeyPairGenerator.getInstance("RSA");
        keyPairGenerator.initialize(2048);
        var keyPair = keyPairGenerator.generateKeyPair();
        var key = new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
                .privateKey((RSAPrivateKey) keyPair.getPrivate())
                .keyID(keyId)
                .algorithm(JWSAlgorithm.RS256)
                .x509CertURL(URI.create("https://example.com/cert"))
                .build();
        var doc = createDidDocument().build();
        var did = doc.getId();
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.GENERATED).document(doc).build();

        when(didResourceStoreMock.queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(didResource));
        when(publisherMock.publish(did)).thenReturn(Result.success());

        var event = EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairActivated.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(KeyPairResource.Builder.newPresentationSigning().id(UUID.randomUUID().toString()).build())
                        .participantContextId("test-participant")
                        .publicKey(key.toPublicJWK().toJSONString(), JSON_WEB_KEY_2020)
                        .build())
                .build();

        service.on(event);

        verify(didResourceStoreMock).queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)));
        verify(didResourceStoreMock).update(argThat(dr ->
                dr.getDocument().getVerificationMethod().stream().anyMatch(vm -> vm.getId().equals(keyId) &&
                        vm.getPublicKeyJwk().containsKey("x5u") &&
                        vm.getPublicKeyJwk().containsKey("alg"))));
        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did))); // happens during the publishing
        verifyNoMoreInteractions(didResourceStoreMock);
        verify(publisherMock).publish(eq(did));
    }

    @SuppressWarnings("unchecked")
    @Test
    void onKeyPairActivated_withPemKey() throws JOSEException {
        var keyId = "key-id";
        var key = new ECKeyGenerator(Curve.P_256).keyID(keyId).generate();
        var encoded = Base64.getMimeEncoder(64, new byte[]{ '\n' }).encodeToString(key.toPublicJWK().toECPublicKey().getEncoded());
        var pem = "-----BEGIN PUBLIC KEY-----\n" + encoded + "\n-----END PUBLIC KEY-----";

        var doc = createDidDocument().build();
        var did = doc.getId();
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.GENERATED).document(doc).build();

        when(didResourceStoreMock.queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(didResource));
        when(publisherMock.publish(did)).thenReturn(Result.success());

        var event = EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairActivated.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(KeyPairResource.Builder.newPresentationSigning().id(UUID.randomUUID().toString()).build())
                        .participantContextId("test-participant")
                        .publicKey(pem, JSON_WEB_KEY_2020)
                        .build())
                .build();

        service.on(event);

        verify(didResourceStoreMock).queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)));
        verify(didResourceStoreMock).update(argThat(dr -> dr.getDocument().getVerificationMethod().stream().anyMatch(vm -> vm.getId().equals(keyId))));
        verify(didResourceStoreMock).queryForUpdate(argThat(byDid(did)));
        verifyNoMoreInteractions(didResourceStoreMock);
        verify(publisherMock).publish(eq(did));
    }

    @SuppressWarnings("unchecked")
    @Test
    void onKeyPairActivated_withPrivateJwk_shouldOnlyPublishPublicKey() throws JOSEException {
        var keyId = "key-id";
        // e.g. a key pair that was stored with private key material before supplied JWKs were checked
        var key = new ECKeyGenerator(Curve.P_256).keyID(keyId).generate();
        var doc = createDidDocument().build();
        var did = doc.getId();
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.GENERATED).document(doc).build();

        when(didResourceStoreMock.queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(did)))).thenReturn(List.of(didResource));
        when(publisherMock.publish(did)).thenReturn(Result.success());

        var event = EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairActivated.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(KeyPairResource.Builder.newPresentationSigning().id(UUID.randomUUID().toString()).build())
                        .participantContextId("test-participant")
                        .publicKey(key.toJSONString(), JSON_WEB_KEY_2020)
                        .build())
                .build();

        service.on(event);

        assertThat(doc.getVerificationMethod()).filteredOn(vm -> vm.getId().equals(keyId)).singleElement()
                .satisfies(vm -> assertThat(vm.getPublicKeyJwk()).isEqualTo(key.toPublicJWK().toJSONObject()).doesNotContainKey("d"));
        verify(publisherMock).publish(eq(did));
    }

    @SuppressWarnings("unchecked")
    @Test
    void onKeyPairActivated_withSymmetricJwk_shouldLogWarning() throws JOSEException {
        var keyId = "key-id";
        var doc = createDidDocument().build();
        var did = doc.getId();
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.GENERATED).document(doc).build();

        when(didResourceStoreMock.queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)))).thenReturn(List.of(didResource));

        var event = EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairActivated.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(KeyPairResource.Builder.newPresentationSigning().id(UUID.randomUUID().toString()).build())
                        .participantContextId("test-participant")
                        .publicKey(new OctetSequenceKeyGenerator(256).keyID(keyId).generate().toJSONString(), JSON_WEB_KEY_2020)
                        .build())
                .build();

        service.on(event);

        verify(monitorMock).warning(anyString());
        verify(didResourceStoreMock).queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)));
        verifyNoMoreInteractions(didResourceStoreMock);
        verifyNoInteractions(publisherMock);
        assertThat(doc.getVerificationMethod()).noneMatch(vm -> vm.getId().equals(keyId));
    }

    @SuppressWarnings("unchecked")
    @Test
    void onKeyPairActivated_withInvalidKey_shouldLogWarning() {
        var keyId = "key-id";
        var doc = createDidDocument().build();
        var did = doc.getId();
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.GENERATED).document(doc).build();

        when(didResourceStoreMock.queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)))).thenReturn(List.of(didResource));

        var event = EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairActivated.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(KeyPairResource.Builder.newPresentationSigning().id(UUID.randomUUID().toString()).build())
                        .participantContextId("test-participant")
                        .publicKey("not-a-valid-key", JSON_WEB_KEY_2020)
                        .build())
                .build();

        service.on(event);

        verify(monitorMock).warning(anyString());
        verify(didResourceStoreMock).queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)));
        verifyNoMoreInteractions(didResourceStoreMock);
        verifyNoInteractions(publisherMock);
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("CS-PRES-13: a revoked key is removed from all verification relationships as well as from the verification methods")
    void onKeyPairRevoked() throws JOSEException {
        var keyId = "key-id";
        var doc = createDidDocument().verificationMethod(List.of(VerificationMethod.Builder.newInstance()
                        .id(keyId)
                        .publicKeyJwk(new ECKeyGenerator(Curve.P_256).keyID(keyId).generate().toJSONObject())
                        .build()))
                .authentication(List.of(keyId))
                .capabilityInvocation(List.of(keyId))
                .assertionMethod(List.of(keyId))
                .build();
        var did = doc.getId();
        var didResource = DidResource.Builder.newInstance().did(did).state(DidState.GENERATED).document(doc).build();

        when(didResourceStoreMock.queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());

        var event = EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairRevoked.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(KeyPairResource.Builder.newPresentationSigning().id(UUID.randomUUID().toString()).build())
                        .participantContextId("test-participant")
                        .build())
                .build();

        service.on(event);

        verify(didResourceStoreMock).queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)));
        // assert that the DID Doc does not contain a VerificationMethod with the ID that was revoked
        verify(didResourceStoreMock).update(argThat(dr -> dr.getDocument().getVerificationMethod().stream().noneMatch(vm -> vm.getId().equals(keyId))));
        verifyNoMoreInteractions(didResourceStoreMock);
        verifyNoInteractions(publisherMock);
        // a revoked key must not stay behind as an authentication method either
        assertThat(doc.getAuthentication()).doesNotContain(keyId);
        // a revoked key must not stay behind as a capabilityInvocation method either
        assertThat(doc.getCapabilityInvocation()).doesNotContain(keyId);
        // nor as an assertionMethod
        assertThat(doc.getAssertionMethod()).doesNotContain(keyId);
    }

    @SuppressWarnings("unchecked")
    @ParameterizedTest
    @EnumSource(value = DidState.class, names = {"GENERATED", "PUBLISHED"})
    void onKeyPairDeactivated_shouldRemoveKeyAndRepublishIfPublished(DidState state) {
        var keyId = TEST_DID + "#key-1";
        var doc = createDidDocument()
                .authentication(List.of(keyId))
                .capabilityInvocation(List.of(keyId))
                .assertionMethod(List.of(keyId))
                .build();
        var didResource = DidResource.Builder.newInstance().did(TEST_DID).participantContextId(TEST_PARTICIPANT_ID).state(state).document(doc).build();
        when(didResourceStoreMock.queryForUpdate(any())).thenReturn(List.of(didResource));
        when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());
        when(publisherMock.publish(TEST_DID)).thenReturn(Result.success());

        service.on(EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairDeactivated.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(KeyPairResource.Builder.newPresentationSigning().id(UUID.randomUUID().toString()).build())
                        .participantContextId(TEST_PARTICIPANT_ID)
                        .build())
                .build());

        verify(didResourceStoreMock).update(didResource);
        assertThat(doc.getVerificationMethod()).isEmpty();
        assertThat(doc.getAuthentication()).isEmpty();
        assertThat(doc.getCapabilityInvocation()).isEmpty();
        assertThat(doc.getAssertionMethod()).isEmpty();
        verify(publisherMock, times(state == DidState.PUBLISHED ? 1 : 0)).publish(TEST_DID);
    }

    @SuppressWarnings("unchecked")
    @Test
    void onKeyPairRevoked_shouldLockAndUpdateInSameTransaction() throws JOSEException {
        var transactionContext = new TrackingTransactionContext();
        service = new DidDocumentServiceImpl(transactionContext, didResourceStoreMock, publisherRegistry, participantContextServiceMock, monitorMock, new KeyParserRegistryImpl(), new Telemetry());
        var keyId = "key-id";
        var doc = createDidDocument().verificationMethod(List.of(VerificationMethod.Builder.newInstance()
                        .id(keyId)
                        .publicKeyJwk(new ECKeyGenerator(Curve.P_256).keyID(keyId).generate().toJSONObject())
                        .build()))
                .build();
        var didResource = DidResource.Builder.newInstance().did(doc.getId()).state(DidState.GENERATED).document(doc).build();

        var transactions = new ArrayList<Integer>();
        when(didResourceStoreMock.queryForUpdate(any())).thenAnswer(i -> {
            transactions.add(transactionContext.currentTransaction());
            return List.of(didResource);
        });
        when(didResourceStoreMock.update(any())).thenAnswer(i -> {
            transactions.add(transactionContext.currentTransaction());
            return StoreResult.success();
        });

        service.on(EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairRevoked.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(KeyPairResource.Builder.newPresentationSigning().id(UUID.randomUUID().toString()).build())
                        .participantContextId(TEST_PARTICIPANT_ID)
                        .build())
                .build());

        // the lock only lasts until the transaction completes, so a concurrent change could come in between otherwise
        assertThat(transactions).containsExactly(1, 1);
    }

    @SuppressWarnings("unchecked")
    @Test
    void onOtherEvent_shouldLogWarning() {
        service.on(EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(new Event() {
                    @Override
                    public String name() {
                        return "TestEvent";
                    }
                })
                .build());
        verify(monitorMock).warning(startsWith("Received event with unexpected payload type: "));
    }

    private ArgumentMatcher<QuerySpec> byDid(String did) {
        return query -> query != null && query.getFilterExpression().contains(new Criterion("did", "=", did));
    }

    private ArgumentMatcher<QuerySpec> byParticipantInDidOrder(String participantContextId) {
        return query -> query != null &&
                query.getFilterExpression().contains(new Criterion("participantContextId", "=", participantContextId)) &&
                "did".equals(query.getSortField()) && query.getSortOrder() == SortOrder.ASC;
    }

    private DidDocument.Builder createDidDocument() {
        return DidDocument.Builder.newInstance()
                .id(TEST_DID)
                .service(List.of(new Service("did:web:testdid#test-service", "test-service", "https://test.service.com/")))
                .verificationMethod(List.of(VerificationMethod.Builder.newInstance()
                        .id(TEST_DID + "#key-1")
                        .publicKeyMultibase("saflasjdflaskjdflasdkfj")
                        .build()));
    }

    private DidDocument activateKeyPair(String keyId, KeyPairResource.Builder keyPairResource) throws JOSEException {
        var key = new ECKeyGenerator(Curve.P_256).keyID(keyId).generate();
        var doc = createDidDocument().build();
        var didResource = DidResource.Builder.newInstance().did(doc.getId()).state(DidState.GENERATED).document(doc).build();

        when(didResourceStoreMock.queryForUpdate(argThat(byParticipantInDidOrder(TEST_PARTICIPANT_ID)))).thenReturn(List.of(didResource));
        when(didResourceStoreMock.update(any())).thenReturn(StoreResult.success());
        when(didResourceStoreMock.queryForUpdate(argThat(byDid(doc.getId())))).thenReturn(List.of(didResource));
        when(publisherMock.publish(doc.getId())).thenReturn(Result.success());

        service.on(EventEnvelope.Builder.newInstance()
                .at(System.currentTimeMillis())
                .id(UUID.randomUUID().toString())
                .payload(KeyPairActivated.Builder.newInstance()
                        .keyId(keyId)
                        .keyPairResource(keyPairResource.id(UUID.randomUUID().toString()).build())
                        .participantContextId(TEST_PARTICIPANT_ID)
                        .publicKey(key.toPublicJWK().toJSONString(), JSON_WEB_KEY_2020)
                        .build())
                .build());
        return doc;
    }
}
