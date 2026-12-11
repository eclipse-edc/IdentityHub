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

package org.eclipse.edc.identityhub.spi.query;

import org.eclipse.edc.spi.query.QuerySpec;

import java.util.function.UnaryOperator;

/**
 * Reduces the limit of a {@link QuerySpec} of an API request to {@link #MAX_LIMIT} if it is higher.
 */
public class QueryLimiter implements UnaryOperator<QuerySpec> {

    /**
     * The highest limit an API request gets.
     */
    public static final int MAX_LIMIT = 1000;

    @Override
    public QuerySpec apply(QuerySpec querySpec) {
        if (querySpec.getLimit() <= MAX_LIMIT) {
            return querySpec;
        }
        return querySpec.toBuilder().limit(MAX_LIMIT).build();
    }
}
