/*
 *  Copyright (c) 2024 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.participantcontext;

import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextCreated;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextDeleted;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextDeleting;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextEvent;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextListener;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextUpdated;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.spi.event.EventEnvelope;
import org.eclipse.edc.spi.event.EventRouter;
import org.eclipse.edc.spi.telemetry.Telemetry;

import java.time.Clock;

/**
 * Publishes participant context changes as {@link ParticipantContextEvent}s on the {@link EventRouter}. The events
 * carry the current trace context.
 */
public class ParticipantContextEventPublisher implements ParticipantContextListener {
    private final Clock clock;
    private final EventRouter eventRouter;
    private final Telemetry telemetry;

    public ParticipantContextEventPublisher(Clock clock, EventRouter eventRouter, Telemetry telemetry) {
        this.clock = clock;
        this.eventRouter = eventRouter;
        this.telemetry = telemetry;
    }

    @Override
    public void created(IdentityHubParticipantContext newContext, ParticipantManifest manifest) {
        var event = ParticipantContextCreated.Builder.newInstance()
                .participantContextId(newContext.getParticipantContextId())
                .manifest(manifest)
                .build();
        publish(event);
    }

    @Override
    public void updated(IdentityHubParticipantContext updatedContext) {
        var event = ParticipantContextUpdated.Builder.newInstance()
                .participantContextId(updatedContext.getParticipantContextId())
                .newState(updatedContext.getStateAsEnum())
                .build();
        publish(event);
    }

    @Override
    public void deleting(IdentityHubParticipantContext deletedContext) {
        var event = ParticipantContextDeleting.Builder.newInstance()
                .participantContextId(deletedContext.getParticipantContextId())
                .participant(deletedContext)
                .build();
        publish(event);
    }

    @Override
    public void deleted(IdentityHubParticipantContext deletedContext) {
        var event = ParticipantContextDeleted.Builder.newInstance()
                .participantContextId(deletedContext.getParticipantContextId())
                .build();
        publish(event);
    }

    private void publish(ParticipantContextEvent event) {
        var envelope = EventEnvelope.Builder.newInstance()
                .payload(event.withTraceContext(telemetry.getCurrentTraceContext()))
                .at(clock.millis())
                .build();
        eventRouter.publish(envelope);
    }
}
