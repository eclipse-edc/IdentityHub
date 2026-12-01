/*
 *  Copyright (c) 2026 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.keypairs;

import org.eclipse.edc.identityhub.spi.keypair.KeyPairService;
import org.eclipse.edc.identityhub.spi.keypair.events.KeyPairObservable;
import org.eclipse.edc.identityhub.spi.keypair.store.KeyPairResourceStore;
import org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextDeleted;
import org.eclipse.edc.identityhub.transit.TransitEngine;
import org.eclipse.edc.participantcontext.spi.store.ParticipantContextStore;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Provider;
import org.eclipse.edc.spi.event.EventRouter;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.transaction.spi.TransactionContext;

import java.time.Clock;

import static org.eclipse.edc.identityhub.keypairs.TransitKeyPairServiceExtension.NAME;
import static org.eclipse.edc.identityhub.spi.keypair.KeyPairFeature.FEATURE_KEY;
import static org.eclipse.edc.identityhub.spi.keypair.KeyPairFeature.TRANSIT;

/**
 * Provides the {@link TransitKeyPairService} as {@link KeyPairService} and subscribes it to
 * {@link ParticipantContextDeleted} events. Only loaded if {@code edc.feature.keypairs} is set to {@code transit}.
 */
@Extension(value = NAME, featureKey = FEATURE_KEY, featureValue = TRANSIT)
public class TransitKeyPairServiceExtension implements ServiceExtension {
    public static final String NAME = "Hashicorp Transit KeyPair Service Extension";


    @Inject
    private KeyPairResourceStore keyPairResourceStore;
    @Inject
    private EventRouter eventRouter;
    @Inject
    private TransactionContext transactionContext;
    @Inject
    private ParticipantContextStore participantContextService;

    @Inject
    private KeyPairObservable keyPairObservable;

    @Inject
    private TransitEngine transitEngine;
    @Inject
    private Clock clock;


    @Override
    public String name() {
        return NAME;
    }

    @Provider
    public KeyPairService createKeyPairService(ServiceExtensionContext context) {
        var service = new TransitKeyPairService(keyPairResourceStore, context.getMonitor().withPrefix("KeyPairService"), keyPairObservable, transactionContext, participantContextService, transitEngine, clock);
        eventRouter.registerSync(ParticipantContextDeleted.class, service);
        return service;
    }
}
