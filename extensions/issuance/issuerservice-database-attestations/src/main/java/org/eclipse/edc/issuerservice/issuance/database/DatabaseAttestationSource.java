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
 *       Metaform Systems Inc. - scope the lookup to the participant context of the attestation definition, select only configured columns
 *
 */

package org.eclipse.edc.issuerservice.issuance.database;

import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationContext;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationSource;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.sql.QueryExecutor;
import org.eclipse.edc.sql.store.AbstractSqlStore;
import org.eclipse.edc.transaction.datasource.spi.DataSourceRegistry;
import org.eclipse.edc.transaction.spi.TransactionContext;
import tools.jackson.databind.ObjectMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import static org.eclipse.edc.spi.result.Result.failure;
import static org.eclipse.edc.spi.result.Result.success;

/**
 * Resolves an attestation from a Postgres database. The resulting input claims map is resolved by executing a {@code SELECT} statement
 * against the database. Only the columns listed in the attestation definition are selected, and each of them is a key
 * in the claims map, so no other data of the row ends up in the issuance process.
 * <p>
 * Only the row whose ID column holds the holder ID and whose participant column holds the participant context ID of
 * the attestation definition is read, so that a participant context cannot read rows of another one.
 */
public class DatabaseAttestationSource extends AbstractSqlStore implements AttestationSource {
    public static final String DATASOURCE_NAME = "dataSourceName";
    public static final String TABLE_NAME = "tableName";
    public static final String REQUIRED = "required";
    public static final String ID_COLUMN = "idColumn";
    public static final String DEFAULT_ID_COLUMN = "holder_id";
    public static final String COLUMNS = "columns";
    private final DatabaseAttestationQuery query;
    private final TransactionContext transactionContext;
    private final QueryExecutor queryExecutor;

    /**
     * Instantiate a new {@link DatabaseAttestationSource}
     *
     * @param query                What to read. The datasource must be configured using a {@link org.eclipse.edc.spi.system.configuration.Config}
     * @param objectMapperSupplier Currently not needed. Simply pass {@code ObjectMapper::new}
     * @param dataSourceRegistry   The datasource registry, that contains configuration for the data source
     * @param queryExecutor        A {@link QueryExecutor}
     * @param transactionContext   A {@link TransactionContext}
     */
    public DatabaseAttestationSource(DatabaseAttestationQuery query, Supplier<ObjectMapper> objectMapperSupplier,
                                     DataSourceRegistry dataSourceRegistry, QueryExecutor queryExecutor,
                                     TransactionContext transactionContext) {
        super(dataSourceRegistry, query.dataSourceName(), transactionContext, objectMapperSupplier, queryExecutor);
        this.query = query;
        this.transactionContext = transactionContext;
        this.queryExecutor = queryExecutor;
    }

    @Override
    public Result<Map<String, Object>> execute(AttestationContext context) {
        var tableName = query.tableName();
        if (!SqlIdentifiers.isValidTableName(tableName)) {
            return failure("Invalid table name '%s'".formatted(tableName));
        }
        if (!SqlIdentifiers.isValidColumnName(query.idColumn())) {
            return failure("Invalid ID column name '%s'".formatted(query.idColumn()));
        }
        if (!SqlIdentifiers.isValidColumnName(query.participantColumn())) {
            return failure("Invalid participant column name '%s'".formatted(query.participantColumn()));
        }
        if (query.columns().isEmpty()) {
            return failure("No columns configured for the attestation in table '%s'".formatted(tableName));
        }
        var invalidColumn = query.columns().stream().filter(column -> !SqlIdentifiers.isValidColumnName(column)).findFirst();
        if (invalidColumn.isPresent()) {
            return failure("Invalid column name '%s'".formatted(invalidColumn.get()));
        }
        if (query.participantContextId() == null) {
            return failure("No participant context ID for the attestation in table '%s'".formatted(tableName));
        }
        var holderId = context.participantContextId();
        return transactionContext.execute(() -> {
            try (var connection = getConnection()) {

                var sql = "SELECT %s FROM %s WHERE %s = ? AND %s = ?".formatted(String.join(", ", query.columns()), tableName, query.idColumn(), query.participantColumn());
                var claims = queryExecutor.single(connection, true, this::mapGenericResult, sql, holderId, query.participantContextId());
                if (claims == null) {
                    return query.required() ?
                            failure("No attestation found in table '%s' for '%s'".formatted(tableName, holderId)) :
                            success(Map.of());
                }
                return success(claims);

            } catch (SQLException e) {
                throw new RuntimeException(e);
            }
        });
    }

    public boolean isRequired() {
        return query.required();
    }

    private Map<String, Object> mapGenericResult(ResultSet resultSet) {
        try {
            var map = new HashMap<String, Object>();
            var metaData = resultSet.getMetaData();
            var cols = metaData.getColumnCount();
            for (int i = 1; i <= cols; i++) {
                var columnName = metaData.getColumnName(i);
                var value = resultSet.getString(columnName);
                map.put(columnName, value);
            }

            return map;
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }
}
