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

package org.eclipse.edc.identityhub.store.sql.credentials.schema.postgres;

import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.sql.translation.FieldTranslator;
import org.eclipse.edc.sql.translation.JsonArrayFieldTranslator;
import org.eclipse.edc.sql.translation.JsonFieldTranslator;
import org.eclipse.edc.sql.translation.SqlOperator;
import org.eclipse.edc.sql.translation.WhereClause;
import org.eclipse.edc.util.reflection.PathItem;

import java.util.List;

/**
 * Maps the canonical format of a {@link VerifiableCredential} onto its JSON representation
 * and generates query statements for Postgres.
 */
public class CredentialJsonMapping extends JsonFieldTranslator {

    private static final String CREDENTIAL_SUBJECT = "credentialSubject";

    private final FieldTranslator credentialSubjectTranslator;

    public CredentialJsonMapping(String columnName) {
        super(columnName);
        credentialSubjectTranslator = new JsonArrayFieldTranslator("%s -> '%s'".formatted(columnName, CREDENTIAL_SUBJECT));
    }

    @Override
    public String getLeftOperand(List<PathItem> path, Class<?> type) {
        var stmt = super.getLeftOperand(path, type);

        if (path.stream().allMatch(p -> p.toString().equals("types"))) {
            return "(%s)::jsonb".formatted(stmt).replace("->>", "->");
        }
        return stmt;
    }

    @Override
    public WhereClause toWhereClause(List<PathItem> path, Criterion criterion, SqlOperator operator) {
        // credentialSubject is stored as a JSON array, so a criterion on one of its fields matches if any subject has it
        if (path.size() > 1 && CREDENTIAL_SUBJECT.equals(path.get(0).toString())) {
            return credentialSubjectTranslator.toWhereClause(path.subList(1, path.size()), criterion, operator);
        }
        return super.toWhereClause(path, criterion, operator);
    }
}
