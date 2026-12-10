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

package org.eclipse.edc.issuerservice.issuance.database;


import org.eclipse.edc.issuerservice.spi.issuance.model.AttestationDefinition;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.persistence.EdcPersistenceException;
import org.eclipse.edc.sql.QueryExecutor;
import org.eclipse.edc.transaction.datasource.spi.DataSourceRegistry;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.eclipse.edc.validator.spi.ValidationResult;
import org.eclipse.edc.validator.spi.Validator;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import javax.sql.DataSource;

import static java.lang.String.format;
import static org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource.COLUMNS;
import static org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource.DATASOURCE_NAME;
import static org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource.DEFAULT_ID_COLUMN;
import static org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource.ID_COLUMN;
import static org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource.TABLE_NAME;
import static org.eclipse.edc.validator.spi.ValidationResult.failure;
import static org.eclipse.edc.validator.spi.ValidationResult.success;
import static org.eclipse.edc.validator.spi.Violation.violation;

/**
 * Validates database attestation definitions. In addition to structural checks of the configuration, it verifies that
 * the operator allowed the configured table on the configured datasource (see {@link AllowedAttestationTables}), that
 * the datasource is registered on the runtime and that the table, the ID column, the participant column and the
 * selected {@code columns} actually exist, so that misconfigurations fail at attestation creation time rather than during credential issuance.
 * <p>
 * Database errors are logged, not returned, because the caller is a participant and not the operator.
 */
public class DatabaseAttestationSourceValidator implements Validator<AttestationDefinition> {
    private static final String ATTESTATION_TYPE = "database";
    private static final String PROBE_QUERY_TEMPLATE = "SELECT %s FROM %s WHERE 1 = 0";

    private final DataSourceRegistry dataSourceRegistry;
    private final TransactionContext transactionContext;
    private final QueryExecutor queryExecutor;
    private final AllowedAttestationTables allowedTables;
    private final Monitor monitor;

    public DatabaseAttestationSourceValidator(DataSourceRegistry dataSourceRegistry, TransactionContext transactionContext, QueryExecutor queryExecutor,
                                              AllowedAttestationTables allowedTables, Monitor monitor) {
        this.dataSourceRegistry = dataSourceRegistry;
        this.transactionContext = transactionContext;
        this.queryExecutor = queryExecutor;
        this.allowedTables = allowedTables;
        this.monitor = monitor;
    }

    @Override
    public ValidationResult validate(AttestationDefinition definition) {
        if (!ATTESTATION_TYPE.equals(definition.getAttestationType())) {
            return failure(violation("Expecting attestation type: " + ATTESTATION_TYPE, ATTESTATION_TYPE));
        }
        var config = definition.getConfiguration();
        if (!(config.get(DATASOURCE_NAME) instanceof String dataSourceName) || dataSourceName.isBlank()) {
            return failure(violation(format("No %s specified", DATASOURCE_NAME), DATASOURCE_NAME));
        }
        if (!(config.get(TABLE_NAME) instanceof String tableName) || tableName.isBlank()) {
            return failure(violation(format("No %s specified", TABLE_NAME), TABLE_NAME));
        }
        if (!SqlIdentifiers.isValidTableName(tableName)) {
            return failure(violation(format("Invalid %s '%s': only letters, digits and underscores are allowed, optionally qualified with a schema name", TABLE_NAME, tableName), TABLE_NAME));
        }
        var idColumn = config.get(ID_COLUMN) instanceof String col && !col.isBlank() ? col : DEFAULT_ID_COLUMN;
        if (!SqlIdentifiers.isValidColumnName(idColumn)) {
            return failure(violation(format("Invalid %s '%s': only letters, digits and underscores are allowed", ID_COLUMN, idColumn), ID_COLUMN));
        }

        if (!(config.get(COLUMNS) instanceof List<?> columnList) || columnList.isEmpty()) {
            return failure(violation(format("No %s specified: list the columns that become claims", COLUMNS), COLUMNS));
        }
        var columns = new HashSet<String>();
        for (var column : columnList) {
            if (!(column instanceof String columnName) || !SqlIdentifiers.isValidColumnName(columnName)) {
                return failure(violation(format("Invalid entry '%s' in %s: only letters, digits and underscores are allowed", column, COLUMNS), COLUMNS));
            }
            if (!columns.add(columnName.toLowerCase())) {
                return failure(violation(format("Duplicate entry '%s' in %s", columnName, COLUMNS), COLUMNS));
            }
        }

        var allowedTable = allowedTables.find(dataSourceName, tableName);
        if (allowedTable == null) {
            return failure(violation(format("Table '%s' on datasource '%s' is not enabled for database attestations. The operator must allow it in the runtime configuration.",
                    tableName, dataSourceName), TABLE_NAME));
        }
        var participantColumn = allowedTable.participantColumn();
        if (idColumn.equalsIgnoreCase(participantColumn)) {
            return failure(violation(format("Invalid %s '%s': it must not be the participant column of the table", ID_COLUMN, idColumn), ID_COLUMN));
        }

        var dataSource = dataSourceRegistry.resolve(dataSourceName);
        if (dataSource == null) {
            return failure(violation(format("DataSource '%s' not found. It must be configured on the runtime.", dataSourceName), DATASOURCE_NAME));
        }

        var probedColumns = String.join(", ", idColumn, participantColumn, String.join(", ", columnList.stream().map(String.class::cast).toList()));
        return verifySchema(dataSource, tableName, idColumn, probedColumns);
    }

    private ValidationResult verifySchema(DataSource dataSource, String tableName, String idColumn, String probedColumns) {
        try {
            return transactionContext.execute(() -> {
                try (var connection = dataSource.getConnection()) {
                    queryExecutor.single(connection, false, resultSet -> 0, PROBE_QUERY_TEMPLATE.formatted(probedColumns, tableName));
                    return success();
                } catch (SQLException | EdcPersistenceException e) {
                    monitor.warning(format("Database attestation: columns '%s' of table '%s' could not be queried", probedColumns, tableName), e);
                    return failure(violation(format("Table '%s' with columns '%s' could not be queried on the configured datasource", tableName, probedColumns), TABLE_NAME));
                }
            });
        } catch (RuntimeException e) {
            monitor.warning("Database attestation: could not verify the datasource", e);
            return failure(violation("Could not verify datasource", DATASOURCE_NAME));
        }
    }
}
