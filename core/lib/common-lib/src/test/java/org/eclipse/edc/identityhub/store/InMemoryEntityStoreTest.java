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

package org.eclipse.edc.identityhub.store;

import org.eclipse.edc.spi.query.QueryResolver;
import org.eclipse.edc.spi.result.StoreResult;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InMemoryEntityStoreTest {

    private final InMemoryEntityStore<String> store = new InMemoryEntityStore<>() {
        @Override
        protected String getId(String newObject) {
            if (newObject.isEmpty()) {
                throw new IllegalArgumentException("An empty entity has no ID");
            }
            return newObject;
        }

        @Override
        protected QueryResolver<String> createQueryResolver() {
            return (stream, spec) -> stream;
        }
    };

    @Test
    void create_whenIdCannotBeDetermined_shouldReleaseLock() {
        assertThatThrownBy(() -> store.create("")).isInstanceOf(IllegalArgumentException.class);

        // the lock is reentrant, so only another thread can tell whether it is still held
        var result = CompletableFuture.supplyAsync(() -> store.create("test-id"));

        assertThat(result).succeedsWithin(Duration.ofSeconds(5))
                .matches(StoreResult::succeeded);
    }
}
