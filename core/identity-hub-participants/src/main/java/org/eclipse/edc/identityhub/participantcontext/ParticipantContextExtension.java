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

import org.eclipse.edc.identityhub.spi.did.store.DidResourceStore;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.participantcontext.ParticipantContextGuardRegistry;
import org.eclipse.edc.identityhub.spi.participantcontext.StsAccountProvisioner;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextObservable;
import org.eclipse.edc.participantcontext.spi.config.service.ParticipantContextConfigService;
import org.eclipse.edc.participantcontext.spi.store.ParticipantContextStore;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Provider;
import org.eclipse.edc.spi.event.EventRouter;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.security.Vault;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.telemetry.Telemetry;
import org.eclipse.edc.transaction.spi.TransactionContext;

import java.time.Clock;

import static org.eclipse.edc.identityhub.participantcontext.ParticipantContextExtension.NAME;

/**
 * Provides the {@link IdentityHubParticipantContextService} and the {@link ParticipantContextObservable}. Participant
 * context changes are published as events on the {@link EventRouter}.
 */
@Extension(NAME)
public class ParticipantContextExtension implements ServiceExtension {
    public static final String NAME = "ParticipantContext Extension";

    @Inject
    private ParticipantContextStore participantContextStore;
    @Inject
    private Vault vault;
    @Inject
    private TransactionContext transactionContext;
    @Inject
    private Clock clock;
    @Inject
    private EventRouter eventRouter;
    @Inject
    private DidResourceStore didResourceStore;

    @Inject
    private StsAccountProvisioner stsAccountProvisioner;

    private ParticipantContextObservable participantContextObservable;
    private ParticipantContextGuardRegistry participantContextGuardRegistry;
    @Inject
    private ParticipantContextConfigService configService;
    @Inject
    private Telemetry telemetry;
    @Inject
    private Monitor monitor;

    @Override
    public String name() {
        return NAME;
    }

    @Provider
    public IdentityHubParticipantContextService createParticipantService() {
        return new IdentityHubParticipantContextServiceImpl(participantContextStore, didResourceStore, vault, transactionContext, participantContextObservable(), participantContextGuardRegistry(), stsAccountProvisioner, configService, monitor);
    }

    @Provider
    public ParticipantContextGuardRegistry participantContextGuardRegistry() {
        if (participantContextGuardRegistry == null) {
            participantContextGuardRegistry = new ParticipantContextGuardRegistryImpl();
        }
        return participantContextGuardRegistry;
    }

    @Provider
    public ParticipantContextObservable participantContextObservable() {
        if (participantContextObservable == null) {
            participantContextObservable = new ParticipantContextObservableImpl();
            participantContextObservable.registerListener(new ParticipantContextEventPublisher(clock, eventRouter, telemetry));
        }
        return participantContextObservable;
    }
}
