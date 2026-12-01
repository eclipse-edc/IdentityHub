/*
 *  Copyright (c) 2024 Metaform Systems, Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems, Inc. - initial API and implementation
 *
 */

package org.eclipse.edc.identityhub.store.sql.keypair;

import org.eclipse.edc.identityhub.store.sql.keypair.schema.postgres.KeyPairResourceMapping;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.sql.translation.PostgresqlOperatorTranslator;
import org.eclipse.edc.sql.translation.SqlQueryStatement;

import static java.lang.String.format;
import static org.eclipse.edc.sql.statement.SqlExecuteStatement.equalTo;

/**
 * Builds the SQL templates of the {@link KeyPairResourceStoreStatements} from its table and column names. The insert uses
 * {@code ON CONFLICT DO NOTHING}. Queries are translated with the {@link KeyPairResourceMapping}.
 */
public class BaseSqlDialectStatements implements KeyPairResourceStoreStatements {
    @Override
    public String getInsertTemplate() {
        var insert = executeStatement()
                .column(getIdColumn())
                .column(getParticipantContextIdColumn())
                .column(getTimestampColumn())
                .column(getKeyIdColumn())
                .column(getGroupNameColumn())
                .column(getIsDefaultKeyPairColumn())
                .column(getUseDurationColumn())
                .column(getRotationDurationColumn())
                .column(getSerializedPublicKeyColumn())
                .column(getPrivateKeyAliasColumn())
                .column(getPrivateKeyManagedColumn())
                .column(getStateColumn())
                .column(getKeyContextColumn())
                .column(getUsageColumn())
                .insertInto(getTableName());
        // a row that conflicts with an existing one is not inserted. Unlike a failed statement, this does not abort the
        // surrounding transaction
        return insert.replaceFirst(";\\s*$", "") + " ON CONFLICT DO NOTHING;";
    }

    @Override
    public String getUpdateTemplate() {
        // the owner of a key pair never changes, so a key pair of another participant context is not updated
        return executeStatement()
                .column(getTimestampColumn())
                .column(getKeyIdColumn())
                .column(getGroupNameColumn())
                .column(getIsDefaultKeyPairColumn())
                .column(getUseDurationColumn())
                .column(getRotationDurationColumn())
                .column(getSerializedPublicKeyColumn())
                .column(getPrivateKeyAliasColumn())
                .column(getPrivateKeyManagedColumn())
                .column(getStateColumn())
                .column(getKeyContextColumn())
                .column(getUsageColumn())
                .update(getTableName(), equalTo(getParticipantContextIdColumn()), equalTo(getIdColumn()));
    }

    @Override
    public String getDeleteByIdTemplate() {
        return executeStatement().delete(getTableName(), getIdColumn());
    }

    @Override
    public String getFindByIdTemplate() {
        return format("SELECT * FROM %s WHERE %s = ?", getTableName(), getIdColumn());

    }

    @Override
    public SqlQueryStatement createQuery(QuerySpec querySpec) {
        var select = getSelectStatement();
        return new SqlQueryStatement(select, querySpec, new KeyPairResourceMapping(this), new PostgresqlOperatorTranslator());
    }

    @Override
    public String getSelectStatement() {
        return format("SELECT * FROM %s", getTableName());
    }
}
