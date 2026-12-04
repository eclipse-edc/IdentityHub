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

package org.eclipse.edc.issuerservice.credentials;

import org.eclipse.edc.boot.system.injection.ObjectFactory;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.revocation.bitstringstatuslist.BitstringStatusListStatus;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.revocation.statuslist2021.StatusList2021Status;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.junit.extensions.DependencyInjectionExtension;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.persistence.EdcPersistenceException;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.spi.system.ExecutorInstrumentation;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.spi.system.configuration.ConfigFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(DependencyInjectionExtension.class)
class CredentialDefaultServiceExtensionTest {

    private final ExecutorInstrumentation executorInstrumentation = mock();
    private final ScheduledExecutorService renewalExecutor = mock();
    private final CredentialStore store = mock();
    private final Monitor monitor = mock();

    @BeforeEach
    void setUp(ServiceExtensionContext context) {
        context.registerService(ExecutorInstrumentation.class, executorInstrumentation);
        context.registerService(CredentialStore.class, store);
        context.registerService(Clock.class, Clock.systemUTC());
        context.registerService(Monitor.class, monitor);
        when(executorInstrumentation.instrument(any(ScheduledExecutorService.class), anyString())).thenReturn(renewalExecutor);
        when(store.query(any())).thenReturn(StoreResult.success(List.of()));
    }

    @Test
    void start_shouldRenewExpiringStatusListsPeriodically(ServiceExtensionContext context, ObjectFactory objectFactory) {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of("edc.issuer.statuslist.renewal.period", "3600")));
        var extension = objectFactory.constructInstance(CredentialDefaultServiceExtension.class);
        extension.statusListManagerRegistry();

        extension.start();

        var task = ArgumentCaptor.forClass(Runnable.class);
        verify(renewalExecutor).scheduleAtFixedRate(task.capture(), eq(0L), eq(3600L), eq(TimeUnit.SECONDS));
        task.getValue().run();
        // the status lists of every status list type are renewed
        verify(store, atLeastOnce()).query(argThat(query -> query.getFilterExpression().stream()
                .anyMatch(criterion -> "StatusList2021".equals(criterion.getOperandRight()))));
        verify(store, atLeastOnce()).query(argThat(query -> query.getFilterExpression().stream()
                .anyMatch(criterion -> "BitstringStatusList".equals(criterion.getOperandRight()))));

        extension.shutdown();
        verify(renewalExecutor).shutdownNow();
    }

    @Test
    void start_whenRenewingFails_shouldKeepRenewingPeriodically(ServiceExtensionContext context, ObjectFactory objectFactory) {
        when(store.query(any())).thenThrow(new EdcPersistenceException("database unavailable"));
        var extension = objectFactory.constructInstance(CredentialDefaultServiceExtension.class);
        extension.statusListManagerRegistry();

        extension.start();

        var task = ArgumentCaptor.forClass(Runnable.class);
        verify(renewalExecutor).scheduleAtFixedRate(task.capture(), eq(0L), eq(24 * 60 * 60L), eq(TimeUnit.SECONDS));
        // an exception would end the periodic execution
        assertThatNoException().isThrownBy(() -> task.getValue().run());
        // a failure for one status list type does not keep the other one from being renewed
        verify(store, times(2)).query(any());
    }

    @Test
    void start_whenRenewalDeactivated_shouldNotRenew(ServiceExtensionContext context, ObjectFactory objectFactory) {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of("edc.issuer.statuslist.renewal.period", "0")));
        var extension = objectFactory.constructInstance(CredentialDefaultServiceExtension.class);
        extension.statusListManagerRegistry();

        extension.start();

        verifyNoInteractions(executorInstrumentation);
        // issuing a credential does not renew the status list it is added to, unless it has expired
        verify(monitor).warning(contains("only renewed when a credential on it is revoked, or when a new credential is added to it"));
    }

    @Test
    void statusListManagerRegistry_shouldValidateRenewalSettings(ServiceExtensionContext context, ObjectFactory objectFactory) {
        when(context.getConfig()).thenReturn(ConfigFactory.fromMap(Map.of(
                "edc.issuer.statuslist.renewal.period", "7200",
                "edc.issuer.statuslist.renewal.threshold", "0")));
        var extension = objectFactory.constructInstance(CredentialDefaultServiceExtension.class);

        extension.statusListManagerRegistry();
        extension.start();

        verify(monitor).warning(contains("renewal threshold of 0 seconds is not positive"));
        verify(renewalExecutor).scheduleAtFixedRate(any(), eq(0L), eq(7200L), eq(TimeUnit.SECONDS));
    }

    @Test
    void start_whenStatusListManagerRegistryNotUsed_shouldNotRenew(ObjectFactory objectFactory) {
        var extension = objectFactory.constructInstance(CredentialDefaultServiceExtension.class);

        extension.start();

        verifyNoInteractions(executorInstrumentation);
    }

    @Test
    void statusListManagerRegistry_shouldHoldManagerForEveryStatusListType(ObjectFactory objectFactory) {
        var extension = objectFactory.constructInstance(CredentialDefaultServiceExtension.class);

        var registry = extension.statusListManagerRegistry();

        assertThat(registry.getManager(BitstringStatusListStatus.TYPE)).isNotNull();
        assertThat(registry.getManager(StatusList2021Status.TYPE)).isNotNull()
                .isNotSameAs(registry.getManager(BitstringStatusListStatus.TYPE));
        assertThat(registry.getManager("CustomStatusListEntry")).isNull();
    }
}
