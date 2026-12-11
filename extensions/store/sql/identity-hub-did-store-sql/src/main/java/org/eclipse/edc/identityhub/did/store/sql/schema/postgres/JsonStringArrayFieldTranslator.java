/*
 *  Copyright (c) 2026 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.did.store.sql.schema.postgres;

import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.sql.translation.FieldTranslator;
import org.eclipse.edc.sql.translation.SqlOperator;
import org.eclipse.edc.sql.translation.WhereClause;
import org.eclipse.edc.util.reflection.PathItem;

import java.util.List;

import static org.eclipse.edc.sql.translation.FieldTranslator.toValuePlaceholder;

/**
 * Translates a criterion on a JSON array of strings, e.g. {@code document.authentication = 'key-1'}, into an
 * {@code EXISTS} sub query that matches when at least one element satisfies the criterion.
 */
public class JsonStringArrayFieldTranslator implements FieldTranslator {

    private static final String ELEMENT_ALIAS = "element";
    private static final String ELEMENT_COLUMN = ELEMENT_ALIAS + ".value";

    private final String arrayExpression;

    public JsonStringArrayFieldTranslator(String arrayExpression) {
        this.arrayExpression = arrayExpression;
    }

    @Override
    public String getLeftOperand(List<PathItem> path, Class<?> rightOperandType) {
        return ELEMENT_COLUMN;
    }

    @Override
    public WhereClause toWhereClause(List<PathItem> path, Criterion criterion, SqlOperator operator) {
        // json_array_elements_text() unwraps each string (no JSON quotes), so it compares to the parameter as is. Unlike
        // a join with the array, EXISTS returns each row once, however many of its elements match.
        var sql = "EXISTS (SELECT 1 FROM json_array_elements_text(%s) AS %s WHERE %s %s %s)"
                .formatted(arrayExpression, ELEMENT_ALIAS, ELEMENT_COLUMN, operator.representation(), toValuePlaceholder(criterion));
        return new WhereClause(sql, toParameters(criterion));
    }
}
