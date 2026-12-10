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

package org.eclipse.edc.issuerservice.issuance;

import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionValidatorRegistry;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationSourceFactoryRegistry;
import org.eclipse.edc.issuerservice.spi.issuance.model.AttestationDefinition;
import org.eclipse.edc.junit.extensions.DependencyInjectionExtension;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.system.ServiceExtensionContext;
import org.eclipse.edc.spi.system.configuration.ConfigFactory;
import org.eclipse.edc.spi.types.TypeManager;
import org.eclipse.edc.sql.QueryExecutor;
import org.eclipse.edc.transaction.datasource.spi.DataSourceRegistry;
import org.eclipse.edc.transaction.spi.NoopTransactionContext;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.eclipse.edc.validator.spi.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.eclipse.edc.issuerservice.issuance.DatabaseAttestationExtension.CONFIG_PREFIX;
import static org.eclipse.edc.issuerservice.issuance.DatabaseAttestationExtension.DATABASE_ATTESTATION_TYPE;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(DependencyInjectionExtension.class)
class DatabaseAttestationExtensionTest {

    private final AttestationSourceFactoryRegistry factoryRegistry = mock();
    private final AttestationDefinitionValidatorRegistry validatorRegistry = mock();

    @BeforeEach
    void setUp(ServiceExtensionContext context) {
        Monitor monitor = mock();
        when(monitor.withPrefix(any())).thenReturn(monitor);
        when(context.getMonitor()).thenReturn(monitor);
        context.registerService(AttestationSourceFactoryRegistry.class, factoryRegistry);
        context.registerService(AttestationDefinitionValidatorRegistry.class, validatorRegistry);
        context.registerService(DataSourceRegistry.class, mock());
        context.registerService(QueryExecutor.class, mock());
        context.registerService(TransactionContext.class, new NoopTransactionContext());
        context.registerService(TypeManager.class, mock());
    }

    @Test
    void initialize_withoutAllowedTables_rejectsAllDefinitions(DatabaseAttestationExtension extension, ServiceExtensionContext context) {
        extension.initialize(context);

        var validator = captureValidator();
        assertThat(validator.validate(definition("default", "membership"))).isFailed().detail().contains("not enabled");
    }

    @Test
    void initialize_readsAllowedTables(DatabaseAttestationExtension extension, ServiceExtensionContext context) {
        when(context.getConfig(CONFIG_PREFIX)).thenReturn(ConfigFactory.fromMap(Map.of(
                CONFIG_PREFIX + ".membership.datasource", "default",
                CONFIG_PREFIX + ".membership.table", "membership")).getConfig(CONFIG_PREFIX));

        extension.initialize(context);

        var validator = captureValidator();
        // the table is allowed, so validation proceeds to the datasource lookup
        assertThat(validator.validate(definition("default", "membership"))).isFailed().detail().doesNotContain("not enabled");
        assertThat(validator.validate(definition("default", "edc_holders"))).isFailed().detail().contains("not enabled");
        verify(factoryRegistry).registerFactory(eq(DATABASE_ATTESTATION_TYPE), any());
    }

    @Test
    void initialize_invalidTableName_shouldThrow(DatabaseAttestationExtension extension, ServiceExtensionContext context) {
        when(context.getConfig(CONFIG_PREFIX)).thenReturn(ConfigFactory.fromMap(Map.of(
                CONFIG_PREFIX + ".membership.datasource", "default",
                CONFIG_PREFIX + ".membership.table", "membership; DROP TABLE x")).getConfig(CONFIG_PREFIX));

        assertThatThrownBy(() -> extension.initialize(context)).isInstanceOf(EdcException.class).hasMessageContaining("table name");
    }

    @Test
    void initialize_invalidParticipantColumn_shouldThrow(DatabaseAttestationExtension extension, ServiceExtensionContext context) {
        when(context.getConfig(CONFIG_PREFIX)).thenReturn(ConfigFactory.fromMap(Map.of(
                CONFIG_PREFIX + ".membership.datasource", "default",
                CONFIG_PREFIX + ".membership.table", "membership",
                CONFIG_PREFIX + ".membership.participant-column", "pc id")).getConfig(CONFIG_PREFIX));

        assertThatThrownBy(() -> extension.initialize(context)).isInstanceOf(EdcException.class).hasMessageContaining("participant column");
    }

    @SuppressWarnings("unchecked")
    private Validator<AttestationDefinition> captureValidator() {
        var captor = ArgumentCaptor.forClass(Validator.class);
        verify(validatorRegistry).registerValidator(eq(DATABASE_ATTESTATION_TYPE), captor.capture());
        return captor.getValue();
    }

    private AttestationDefinition definition(String dataSourceName, String tableName) {
        return AttestationDefinition.Builder.newInstance().id("att1")
                .attestationType(DATABASE_ATTESTATION_TYPE)
                .participantContextId("participantContextId")
                .configuration(Map.of("dataSourceName", dataSourceName, "tableName", tableName, "columns", List.of("membership_type")))
                .build();
    }
}
