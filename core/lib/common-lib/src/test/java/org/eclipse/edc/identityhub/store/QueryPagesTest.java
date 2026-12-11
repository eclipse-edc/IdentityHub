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
import org.eclipse.edc.spi.query.SortOrder;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.spi.query.Criterion.criterion;

class QueryPagesTest {

    private static final int PAGE_SIZE = 100;
    private final QuerySpec query = QuerySpec.Builder.newInstance()
            .filter(criterion("state", "=", 100))
            .build();

    @Test
    void forEachPage_shouldProcessAllEntities() {
        var store = new FakeStore(250);
        var processed = new ArrayList<String>();
        var pageSizes = new ArrayList<Integer>();

        QueryPages.forEachPage(query, PAGE_SIZE, store::fetch, Function.identity(), page -> {
            pageSizes.add(page.size());
            processed.addAll(page);
        });

        assertThat(processed).hasSize(250).doesNotHaveDuplicates();
        assertThat(pageSizes).containsExactly(100, 100, 50);
    }

    @Test
    void forEachPage_whenEntitiesStopMatching_shouldNotSkipOthers() {
        var store = new FakeStore(250);
        var processed = new ArrayList<String>();

        // e.g. the state of each processed entity changes, so the query does not match it anymore: with an offset, the
        // remaining entities would move to earlier pages, which have been processed already
        QueryPages.forEachPage(query, PAGE_SIZE, store::fetch, Function.identity(), page -> {
            processed.addAll(page);
            store.stopMatching(page);
        });

        assertThat(processed).hasSize(250).doesNotHaveDuplicates();
    }

    @Test
    void forEachPage_shouldContinueAfterLastIdOfPreviousPage() {
        var store = new FakeStore(150);

        QueryPages.forEachPage(query, PAGE_SIZE, store::fetch, Function.identity(), page -> { });

        assertThat(store.queries).hasSize(2);
        assertThat(store.queries).allSatisfy(pageQuery -> {
            assertThat(pageQuery.getFilterExpression()).contains(criterion("state", "=", 100));
            assertThat(pageQuery.getSortField()).isEqualTo("id");
            assertThat(pageQuery.getSortOrder()).isEqualTo(SortOrder.ASC);
            assertThat(pageQuery.getLimit()).isEqualTo(PAGE_SIZE);
        });
        assertThat(store.queries.get(0).getFilterExpression()).hasSize(1);
        assertThat(store.queries.get(1).getFilterExpression()).contains(criterion("id", ">", FakeStore.idOf(99)));
    }

    @Test
    void forEachPage_whenLastPageIsFull_shouldStopAtEmptyPage() {
        var store = new FakeStore(200);
        var pages = new ArrayList<Integer>();

        QueryPages.forEachPage(query, PAGE_SIZE, store::fetch, Function.identity(), page -> pages.add(page.size()));

        assertThat(pages).containsExactly(100, 100);
        assertThat(store.queries).hasSize(3);
    }

    @Test
    void forEachPage_whenNoEntities_shouldNotProcessAnything() {
        var store = new FakeStore(0);
        var pages = new ArrayList<Integer>();

        QueryPages.forEachPage(query, PAGE_SIZE, store::fetch, Function.identity(), page -> pages.add(page.size()));

        assertThat(pages).isEmpty();
        assertThat(store.queries).hasSize(1);
    }

    @Test
    void forEachPageOfEachParticipantContext_shouldProcessAllEntitiesOfAllParticipantContexts() {
        // IDs are unique per participant context only, so both participant contexts hold entities with the same IDs
        var entities = new ArrayList<Entity>();
        entities.addAll(entitiesOf("participant-b", PAGE_SIZE));
        entities.addAll(entitiesOf("participant-a", 150));
        var store = new PagedQueryAnswer<>(entities, Entity::participantContextId, Entity::id);
        var processed = new ArrayList<Entity>();
        var pages = new ArrayList<Collection<Entity>>();

        QueryPages.forEachPageOfEachParticipantContext(query, PAGE_SIZE, store::apply, Entity::participantContextId, Entity::id, page -> {
            pages.add(page);
            processed.addAll(page);
        });

        assertThat(processed).hasSize(250).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(entities);
        assertThat(pages).extracting(Collection::size).containsExactly(100, 50, 100);
        assertThat(pages).allSatisfy(page -> assertThat(page).extracting(Entity::participantContextId).containsOnly(page.iterator().next().participantContextId()));
    }

    @Test
    void forEachPageOfEachParticipantContext_shouldPageWithinOneParticipantContextAfterTheOther() {
        var entities = new ArrayList<Entity>();
        entities.addAll(entitiesOf("participant-a", 10));
        entities.addAll(entitiesOf("participant-b", 10));
        var store = new PagedQueryAnswer<>(entities, Entity::participantContextId, Entity::id);
        var queries = new ArrayList<QuerySpec>();

        QueryPages.forEachPageOfEachParticipantContext(query, PAGE_SIZE, pageQuery -> {
            queries.add(pageQuery);
            return store.apply(pageQuery);
        }, Entity::participantContextId, Entity::id, page -> { });

        assertThat(queries).hasSize(5).allSatisfy(pageQuery -> assertThat(pageQuery.getFilterExpression()).contains(criterion("state", "=", 100)));
        assertThat(queries.get(0).getFilterExpression()).hasSize(1);
        assertThat(queries.get(0).getSortField()).isEqualTo("participantContextId");
        assertThat(queries.get(0).getLimit()).isEqualTo(1);
        assertThat(queries.get(1).getFilterExpression()).contains(criterion("participantContextId", "=", "participant-a"));
        assertThat(queries.get(1).getSortField()).isEqualTo("id");
        assertThat(queries.get(1).getLimit()).isEqualTo(PAGE_SIZE);
        assertThat(queries.get(2).getFilterExpression()).contains(criterion("participantContextId", ">", "participant-a"));
        assertThat(queries.get(3).getFilterExpression()).contains(criterion("participantContextId", "=", "participant-b"));
        assertThat(queries.get(4).getFilterExpression()).contains(criterion("participantContextId", ">", "participant-b"));
    }

    @Test
    void forEachPageOfEachParticipantContext_whenNoEntities_shouldNotProcessAnything() {
        var store = new PagedQueryAnswer<Entity>(List.of(), Entity::participantContextId, Entity::id);
        var pages = new ArrayList<Integer>();

        QueryPages.forEachPageOfEachParticipantContext(query, PAGE_SIZE, store::apply, Entity::participantContextId, Entity::id, page -> pages.add(page.size()));

        assertThat(pages).isEmpty();
    }

    private static List<Entity> entitiesOf(String participantContextId, int count) {
        return IntStream.range(0, count).mapToObj(i -> new Entity(participantContextId, FakeStore.idOf(i))).toList();
    }

    private record Entity(String participantContextId, String id) {
    }

    /**
     * Holds entity IDs that match the query until they are told to stop, and applies a page query to them like a store does.
     */
    private static class FakeStore {
        private final TreeSet<String> matching = new TreeSet<>();
        private final List<QuerySpec> queries = new ArrayList<>();

        FakeStore(int count) {
            IntStream.range(0, count).mapToObj(FakeStore::idOf).forEach(matching::add);
        }

        static String idOf(int index) {
            return "entity-%04d".formatted(index);
        }

        Collection<String> fetch(QuerySpec pageQuery) {
            queries.add(pageQuery);
            var after = pageQuery.getFilterExpression().stream()
                    .filter(criterion -> criterion.getOperandLeft().equals("id") && criterion.getOperator().equals(">"))
                    .map(Criterion::getOperandRight)
                    .map(Object::toString)
                    .findFirst();
            var candidates = after.map(id -> matching.tailSet(id, false)).orElse(matching);
            return candidates.stream().limit(pageQuery.getLimit()).toList();
        }

        void stopMatching(Collection<String> ids) {
            matching.removeAll(ids);
        }
    }
}
