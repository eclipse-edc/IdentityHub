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

import org.assertj.core.api.Assertions;
import org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationQuery;
import org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource;
import org.eclipse.edc.junit.annotations.PostgresqlIntegrationTest;
import org.eclipse.edc.junit.testfixtures.TestUtils;
import org.eclipse.edc.sql.QueryExecutor;
import org.eclipse.edc.sql.testfixtures.PostgresqlStoreSetupExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;

@PostgresqlIntegrationTest
@ExtendWith(PostgresqlStoreSetupExtension.class)
class DatabaseAttestationSourceTest {

    private static final String PARTICIPANT_COLUMN = "participant_context_id";
    private static final String PARTICIPANT_CONTEXT_ID = "participant-1";
    private static final List<String> ALL_COLUMNS = List.of("membership_type", "holder_id", "participant_context_id", "membership_start_date", "id");
    private final String tableName = "membership_attestation";
    private DatabaseAttestationSource attestationSource;
    private PostgresqlStoreSetupExtension extension;
    private QueryExecutor queryExecutor;

    @BeforeEach
    void setup(PostgresqlStoreSetupExtension extension, QueryExecutor queryExecutor) {
        this.extension = extension;
        this.queryExecutor = queryExecutor;

        try (Connection connection = extension.getConnection()) {
            var sql = TestUtils.getResourceFileContentAsString("test-attestation-table.sql");
            queryExecutor.execute(connection, sql);
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
        attestationSource = createSource(tableName, "holder_id");
    }

    @AfterEach
    void tearDown(PostgresqlStoreSetupExtension extension) {
        extension.runQuery("DROP TABLE %s".formatted(tableName));
    }

    @Test
    void createAttestationSource() {
        var map = attestationSource.execute(new TestAttestationContext("holder-1", Map.of()));

        assertThat(map).isSucceeded()
                .satisfies(m -> Assertions.assertThat(m).containsEntry("holder_id", "holder-1")
                        .containsEntry("membership_type", "0")
                        .hasEntrySatisfying("membership_start_date", o -> Assertions.assertThat(o).isNotNull())
                        .hasEntrySatisfying("id", o -> Assertions.assertThat(o).isNotNull()));
    }

    @Test
    void execute_sameHolderIdInOtherParticipantContext_shouldReadOwnRow() {
        var source = createSource(tableName, "holder_id", "participant-2", true);

        var map = source.execute(new TestAttestationContext("holder-1", Map.of()));

        assertThat(map).isSucceeded()
                .satisfies(m -> Assertions.assertThat(m).containsEntry("participant_context_id", "participant-2")
                        .containsEntry("membership_type", "1"));
    }

    @Test
    void execute_holderOfOtherParticipantContext_shouldNotBeFound() {
        var result = attestationSource.execute(new TestAttestationContext("holder-2", Map.of()));

        assertThat(result).isFailed().detail().contains("holder-2");
    }

    @Test
    void execute_selectsOnlyConfiguredColumns() {
        var source = createSource(tableName, "holder_id", PARTICIPANT_CONTEXT_ID, List.of("membership_type"), true);

        var map = source.execute(new TestAttestationContext("holder-1", Map.of()));

        assertThat(map).isSucceeded()
                .satisfies(m -> Assertions.assertThat(m).containsOnlyKeys("membership_type").containsEntry("membership_type", "0"));
    }

    @Test
    void execute_noColumns_shouldFail() {
        var source = createSource(tableName, "holder_id", PARTICIPANT_CONTEXT_ID, List.of(), true);

        var result = source.execute(new TestAttestationContext("holder-1", Map.of()));

        assertThat(result).isFailed().detail().contains("No columns");
    }

    @ParameterizedTest
    @ValueSource(strings = {"*", "membership_type, id", "id FROM edc_holders --"})
    void execute_invalidColumn_shouldFail(String column) {
        var source = createSource(tableName, "holder_id", PARTICIPANT_CONTEXT_ID, List.of(column), true);

        var result = source.execute(new TestAttestationContext("holder-1", Map.of()));

        assertThat(result).isFailed().detail().contains("column name");
    }

    @Test
    void execute_noParticipantContextId_shouldFail() {
        var source = createSource(tableName, "holder_id", null, true);

        var result = source.execute(new TestAttestationContext("holder-1", Map.of()));

        assertThat(result).isFailed().detail().contains("participant context");
    }

    @Test
    void createAttestationSource_whenIdNotFound_andRequired_shouldFail() {
        var result = attestationSource.execute(new TestAttestationContext("holder-notexist", Map.of()));

        assertThat(result).isFailed().detail().contains("holder-notexist");
    }

    @Test
    void createAttestationSource_whenIdNotFound_andNotRequired_shouldReturnEmptyClaims() {
        var source = createSource(tableName, "holder_id", PARTICIPANT_CONTEXT_ID, false);

        var result = source.execute(new TestAttestationContext("holder-notexist", Map.of()));

        assertThat(result).isSucceeded().satisfies(m -> Assertions.assertThat(m).isEmpty());
    }

    @Test
    void createAttestationSource_withSchemaQualifiedTableName() {
        var source = createSource("public." + tableName, "holder_id");

        var map = source.execute(new TestAttestationContext("holder-1", Map.of()));

        assertThat(map).isSucceeded()
                .satisfies(m -> Assertions.assertThat(m).containsEntry("holder_id", "holder-1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"membership_attestation; DROP TABLE membership_attestation; --",
            "membership_attestation WHERE 1=1 OR holder_id",
            "(SELECT * FROM membership_attestation) AS t"})
    void execute_invalidTableName_shouldFail(String invalidTableName) {
        var source = createSource(invalidTableName, "holder_id");

        var result = source.execute(new TestAttestationContext("holder-1", Map.of()));

        assertThat(result).isFailed().detail().contains("table name");
        assertThat(attestationSource.execute(new TestAttestationContext("holder-1", Map.of()))).isSucceeded().isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"holder_id OR 1=1 OR holder_id", "holder_id = holder_id; DROP TABLE membership_attestation; --"})
    void execute_invalidIdColumn_shouldFail(String invalidIdColumn) {
        var source = createSource(tableName, invalidIdColumn);

        var result = source.execute(new TestAttestationContext("holder-notexist", Map.of()));

        assertThat(result).isFailed().detail().contains("ID column name");
        assertThat(attestationSource.execute(new TestAttestationContext("holder-1", Map.of()))).isSucceeded().isNotNull();
    }

    private DatabaseAttestationSource createSource(String tableName, String idColumn) {
        return createSource(tableName, idColumn, PARTICIPANT_CONTEXT_ID, true);
    }

    private DatabaseAttestationSource createSource(String tableName, String idColumn, String participantContextId, boolean required) {
        return createSource(tableName, idColumn, participantContextId, ALL_COLUMNS, required);
    }

    private DatabaseAttestationSource createSource(String tableName, String idColumn, String participantContextId, List<String> columns, boolean required) {
        var query = new DatabaseAttestationQuery(extension.getDatasourceName(), tableName, idColumn, PARTICIPANT_COLUMN,
                participantContextId, columns, required);
        return new DatabaseAttestationSource(query,
                ObjectMapper::new,
                extension.getDataSourceRegistry(),
                queryExecutor,
                extension.getTransactionContext());
    }
}
