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
import org.eclipse.edc.spi.event.EventSubscriber;
import org.eclipse.edc.spi.monitor.Monitor;

/**
 * Takes the status list credentials of a participant context offline when the participant context is deleted. The
 * status list credentials themselves are kept, like all other data of an issuer: removing it is up to the client that
 * manages the issuer.
 * <p>
 * It must be registered as synchronous subscriber, so that it runs in the transaction that deletes the participant
 * context: if the status list credentials cannot be taken offline, it throws an exception, which rolls back the deletion.
 */
public class StatusListCredentialUnpublisher implements EventSubscriber {
    private final CredentialStatusService credentialStatusService;
    private final Monitor monitor;

    public StatusListCredentialUnpublisher(CredentialStatusService credentialStatusService, Monitor monitor) {
        this.credentialStatusService = credentialStatusService;
        this.monitor = monitor;
    }

    @Override
    public <E extends Event> void on(EventEnvelope<E> event) {
        if (event.getPayload() instanceof ParticipantContextDeleting deleting) {
            var participantContextId = deleting.getParticipantContextId();
            credentialStatusService.unpublishStatusListCredentials(participantContextId)
                    .orElseThrow(f -> new EdcException("Could not take the status list credentials of participant context '%s' offline: %s"
                            .formatted(participantContextId, f.getFailureDetail())));
        } else {
            monitor.warning("Received event with unexpected payload type: %s".formatted(event.getPayload().getClass()));
        }
    }
}
