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
 *
 */

package org.eclipse.edc.issuerservice.spi.issuance.attestation.store;

import org.eclipse.edc.issuerservice.spi.issuance.attestation.AttestationDefinitionStore;
import org.eclipse.edc.issuerservice.spi.issuance.model.AttestationDefinition;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.StoreFailure;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;

public abstract class AttestationDefinitionStoreTestBase {
    private static final String PARTICIPANT_CONTEXT_ID = "test-participant";

    @Test
    void create() {
        var res = getStore().create(createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar")));
        assertThat(res).isSucceeded();
    }

    @Test
    void create_whenExists_expectFailure() {
        getStore().create(createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar")));
        var res = getStore().create(createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar")));
        assertThat(res).isFailed().satisfies(f -> assertThat(f.getReason()).isEqualTo(StoreFailure.Reason.ALREADY_EXISTS));
    }

    @Test
    void resolveDefinition() {
        var att = createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar"));
        getStore().create(att);

        assertThat(getStore().resolveDefinition(PARTICIPANT_CONTEXT_ID, "test-id")).usingRecursiveComparison().isEqualTo(att);
    }

    @Test
    void create_whenIdExistsInOtherParticipantContext_shouldSucceed() {
        var att = createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar"));
        getStore().create(att);
        var other = AttestationDefinition.Builder.newInstance()
                .id("test-id")
                .attestationType("other-type")
                .configuration(Map.of())
                .participantContextId("other-participant")
                .build();

        assertThat(getStore().create(other)).isSucceeded();
        assertThat(getStore().resolveDefinition(PARTICIPANT_CONTEXT_ID, "test-id")).usingRecursiveComparison().isEqualTo(att);
        assertThat(getStore().resolveDefinition("other-participant", "test-id")).usingRecursiveComparison().isEqualTo(other);
    }

    @Test
    void resolveDefinition_whenOwnedByOtherParticipantContext_shouldReturnNull() {
        getStore().create(createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar")));

        assertThat(getStore().resolveDefinition("other-participant", "test-id")).isNull();
    }

    @Test
    void resolveDefinition_whenNotExists() {
        assertThat(getStore().resolveDefinition(PARTICIPANT_CONTEXT_ID, "test-id")).isNull();
    }

    @Test
    void update() {
        var att = createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar"));
        getStore().create(att);

        var updatedAtt = createAttestationDefinition("test-id", "test-type", Map.of("bar", "baz"));
        assertThat(getStore().update(updatedAtt)).isSucceeded();

        var dbAtt = getStore().resolveDefinition(PARTICIPANT_CONTEXT_ID, "test-id");
        assertThat(dbAtt).isNotNull()
                .extracting(AttestationDefinition::getConfiguration)
                .satisfies(config -> assertThat(config).hasSize(1).containsEntry("bar", "baz"));
    }

    @Test
    void update_whenNotExists_expectFailure() {
        var updatedAtt = createAttestationDefinition("test-id", "test-type", Map.of("bar", "baz"));
        assertThat(getStore().update(updatedAtt)).isFailed()
                .detail().contains("does not exist.");
    }

    @Test
    void deleteById() {
        var att = createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar"));
        getStore().create(att);

        assertThat(getStore().deleteById(PARTICIPANT_CONTEXT_ID, "test-id")).isSucceeded();
        assertThat(getStore().query(QuerySpec.none())).isSucceeded().satisfies(list -> assertThat(list).isEmpty());
    }

    @Test
    void deleteById_whenOwnedByOtherParticipantContext_shouldFail() {
        getStore().create(createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar")));

        assertThat(getStore().deleteById("other-participant", "test-id")).isFailed().detail().contains("does not exist.");
        assertThat(getStore().resolveDefinition(PARTICIPANT_CONTEXT_ID, "test-id")).isNotNull();
    }

    @Test
    void deleteById_whenNotExists() {
        assertThat(getStore().deleteById(PARTICIPANT_CONTEXT_ID, "test-id")).isFailed().detail().contains("does not exist.");
    }

    @Test
    void query_byId() {
        var att = createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar"));
        getStore().create(att);

        var query = QuerySpec.Builder.newInstance().filter(new Criterion("id", "=", "test-id")).build();

        assertThat(getStore().query(query)).isSucceeded()
                .satisfies(list -> assertThat(list)
                        .hasSize(1)
                        .usingRecursiveFieldByFieldElementComparator()
                        .containsExactly(att));
    }

    @Test
    void query_byParticipantContextId() {
        var att = createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar"));
        getStore().create(att);

        var query = QuerySpec.Builder.newInstance().filter(new Criterion("participantContextId", "=", att.getParticipantContextId())).build();

        assertThat(getStore().query(query)).isSucceeded()
                .satisfies(list -> assertThat(list)
                        .hasSize(1)
                        .usingRecursiveFieldByFieldElementComparator()
                        .containsExactly(att));
    }

    @Test
    void query_byType() {
        var att = createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar"));
        getStore().create(att);

        var query = QuerySpec.Builder.newInstance().filter(new Criterion("attestationType", "=", "test-type")).build();

        assertThat(getStore().query(query)).isSucceeded()
                .satisfies(list -> assertThat(list)
                        .hasSize(1)
                        .usingRecursiveFieldByFieldElementComparator()
                        .containsExactly(att));
    }

    @Test
    void query_byConfiguration() {
        var att = createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar"));
        getStore().create(att);

        var query = QuerySpec.Builder.newInstance().filter(new Criterion("configuration.foo", "=", "bar")).build();

        assertThat(getStore().query(query)).isSucceeded()
                .satisfies(list -> assertThat(list)
                        .hasSize(1)
                        .usingRecursiveFieldByFieldElementComparator()
                        .containsExactly(att));
    }

    @Test
    void query_byConfiguration_whenInvalidField_expectFailure() {
        var att = createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar"));
        getStore().create(att);

        var query = QuerySpec.Builder.newInstance().filter(new Criterion("configuration.notexist", "=", "notexist")).build();

        assertThat(getStore().query(query)).isSucceeded()
                .satisfies(list -> assertThat(list).isEmpty());
    }

    @Test
    void query_byPrivateProperties() {
        var att = createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar"), Map.of("key1", "value1"));
        getStore().create(att);

        var query = QuerySpec.Builder.newInstance().filter(new Criterion("privateProperties.key1", "=", "value1")).build();

        assertThat(getStore().query(query)).isSucceeded()
                .satisfies(list -> assertThat(list)
                        .hasSize(1)
                        .usingRecursiveFieldByFieldElementComparator()
                        .containsExactly(att));
    }

    @Test
    void query_byPrivateProperties_whenInvalidField_expectFailure() {
        var att = createAttestationDefinition("test-id", "test-type", Map.of("foo", "bar"), Map.of("key1", "value1"));
        getStore().create(att);

        var query = QuerySpec.Builder.newInstance().filter(new Criterion("privateProperties.notexist", "=", "notexist")).build();

        assertThat(getStore().query(query)).isSucceeded()
                .satisfies(list -> assertThat(list).isEmpty());
    }

    private AttestationDefinition createAttestationDefinition(String id, String type, Map<String, Object> configuration) {
        return createAttestationDefinition(id, type, configuration, Map.of());
    }

    private AttestationDefinition createAttestationDefinition(String id, String type, Map<String, Object> configuration, Map<String, Object> privateProperties) {
        return AttestationDefinition.Builder.newInstance()
                .id(id)
                .attestationType(type)
                .configuration(configuration)
                .privateProperties(privateProperties)
                .participantContextId(PARTICIPANT_CONTEXT_ID)
                .build();
    }

    protected abstract AttestationDefinitionStore getStore();
}
