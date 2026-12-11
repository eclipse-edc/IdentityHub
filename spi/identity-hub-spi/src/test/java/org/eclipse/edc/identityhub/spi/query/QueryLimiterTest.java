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

import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.identityhub.spi.query.QueryLimiter.MAX_LIMIT;

class QueryLimiterTest {

    private final QueryLimiter limiter = new QueryLimiter();

    @Test
    void apply_limitAtMaximum_keepsLimit() {
        var query = QuerySpec.Builder.newInstance().limit(MAX_LIMIT).build();

        assertThat(limiter.apply(query).getLimit()).isEqualTo(MAX_LIMIT);
    }

    @Test
    void apply_limitAboveMaximum_reducesLimit() {
        var query = QuerySpec.Builder.newInstance()
                .offset(10)
                .limit(MAX_LIMIT + 1)
                .filter(new Criterion("id", "=", "foo"))
                .sortField("id")
                .build();

        var limited = limiter.apply(query);

        assertThat(limited.getLimit()).isEqualTo(MAX_LIMIT);
        assertThat(limited.getOffset()).isEqualTo(10);
        assertThat(limited.getFilterExpression()).containsExactly(new Criterion("id", "=", "foo"));
        assertThat(limited.getSortField()).isEqualTo("id");
    }

    @Test
    void apply_noLimit_reducesLimit() {
        assertThat(limiter.apply(QuerySpec.none()).getLimit()).isEqualTo(MAX_LIMIT);
    }
}
