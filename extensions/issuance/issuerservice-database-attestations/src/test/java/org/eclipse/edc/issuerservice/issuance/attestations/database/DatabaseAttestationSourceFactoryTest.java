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
 *       Metaform Systems Inc. - restrict database attestations to tables allowed by the operator, select only configured columns
 *
 */

package org.eclipse.edc.issuerservice.issuance.attestations.database;

import org.eclipse.edc.issuerservice.issuance.database.AllowedAttestationTables;
import org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationQuery;
import org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSource;
import org.eclipse.edc.issuerservice.issuance.database.DatabaseAttestationSourceFactory;
import org.eclipse.edc.issuerservice.spi.issuance.model.AttestationDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.mockito.Mockito.mock;

class DatabaseAttestationSourceFactoryTest {

    private final AllowedAttestationTables allowedTables = new AllowedAttestationTables(List.of(
            new AllowedAttestationTables.Entry("test-datasource", "foobar_table", "participant_context_id")));
    private final DatabaseAttestationSourceFactory factory = new DatabaseAttestationSourceFactory(mock(), mock(), mock(), mock(), allowedTables);

    @Test
    void createSource_whenSucceeds() {
        Map<String, Object> configuration = Map.of("dataSourceName", "test-datasource",
                "tableName", "foobar_table");
        var source = factory.createSource(createDefinition(configuration));
        assertThat(source).isInstanceOf(DatabaseAttestationSource.class);
        assertThat((DatabaseAttestationSource) source).extracting(DatabaseAttestationSource::isRequired).isEqualTo(false);

    }

    @Test
    void createSource_whenRequiredSucceeds() {

        Map<String, Object> configuration = Map.of("dataSourceName", "test-datasource",
                "required", true,
                "tableName", "foobar_table");
        var source = factory.createSource(createDefinition(configuration));
        assertThat(source).isInstanceOf(DatabaseAttestationSource.class);
        assertThat((DatabaseAttestationSource) source).extracting(DatabaseAttestationSource::isRequired).isEqualTo(true);
    }

    @Test
    void createSource_readsColumns() {
        Map<String, Object> configuration = Map.of("dataSourceName", "test-datasource",
                "tableName", "foobar_table",
                "columns", List.of("membership_type", "start_date"));
        var source = factory.createSource(createDefinition(configuration));

        assertThat(source).isInstanceOf(DatabaseAttestationSource.class)
                .extracting("query")
                .isEqualTo(new DatabaseAttestationQuery("test-datasource", "foobar_table", "holder_id", "participant_context_id",
                        "participantContextId", List.of("membership_type", "start_date"), false));
    }

    @Test
    void createSource_whenColumnsMissing_shouldFailOnExecute() {
        Map<String, Object> configuration = Map.of("dataSourceName", "test-datasource",
                "tableName", "foobar_table");
        var source = factory.createSource(createDefinition(configuration));

        assertThat(source.execute(new TestAttestationContext("holder-1", Map.of()))).isFailed().detail().contains("No columns");
    }

    @Test
    void createSource_whenTableNotAllowed_shouldFailOnExecute() {
        Map<String, Object> configuration = Map.of("dataSourceName", "test-datasource",
                "tableName", "other_table");
        var source = factory.createSource(createDefinition(configuration));

        assertThat(source).isNotInstanceOf(DatabaseAttestationSource.class);
        assertThat(source.execute(new TestAttestationContext("holder-1", Map.of()))).isFailed().detail().contains("123");
    }

    @Test
    void createSource_whenDataSourceNotAllowed_shouldFailOnExecute() {
        Map<String, Object> configuration = Map.of("dataSourceName", "other-datasource",
                "tableName", "foobar_table");
        var source = factory.createSource(createDefinition(configuration));

        assertThat(source.execute(new TestAttestationContext("holder-1", Map.of()))).isFailed();
    }

    private AttestationDefinition createDefinition(Map<String, Object> configuration) {
        return AttestationDefinition.Builder.newInstance().id("123")
                .attestationType("database")
                .participantContextId("participantContextId")
                .configuration(configuration)
                .build();
    }
}
