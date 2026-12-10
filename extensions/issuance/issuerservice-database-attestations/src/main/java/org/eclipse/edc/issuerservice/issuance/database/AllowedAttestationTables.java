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

package org.eclipse.edc.issuerservice.issuance.database;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * The tables that the operator made available for database attestations. Attestation definitions may only read from a
 * table that is listed here, and only rows whose participant column holds the participant context ID of the attestation
 * definition.
 */
public class AllowedAttestationTables {

    private final List<Entry> entries;

    public AllowedAttestationTables(List<Entry> entries) {
        this.entries = List.copyOf(entries);
    }

    /**
     * Finds the entry for a datasource and table. Table names are compared case-insensitively, because Postgres folds
     * unquoted identifiers to lower case.
     *
     * @param dataSourceName the name of the datasource
     * @param tableName      the table name, optionally qualified with a schema name
     * @return the entry, or {@code null} if the table is not allowed
     */
    @Nullable
    public Entry find(String dataSourceName, String tableName) {
        if (dataSourceName == null || tableName == null) {
            return null;
        }
        return entries.stream()
                .filter(entry -> entry.dataSourceName().equals(dataSourceName) && entry.tableName().equalsIgnoreCase(tableName))
                .findFirst()
                .orElse(null);
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /**
     * A table that database attestations may read from.
     *
     * @param dataSourceName    the name of the datasource that holds the table
     * @param tableName         the table name, optionally qualified with a schema name
     * @param participantColumn the column that holds the participant context ID that owns a row
     */
    public record Entry(String dataSourceName, String tableName, String participantColumn) {
        public Entry {
            Objects.requireNonNull(dataSourceName, "dataSourceName");
            Objects.requireNonNull(tableName, "tableName");
            Objects.requireNonNull(participantColumn, "participantColumn");
        }
    }
}
