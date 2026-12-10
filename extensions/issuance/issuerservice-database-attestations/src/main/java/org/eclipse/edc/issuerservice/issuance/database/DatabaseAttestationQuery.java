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

import java.util.List;

/**
 * What a {@link DatabaseAttestationSource} reads: the {@code columns} of the row of {@code tableName} whose
 * {@code idColumn} holds the holder ID and whose {@code participantColumn} holds {@code participantContextId}.
 *
 * @param dataSourceName       the name of the datasource
 * @param tableName            the table name, optionally qualified with a schema name
 * @param idColumn             the column that holds the holder ID
 * @param participantColumn    the column that holds the participant context ID, set by the operator
 * @param participantContextId the participant context ID of the attestation definition
 * @param columns              the columns to read, each becomes a claim
 * @param required             whether the attestation fails if no row is found
 */
public record DatabaseAttestationQuery(String dataSourceName,
                                       String tableName,
                                       String idColumn,
                                       String participantColumn,
                                       String participantContextId,
                                       List<String> columns,
                                       boolean required) {
    public DatabaseAttestationQuery {
        columns = columns == null ? List.of() : List.copyOf(columns);
    }
}
