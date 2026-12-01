/*
 *  Copyright (c) 2023 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.store.sql.credentials;

import org.eclipse.edc.identityhub.store.sql.credentials.schema.postgres.VerifiableCredentialResourceMapping;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.sql.translation.PostgresqlOperatorTranslator;
import org.eclipse.edc.sql.translation.SqlQueryStatement;

import static java.lang.String.format;
import static org.eclipse.edc.sql.statement.SqlExecuteStatement.equalTo;

/**
 * Builds the SQL templates of the {@link CredentialStoreStatements} from its table and column names. The insert uses
 * {@code ON CONFLICT DO NOTHING}. Queries are translated with the {@link VerifiableCredentialResourceMapping}.
 */
public class BaseSqlDialectStatements implements CredentialStoreStatements {
    @Override
    public String getInsertTemplate() {
        var insert = executeStatement()
                .column(getIdColumn())
                .column(getCreateTimestampColumn())
                .column(getIssuerIdColumn())
                .column(getHolderIdColumn())
                .column(getVcStateColumn())
                .jsonColumn(getMetadataColumn())
                .jsonColumn(getIssuancePolicyColumn())
                .jsonColumn(getReissuancePolicyColumn())
                .column(getVcFormatColumn())
                .column(getRawVcColumn())
                .jsonColumn(getVerifiableCredentialColumn())
                .column(getParticipantContextIdColumn())
                .column(getUsageColumn())
                .insertInto(getCredentialResourceTable());
        // a row that conflicts with an existing one is not inserted. Unlike a failed statement, this does not abort the
        // surrounding transaction
        return insert.replaceFirst(";\\s*$", "") + " ON CONFLICT DO NOTHING;";
    }

    @Override
    public String getUpdateTemplate() {
        // a credential is identified by its owner and its ID, so neither is changed
        return executeStatement()
                .column(getCreateTimestampColumn())
                .column(getIssuerIdColumn())
                .column(getHolderIdColumn())
                .column(getVcStateColumn())
                .jsonColumn(getMetadataColumn())
                .jsonColumn(getIssuancePolicyColumn())
                .jsonColumn(getReissuancePolicyColumn())
                .column(getVcFormatColumn())
                .column(getRawVcColumn())
                .jsonColumn(getVerifiableCredentialColumn())
                .column(getUsageColumn())
                .update(getCredentialResourceTable(), equalTo(getParticipantContextIdColumn()), equalTo(getIdColumn()));
    }

    @Override
    public String getDeleteByIdTemplate() {
        return executeStatement().delete(getCredentialResourceTable(), equalTo(getParticipantContextIdColumn()), equalTo(getIdColumn()));
    }

    @Override
    public String getFindByIdTemplate() {
        return format("SELECT * FROM %s WHERE %s = ? AND %s = ?", getCredentialResourceTable(), getParticipantContextIdColumn(), getIdColumn());
    }

    @Override
    public SqlQueryStatement createQuery(QuerySpec querySpec) {
        var select = getSelectStatement();
        return new SqlQueryStatement(select, querySpec, new VerifiableCredentialResourceMapping(this), new PostgresqlOperatorTranslator());
    }

    @Override
    public String getSelectStatement() {
        return format("SELECT * FROM %s", getCredentialResourceTable());
    }
}
