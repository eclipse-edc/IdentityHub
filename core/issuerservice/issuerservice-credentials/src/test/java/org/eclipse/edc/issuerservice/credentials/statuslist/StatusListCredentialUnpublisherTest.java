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

package org.eclipse.edc.issuerservice.credentials.statuslist;

import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextDeleting;
import org.eclipse.edc.issuerservice.spi.credentials.CredentialStatusService;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.event.Event;
import org.eclipse.edc.spi.event.EventEnvelope;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.result.ServiceResult;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class StatusListCredentialUnpublisherTest {
    private final CredentialStatusService credentialStatusService = mock();
    private final Monitor monitor = mock();
    private final StatusListCredentialUnpublisher unpublisher = new StatusListCredentialUnpublisher(credentialStatusService, monitor);

    @Test
    void shouldUnpublishStatusListCredentials_whenParticipantContextIsBeingDeleted() {
        when(credentialStatusService.unpublishStatusListCredentials(anyString())).thenReturn(ServiceResult.success());

        unpublisher.on(envelope(deleting("test-issuer")));

        verify(credentialStatusService).unpublishStatusListCredentials("test-issuer");
    }

    @Test
    void shouldThrow_whenUnpublishingFails() {
        when(credentialStatusService.unpublishStatusListCredentials(anyString())).thenReturn(ServiceResult.unexpected("database down"));

        // the exception rolls back the transaction that deletes the participant context
        assertThatThrownBy(() -> unpublisher.on(envelope(deleting("test-issuer"))))
                .isInstanceOf(EdcException.class)
                .hasMessageContaining("test-issuer")
                .hasMessageContaining("database down");
    }

    @Test
    void shouldIgnoreOtherEvents() {
        unpublisher.on(envelope(new Event() {
            @Override
            public String name() {
                return "other";
            }
        }));

        verifyNoInteractions(credentialStatusService);
        verify(monitor).warning(anyString());
    }

    private ParticipantContextDeleting deleting(String participantContextId) {
        ParticipantContextDeleting event = mock();
        when(event.getParticipantContextId()).thenReturn(participantContextId);
        return event;
    }

    @SuppressWarnings("unchecked")
    private <E extends Event> EventEnvelope<E> envelope(E payload) {
        EventEnvelope<E> envelope = mock();
        when(envelope.getPayload()).thenReturn(payload);
        return envelope;
    }
}
