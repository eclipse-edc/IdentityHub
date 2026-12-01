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
 *
 */

package org.eclipse.edc.issuerservice.store.sql.holder;

import org.eclipse.edc.issuerservice.store.sql.holder.schema.postgres.HolderMapping;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.sql.translation.PostgresqlOperatorTranslator;
import org.eclipse.edc.sql.translation.SqlQueryStatement;

import static java.lang.String.format;
import static org.eclipse.edc.sql.statement.SqlExecuteStatement.equalTo;

/**
 * Builds the SQL templates of the {@link HolderStoreStatements} from its table and column names. The insert uses
 * {@code ON CONFLICT DO NOTHING}. Queries are translated with the {@link HolderMapping}.
 */
public class BaseSqlDialectStatements implements HolderStoreStatements {
    @Override
    public String getInsertTemplate() {
        var insert = executeStatement()
                .column(getIdColumn())
                .column(getParticipantContextIdColumn())
                .column(getDidColumn())
                .column(getHolderNameColumn())
                .column(getCreateTimestampColumn())
                .column(getLastModifiedTimestampColumn())
                .column(getAnonymousColumn())
                .jsonColumn(getPropertiesColumn())
                .insertInto(getHoldersTable());
        // a row that conflicts with an existing one is not inserted. Unlike a failed statement, this does not abort the
        // surrounding transaction
        return insert.replaceFirst(";\\s*$", "") + " ON CONFLICT DO NOTHING;";
    }

    @Override
    public String getUpdateTemplate() {
        // a holder is identified by its owner and its ID, so neither is changed
        return executeStatement()
                .column(getDidColumn())
                .column(getHolderNameColumn())
                .column(getCreateTimestampColumn())
                .column(getLastModifiedTimestampColumn())
                .column(getAnonymousColumn())
                .jsonColumn(getPropertiesColumn())
                .update(getHoldersTable(), equalTo(getParticipantContextIdColumn()), equalTo(getIdColumn()));
    }

    @Override
    public String getDeleteByIdTemplate() {
        return executeStatement().delete(getHoldersTable(), equalTo(getParticipantContextIdColumn()), equalTo(getIdColumn()));
    }

    @Override
    public String getFindByIdTemplate() {
        return format("SELECT * FROM %s WHERE %s = ? AND %s = ?", getHoldersTable(), getParticipantContextIdColumn(), getIdColumn());

    }

    @Override
    public SqlQueryStatement createQuery(QuerySpec querySpec) {
        var select = getSelectStatement();
        return new SqlQueryStatement(select, querySpec, new HolderMapping(this), new PostgresqlOperatorTranslator());
    }

    @Override
    public String getSelectStatement() {
        return format("SELECT * FROM %s", getHoldersTable());
    }
}
