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

package org.eclipse.edc.identityhub.store;

import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Answers the page queries of {@link QueryPages} from a fixed set of entities, like a store does: it applies the
 * criteria on the participant context ID and the ID, the sort order and the limit. All other criteria are ignored, so the
 * entities are expected to match them.
 *
 * @param <T> the type of the entities
 */
public class PagedQueryAnswer<T> implements Function<QuerySpec, List<T>> {

    private static final String ID = "id";
    private static final String PARTICIPANT_CONTEXT_ID = "participantContextId";

    private final List<T> entities;
    private final Function<T, String> participantContextIdOf;
    private final Function<T, String> idOf;

    public PagedQueryAnswer(Collection<T> entities, Function<T, String> participantContextIdOf, Function<T, String> idOf) {
        this.entities = new ArrayList<>(entities);
        this.participantContextIdOf = participantContextIdOf;
        this.idOf = idOf;
    }

    @Override
    public List<T> apply(QuerySpec query) {
        var matches = entities.stream();
        for (var criterion : query.getFilterExpression()) {
            matches = matches.filter(matcherOf(criterion));
        }
        var sortField = query.getSortField();
        if (sortField != null) {
            matches = matches.sorted(Comparator.comparing(fieldOf(sortField)));
        }
        return matches.limit(query.getLimit()).toList();
    }

    private Predicate<T> matcherOf(Criterion criterion) {
        var field = criterion.getOperandLeft().toString();
        if (!field.equals(ID) && !field.equals(PARTICIPANT_CONTEXT_ID)) {
            return entity -> true;
        }
        var value = criterion.getOperandRight().toString();
        return switch (criterion.getOperator()) {
            case "=" -> entity -> fieldOf(field).apply(entity).equals(value);
            case ">" -> entity -> fieldOf(field).apply(entity).compareTo(value) > 0;
            default -> throw new IllegalArgumentException("Unsupported operator: " + criterion.getOperator());
        };
    }

    private Function<T, String> fieldOf(String field) {
        return switch (field) {
            case ID -> idOf;
            case PARTICIPANT_CONTEXT_ID -> participantContextIdOf;
            default -> throw new IllegalArgumentException("Unsupported sort field: " + field);
        };
    }
}
