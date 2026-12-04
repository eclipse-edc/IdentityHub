/*
 *  Copyright (c) 2026 Think-it GmbH
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Think-it GmbH - initial API and implementation
 *       Metaform Systems Inc. - status list managers per status list type
 *
 */

package org.eclipse.edc.issuerservice.credentials;

import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.issuerservice.credentials.statuslist.StatusListInfoFactoryRegistryImpl;
import org.eclipse.edc.issuerservice.credentials.statuslist.StatusListManagerRegistryImpl;
import org.eclipse.edc.issuerservice.credentials.statuslist.bitstring.BitstringStatusListConfiguration;
import org.eclipse.edc.issuerservice.credentials.statuslist.bitstring.StatusListManagerImpl;
import org.eclipse.edc.issuerservice.credentials.statuslist.bitstring.StatusListType;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListCredentialPublisher;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListInfoFactoryRegistry;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListManager;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListManagerRegistry;
import org.eclipse.edc.issuerservice.spi.issuance.generator.CredentialGeneratorRegistry;
import org.eclipse.edc.runtime.metamodel.annotation.Configuration;
import org.eclipse.edc.runtime.metamodel.annotation.Extension;
import org.eclipse.edc.runtime.metamodel.annotation.Inject;
import org.eclipse.edc.runtime.metamodel.annotation.Provider;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.system.ExecutorInstrumentation;
import org.eclipse.edc.spi.system.ServiceExtension;
import org.eclipse.edc.transaction.spi.TransactionContext;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.eclipse.edc.issuerservice.credentials.statuslist.bitstring.StatusListType.BITSTRING_STATUS_LIST;
import static org.eclipse.edc.issuerservice.credentials.statuslist.bitstring.StatusListType.STATUS_LIST_2021;

/**
 * Provides the {@link StatusListInfoFactoryRegistry} and the {@link StatusListManagerRegistry}, with a
 * {@link StatusListManagerImpl} for Bitstring Status List and one for StatusList2021. Their status list credentials that are about to
 * expire are renewed periodically, unless the configured renewal period is 0 or less.
 */
@Extension(CredentialDefaultServiceExtension.NAME)
public class CredentialDefaultServiceExtension implements ServiceExtension {

    public static final String NAME = "Issuer Service Credential Default Services";
    private final List<StatusListManagerImpl> statusListManagers = new ArrayList<>();
    @Configuration
    private BitstringStatusListConfiguration statusListConfiguration;
    @Inject
    private StatusListCredentialPublisher credentialPublisher;
    @Inject
    private TransactionContext transactionContext;
    @Inject
    private CredentialStore store;
    @Inject
    private CredentialGeneratorRegistry registry;
    @Inject
    private IdentityHubParticipantContextService participantContextService;
    @Inject
    private Clock clock;
    @Inject
    private ExecutorInstrumentation executorInstrumentation;
    @Inject
    private Monitor monitor;
    private StatusListManagerRegistry statusListManagerRegistry;
    private ScheduledExecutorService renewalExecutor;

    @Override
    public String name() {
        return NAME;
    }

    @Provider
    public StatusListInfoFactoryRegistry statusListInfoFactoryRegistry() {
        return new StatusListInfoFactoryRegistryImpl();
    }

    @Provider
    public StatusListManagerRegistry statusListManagerRegistry() {
        if (statusListManagerRegistry == null) {
            statusListManagerRegistry = new StatusListManagerRegistryImpl();
            // replaces the values that cannot be used as they are, and warns about them
            statusListConfiguration = statusListConfiguration.validated(monitor);
            var bitstringStatusListManager = createStatusListManager(BITSTRING_STATUS_LIST);
            statusListManagerRegistry.register(BITSTRING_STATUS_LIST.entryType(), bitstringStatusListManager);
            var statusList2021Manager = createStatusListManager(STATUS_LIST_2021);
            statusListManagerRegistry.register(STATUS_LIST_2021.entryType(), statusList2021Manager);
        }
        return statusListManagerRegistry;
    }

    /**
     * Renews the status list credentials of the {@link StatusListManagerImpl}s that are about to expire
     * periodically, so that they do not expire while nothing else renews them. Other status list managers take care of
     * their own.
     */
    @Override
    public void start() {
        if (statusListManagers.isEmpty()) {
            return;
        }
        var renewalPeriodSeconds = statusListConfiguration.renewalPeriodSeconds();
        if (renewalPeriodSeconds <= 0) {
            monitor.warning("The periodic renewal of status list credentials is deactivated, so they expire. An expired one is only renewed when a credential on it is revoked, or when a new credential is added to it");
            return;
        }
        var threshold = statusListConfiguration.renewalThreshold();
        renewalExecutor = executorInstrumentation.instrument(Executors.newSingleThreadScheduledExecutor(), "Status List Renewal");
        renewalExecutor.scheduleAtFixedRate(() -> renewExpiring(threshold), 0, renewalPeriodSeconds, TimeUnit.SECONDS);
    }

    @Override
    public void shutdown() {
        if (renewalExecutor != null) {
            renewalExecutor.shutdownNow();
        }
    }

    private StatusListManager createStatusListManager(StatusListType type) {
        var manager = new StatusListManagerImpl(type, store, transactionContext, registry, participantContextService, credentialPublisher,
                statusListConfiguration, clock, monitor);
        statusListManagers.add(manager);
        return manager;
    }

    private void renewExpiring(Duration threshold) {
        for (var manager : statusListManagers) {
            // an exception would end the periodic execution
            try {
                manager.renewExpiring(threshold);
            } catch (RuntimeException e) {
                monitor.warning("Could not renew the status list credentials that are about to expire", e);
            }
        }
    }
}
