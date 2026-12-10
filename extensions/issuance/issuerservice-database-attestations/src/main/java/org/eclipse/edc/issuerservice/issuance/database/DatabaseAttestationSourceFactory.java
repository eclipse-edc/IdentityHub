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


import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationSource;
import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationSourceFactory;
import org.eclipse.edc.issuerservice.spi.issuance.model.AttestationDefinition;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.sql.QueryExecutor;
import org.eclipse.edc.transaction.datasource.spi.DataSourceRegistry;
import org.eclipse.edc.transaction.spi.TransactionContext;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.function.Supplier;

import static org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource.COLUMNS;
import static org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource.DATASOURCE_NAME;
import static org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource.DEFAULT_ID_COLUMN;
import static org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource.ID_COLUMN;
import static org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource.REQUIRED;
import static org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource.TABLE_NAME;

/**
 * Creates {@link DatabaseAttestationSource}s from the configuration of an {@link AttestationDefinition}:
 * {@code dataSourceName}, {@code tableName}, {@code columns}, {@code idColumn} (default {@code holder_id}) and
 * {@code required} (default {@code false}). The table must be one of the {@link AllowedAttestationTables}; for any other table, the source fails.
 * This also covers attestation definitions that were created before the operator removed their table from the list.
 */
public class DatabaseAttestationSourceFactory implements AttestationSourceFactory {

    private final TransactionContext transactionContext;
    private final QueryExecutor queryExecutor;
    private final Supplier<ObjectMapper> objectMapperSupplier;
    private final DataSourceRegistry dataSourceRegistry;
    private final AllowedAttestationTables allowedTables;

    public DatabaseAttestationSourceFactory(TransactionContext transactionContext, QueryExecutor queryExecutor, DataSourceRegistry dataSourceRegistry,
                                            Supplier<ObjectMapper> objectMapperSupplier, AllowedAttestationTables allowedTables) {
        this.transactionContext = transactionContext;
        this.queryExecutor = queryExecutor;
        this.dataSourceRegistry = dataSourceRegistry;
        this.objectMapperSupplier = objectMapperSupplier;
        this.allowedTables = allowedTables;
    }

    @Override
    public AttestationSource createSource(AttestationDefinition definition) {
        var configuration = definition.getConfiguration();
        var required = (Boolean) configuration.getOrDefault(REQUIRED, false);
        var dataSourceName = (String) configuration.get(DATASOURCE_NAME);
        var tableName = (String) configuration.get(TABLE_NAME);
        var idColumn = configuration.get(ID_COLUMN) instanceof String col && !col.isBlank() ? col : DEFAULT_ID_COLUMN;

        var columns = columns(configuration.get(COLUMNS));

        var allowedTable = allowedTables.find(dataSourceName, tableName);
        if (allowedTable == null) {
            return context -> Result.failure("Attestation '%s' uses a table that is not enabled for database attestations".formatted(definition.getId()));
        }

        var query = new DatabaseAttestationQuery(dataSourceName, tableName, idColumn, allowedTable.participantColumn(),
                definition.getParticipantContextId(), columns, required);
        return new DatabaseAttestationSource(query, objectMapperSupplier, dataSourceRegistry, queryExecutor, transactionContext);
    }

    /**
     * Reads the {@code columns} list of the configuration. Entries that are not strings are skipped; a missing list
     * yields an empty one, which the source rejects.
     */
    static List<String> columns(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().filter(String.class::isInstance).map(String.class::cast).toList();
    }
}
