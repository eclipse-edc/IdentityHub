/*
 *  Copyright (c) 2025 Cofinity-X
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Cofinity-X - initial API and implementation
 *       Metaform Systems Inc. - restrict database attestations to tables allowed by the operator, select only configured columns
 *
 */

package org.eclipse.edc.issuerservice.issuance.attestations.database;

import org.eclipse.edc.issuerservice.issuance.database.AllowedAttestationTables;
import org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSourceValidator;
import org.eclipse.edc.issuerservice.spi.issuance.model.AttestationDefinition;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.persistence.EdcPersistenceException;
import org.eclipse.edc.sql.QueryExecutor;
import org.eclipse.edc.transaction.datasource.spi.DataSourceRegistry;
import org.eclipse.edc.transaction.spi.NoopTransactionContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;


class DatabaseAttestationSourceValidatorTest {

    private final DataSourceRegistry dataSourceRegistry = mock();
    private final QueryExecutor queryExecutor = mock();
    private final DataSource dataSource = mock();
    private final Monitor monitor = mock();
    private final AllowedAttestationTables allowedTables = new AllowedAttestationTables(List.of(
            new AllowedAttestationTables.Entry("barbaz", "membership_attestations", "participant_context_id"),
            new AllowedAttestationTables.Entry("barbaz", "public.membership_attestations", "participant_context_id"),
            new AllowedAttestationTables.Entry("barbaz", "not_exist", "participant_context_id"),
            new AllowedAttestationTables.Entry("nonexistent", "membership_attestations", "participant_context_id")));
    private final DatabaseAttestationSourceValidator validator =
            new DatabaseAttestationSourceValidator(dataSourceRegistry, new NoopTransactionContext(), queryExecutor, allowedTables, monitor);

    @BeforeEach
    void setUp() throws SQLException {
        when(dataSource.getConnection()).thenReturn(mock(Connection.class));
    }

    @Test
    void validate_success() {
        when(dataSourceRegistry.resolve("barbaz")).thenReturn(dataSource);

        var definition = createDefinition(Map.of("jdbcUrl", "jdbc:postgresql://localhost:5432/postgres",
                "tableName", "membership_attestations",
                "dataSourceName", "barbaz"));

        assertThat(validator.validate(definition)).isSucceeded();
    }

    @Test
    void validate_wrongAttestationType_shouldFail() {
        var definition = AttestationDefinition.Builder.newInstance().id("att1")
                .attestationType("presentation")
                .participantContextId("participantContextId")
                .configuration(Map.of("tableName", "membership_attestations", "dataSourceName", "barbaz"))
                .build();

        assertThat(validator.validate(definition)).isFailed().detail().contains("database");
    }

    @Test
    void validate_missingDataSourceName_shouldFail() {
        var definition = createDefinition(Map.of("jdbcUrl", "jdbc:postgresql://localhost:5432/postgres",
                "tableName", "membership_attestations"));

        assertThat(validator.validate(definition)).isFailed().detail().contains("dataSourceName");
    }

    @Test
    void validate_missingTableName_shouldFail() {
        var definition = createDefinition(Map.of("jdbcUrl", "jdbc:postgresql://localhost:5432/postgres",
                "dataSourceName", "foobar"));

        assertThat(validator.validate(definition)).isFailed().detail().contains("tableName");
    }

    @Test
    void validate_nullTableName_shouldFail() {
        var configuration = new HashMap<String, Object>();
        configuration.put("dataSourceName", "foobar");
        configuration.put("tableName", null);

        assertThat(validator.validate(createDefinition(configuration))).isFailed().detail().contains("tableName");
    }

    @Test
    void validate_dataSourceNotRegistered_shouldFail() {
        when(dataSourceRegistry.resolve(anyString())).thenReturn(null);

        var definition = createDefinition(Map.of("tableName", "membership_attestations", "dataSourceName", "nonexistent"));

        assertThat(validator.validate(definition)).isFailed().detail().contains("nonexistent");
    }

    @Test
    void validate_tableNotExists_shouldFail() {
        when(dataSourceRegistry.resolve("barbaz")).thenReturn(dataSource);
        when(queryExecutor.single(any(), anyBoolean(), any(), anyString()))
                .thenThrow(new EdcPersistenceException("relation \"not_exist\" does not exist"));

        var definition = createDefinition(Map.of("tableName", "not_exist", "dataSourceName", "barbaz"));

        assertThat(validator.validate(definition)).isFailed().detail().contains("not_exist");
    }

    @Test
    void validate_connectionFails_shouldFail() throws SQLException {
        when(dataSourceRegistry.resolve("barbaz")).thenReturn(dataSource);
        when(dataSource.getConnection()).thenThrow(new SQLException("connection refused"));

        var definition = createDefinition(Map.of("tableName", "membership_attestations", "dataSourceName", "barbaz"));

        assertThat(validator.validate(definition)).isFailed().detail().doesNotContain("connection refused");
        verify(monitor).warning(anyString(), any(SQLException.class));
    }

    @Test
    void validate_tableNotExists_shouldNotReturnDatabaseError() {
        when(dataSourceRegistry.resolve("barbaz")).thenReturn(dataSource);
        when(queryExecutor.single(any(), anyBoolean(), any(), anyString()))
                .thenThrow(new EdcPersistenceException("relation \"secret_schema.not_exist\" does not exist"));

        var definition = createDefinition(Map.of("tableName", "not_exist", "dataSourceName", "barbaz"));

        assertThat(validator.validate(definition)).isFailed().detail().doesNotContain("secret_schema");
        verify(monitor).warning(anyString(), any(EdcPersistenceException.class));
    }

    @Test
    void validate_missingColumns_shouldFail() {
        var definition = createDefinitionWithoutDefaults(Map.of("tableName", "membership_attestations", "dataSourceName", "barbaz"));

        assertThat(validator.validate(definition)).isFailed().detail().contains("columns");
        verifyNoInteractions(dataSourceRegistry, queryExecutor);
    }

    @Test
    void validate_emptyColumns_shouldFail() {
        var definition = createDefinition(Map.of("tableName", "membership_attestations", "dataSourceName", "barbaz", "columns", List.of()));

        assertThat(validator.validate(definition)).isFailed().detail().contains("columns");
        verifyNoInteractions(dataSourceRegistry, queryExecutor);
    }

    @ParameterizedTest
    @ValueSource(strings = {"*", "membership_type, id", "membership_type FROM membership_attestations; --", "t.membership_type", "\"membership_type\""})
    void validate_invalidColumn_shouldFail(String column) {
        var definition = createDefinition(Map.of("tableName", "membership_attestations", "dataSourceName", "barbaz", "columns", List.of(column)));

        assertThat(validator.validate(definition)).isFailed().detail().contains("columns");
        verifyNoInteractions(dataSourceRegistry, queryExecutor);
    }

    @Test
    void validate_columnNotString_shouldFail() {
        var definition = createDefinition(Map.of("tableName", "membership_attestations", "dataSourceName", "barbaz", "columns", List.of(42)));

        assertThat(validator.validate(definition)).isFailed().detail().contains("columns");
    }

    @Test
    void validate_duplicateColumn_shouldFail() {
        var definition = createDefinition(Map.of("tableName", "membership_attestations", "dataSourceName", "barbaz",
                "columns", List.of("membership_type", "MEMBERSHIP_TYPE")));

        assertThat(validator.validate(definition)).isFailed().detail().contains("Duplicate");
    }

    @Test
    void validate_tableNotAllowed_shouldFail() {
        var definition = createDefinition(Map.of("tableName", "edc_holders", "dataSourceName", "barbaz"));

        assertThat(validator.validate(definition)).isFailed().detail().contains("not enabled");
        verifyNoInteractions(dataSourceRegistry, queryExecutor);
    }

    @Test
    void validate_dataSourceNotAllowed_shouldFail() {
        var definition = createDefinition(Map.of("tableName", "membership_attestations", "dataSourceName", "other"));

        assertThat(validator.validate(definition)).isFailed().detail().contains("not enabled");
        verifyNoInteractions(dataSourceRegistry, queryExecutor);
    }

    @Test
    void validate_tableNameDiffersInCase_shouldSucceed() {
        when(dataSourceRegistry.resolve("barbaz")).thenReturn(dataSource);

        var definition = createDefinition(Map.of("tableName", "Membership_Attestations", "dataSourceName", "barbaz"));

        assertThat(validator.validate(definition)).isSucceeded();
    }

    @Test
    void validate_idColumnIsParticipantColumn_shouldFail() {
        var definition = createDefinition(Map.of("tableName", "membership_attestations",
                "dataSourceName", "barbaz",
                "idColumn", "participant_context_id"));

        assertThat(validator.validate(definition)).isFailed().detail().contains("idColumn");
        verifyNoInteractions(dataSourceRegistry, queryExecutor);
    }

    @Test
    void validate_customIdColumn_isUsedInProbeQuery() {
        when(dataSourceRegistry.resolve("barbaz")).thenReturn(dataSource);

        var definition = createDefinition(Map.of("tableName", "membership_attestations",
                "dataSourceName", "barbaz",
                "idColumn", "custom_id"));

        assertThat(validator.validate(definition)).isSucceeded();

        var queryCaptor = ArgumentCaptor.forClass(String.class);
        verify(queryExecutor).single(any(), anyBoolean(), any(), queryCaptor.capture());
        assertThat(queryCaptor.getValue()).contains("custom_id").contains("participant_context_id").contains("membership_type").contains("membership_attestations");
    }

    @Test
    void validate_defaultIdColumn_isUsedInProbeQuery() {
        when(dataSourceRegistry.resolve("barbaz")).thenReturn(dataSource);

        var definition = createDefinition(Map.of("tableName", "membership_attestations", "dataSourceName", "barbaz"));

        assertThat(validator.validate(definition)).isSucceeded();

        var queryCaptor = ArgumentCaptor.forClass(String.class);
        verify(queryExecutor).single(any(), anyBoolean(), any(), queryCaptor.capture());
        assertThat(queryCaptor.getValue()).contains("holder_id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"membership_attestations; DROP TABLE foo", "membership_attestations WHERE 1=1 --",
            "\"membership_attestations\"", "1membership", "public.membership.attestations", "membership-attestations"})
    void validate_invalidTableName_shouldFail(String tableName) {
        var definition = createDefinition(Map.of("tableName", tableName, "dataSourceName", "barbaz"));

        assertThat(validator.validate(definition)).isFailed().detail().contains("tableName");
        verifyNoInteractions(dataSourceRegistry, queryExecutor);
    }

    @ParameterizedTest
    @ValueSource(strings = {"holder_id FROM membership_attestations; --", "holder_id, id", "public.holder_id", "\"holder_id\""})
    void validate_invalidIdColumn_shouldFail(String idColumn) {
        var definition = createDefinition(Map.of("tableName", "membership_attestations",
                "dataSourceName", "barbaz",
                "idColumn", idColumn));

        assertThat(validator.validate(definition)).isFailed().detail().contains("idColumn");
        verifyNoInteractions(dataSourceRegistry, queryExecutor);
    }

    @Test
    void validate_schemaQualifiedTableName_shouldSucceed() {
        when(dataSourceRegistry.resolve("barbaz")).thenReturn(dataSource);

        var definition = createDefinition(Map.of("tableName", "public.membership_attestations", "dataSourceName", "barbaz"));

        assertThat(validator.validate(definition)).isSucceeded();
    }

    private AttestationDefinition createDefinition(Map<String, Object> configuration) {
        var withColumns = new HashMap<String, Object>(configuration);
        withColumns.putIfAbsent("columns", List.of("membership_type"));
        return createDefinitionWithoutDefaults(withColumns);
    }

    private AttestationDefinition createDefinitionWithoutDefaults(Map<String, Object> configuration) {
        return AttestationDefinition.Builder.newInstance().id("att1")
                .attestationType("database")
                .participantContextId("participantContextId")
                .configuration(configuration)
                .build();
    }
}
