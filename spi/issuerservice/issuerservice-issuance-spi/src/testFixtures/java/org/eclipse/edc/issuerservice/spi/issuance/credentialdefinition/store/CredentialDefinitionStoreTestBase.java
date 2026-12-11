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
 *       Metaform Systems Inc. - multiple DCP profiles per issuer, filter JSON arrays with EXISTS sub queries
 *
 */

package org.eclipse.edc.issuerservice.spi.issuance.credentialdefinition.store;

import org.eclipse.edc.issuerservice.spi.issuance.model.CredentialDefinition;
import org.eclipse.edc.issuerservice.spi.issuance.model.MappingDefinition;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.query.SortOrder;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static java.util.stream.IntStream.range;
import static org.assertj.core.api.Assertions.assertThat;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;

public abstract class CredentialDefinitionStoreTestBase {
    protected static final String PARTICIPANT_CONTEXT_ID = "test-participant";

    @Test
    void create() {
        var credentialDefinition = createCredentialDefinition();
        var result = getStore().create(credentialDefinition);
        assertThat(result).isSucceeded();
        var query = getStore().query(QuerySpec.none());
        assertThat(query).isSucceeded();
        assertThat(query.getContent()).usingRecursiveFieldByFieldElementComparator().containsExactly(credentialDefinition);
    }

    @Test
    void create_withAdditionalContext() {
        var credentialDefinition = createCredentialDefinitionBuilder(UUID.randomUUID().toString(), "Membership")
                .additionalContext(List.of("https://example.com/context1", "https://example.com/context2"))
                .build();
        var result = getStore().create(credentialDefinition);
        assertThat(result).isSucceeded();
        var query = getStore().query(QuerySpec.none());
        assertThat(query).isSucceeded();
        assertThat(query.getContent()).usingRecursiveFieldByFieldElementComparator().containsExactly(credentialDefinition);
    }

    @Test
    void create_whenExists_shouldReturnFailure() {
        var credentialDefinition = createCredentialDefinition();
        var result = getStore().create(credentialDefinition);
        assertThat(result).isSucceeded();
        var result2 = getStore().create(credentialDefinition);

        assertThat(result2).isFailed().detail().contains("already exists");
    }

    @Test
    void create_whenIdExistsInOtherParticipantContext_shouldSucceed() {
        var definition = createCredentialDefinition();
        getStore().create(definition);
        var other = createCredentialDefinitionBuilder(definition.getId(), "OtherType").participantContextId("other-participant").build();

        assertThat(getStore().create(other)).isSucceeded();
        assertThat(getStore().findById(PARTICIPANT_CONTEXT_ID, definition.getId())).isSucceeded()
                .extracting(CredentialDefinition::getCredentialType).isEqualTo(definition.getCredentialType());
        assertThat(getStore().findById("other-participant", definition.getId())).isSucceeded()
                .extracting(CredentialDefinition::getCredentialType).isEqualTo("OtherType");
    }

    @Test
    void update_whenParticipantContextChanges_shouldReturnNotFound() {
        var definition = createCredentialDefinition();
        getStore().create(definition);
        var moved = createCredentialDefinitionBuilder(definition.getId(), "OtherType").participantContextId("other-participant").build();

        assertThat(getStore().update(moved)).isFailed().detail().contains("does not exist.");
        assertThat(getStore().findById(PARTICIPANT_CONTEXT_ID, definition.getId())).isSucceeded()
                .extracting(CredentialDefinition::getCredentialType).isEqualTo(definition.getCredentialType());
    }

    @Test
    void update() {
        var credentialDefinition = createCredentialDefinition();
        var result = getStore().create(credentialDefinition);
        assertThat(result).isSucceeded();

        var updated = createCredentialDefinition(credentialDefinition.getId(), credentialDefinition.getCredentialType());
        var updateRes = getStore().update(updated);
        assertThat(updateRes).isSucceeded();
    }

    @Test
    void update_whenNotExists() {
        var credentialDefinition = createCredentialDefinition();

        var updateRes = getStore().update(credentialDefinition);
        assertThat(updateRes).isFailed().detail().contains("ID '%s' does not exist.".formatted(credentialDefinition.getId()));
    }

    @Test
    void update_whenChangingType() {
        var credentialDefinition = createCredentialDefinition();
        var result = getStore().create(credentialDefinition);
        assertThat(result).isSucceeded();

        credentialDefinition = createCredentialDefinition(credentialDefinition.getId(), "Membership1");

        var updateRes = getStore().update(credentialDefinition);
        assertThat(updateRes).isSucceeded();
    }

    @Test
    void delete() {
        var context = createCredentialDefinition();
        getStore().create(context);

        var deleteRes = getStore().deleteById(context.getParticipantContextId(), context.getId());
        assertThat(deleteRes).isSucceeded();
    }

    @Test
    void delete_whenNotExists() {
        assertThat(getStore().deleteById(PARTICIPANT_CONTEXT_ID, "not-exist")).isFailed()
                .detail().contains("does not exist.");
    }

    @Test
    void delete_whenOwnedByOtherParticipantContext_shouldFail() {
        var definition = createCredentialDefinition();
        getStore().create(definition);

        assertThat(getStore().deleteById("other-participant", definition.getId())).isFailed()
                .detail().contains("does not exist.");
        assertThat(getStore().findById(PARTICIPANT_CONTEXT_ID, definition.getId())).isSucceeded();
    }

    @Test
    void findById_whenOwnedByOtherParticipantContext_shouldReturnNotFound() {
        var definition = createCredentialDefinition();
        getStore().create(definition);

        assertThat(getStore().findById("other-participant", definition.getId())).isFailed()
                .detail().contains("does not exist.");
    }

    protected abstract CredentialDefinitionStore getStore();

    protected CredentialDefinition.Builder createCredentialDefinitionBuilder(String id, String type) {
        return CredentialDefinition.Builder.newInstance()
                .id(id)
                .participantContextId(PARTICIPANT_CONTEXT_ID)
                .credentialType(type)
                .profile("vc11-sl2021/jwt")
                .jsonSchemaUrl("http://example.com/schema");
    }

    private CredentialDefinition createCredentialDefinition() {
        return createCredentialDefinition(UUID.randomUUID().toString(), "Membership");
    }

    private CredentialDefinition createCredentialDefinition(String id, String type) {
        return createCredentialDefinitionBuilder(id, type)
                .build();
    }

    @Nested
    class Query {
        @Test
        void byId() {
            range(0, 5)
                    .mapToObj(i -> createCredentialDefinition("id" + i, "Membership" + i))
                    .forEach(getStore()::create);

            var q = QuerySpec.Builder.newInstance()
                    .filter(new Criterion("credentialType", "=", "Membership4"))
                    .build();

            assertThat(getStore().query(q)).isSucceeded()
                    .satisfies(str -> assertThat(str).hasSize(1));
        }


        @Test
        void noQuerySpec() {
            var resources = range(0, 5)
                    .mapToObj(i -> createCredentialDefinition("id" + i, "Membership" + i))
                    .toList();

            resources.forEach(getStore()::create);

            var res = getStore().query(QuerySpec.none());
            assertThat(res).isSucceeded();
            assertThat(res.getContent())
                    .usingRecursiveFieldByFieldElementComparator()
                    .containsExactlyInAnyOrder(resources.toArray(new CredentialDefinition[0]));
        }

        @Test
        void whenNotFound() {
            var resources = range(0, 5)
                    .mapToObj(i -> createCredentialDefinition("id" + i, "Membership" + i))
                    .toList();

            resources.forEach(getStore()::create);

            var query = QuerySpec.Builder.newInstance()
                    .filter(new Criterion("credentialType", "=", "Membership99"))
                    .build();
            var res = getStore().query(query);
            assertThat(res).isSucceeded();
            assertThat(res.getContent()).isEmpty();
        }

        @Test
        void byInvalidField_shouldReturnEmptyList() {
            var resources = range(0, 5)
                    .mapToObj(i -> createCredentialDefinition("id" + i, "Membership" + i))
                    .toList();


            resources.forEach(getStore()::create);

            var query = QuerySpec.Builder.newInstance()
                    .filter(new Criterion("invalidField", "=", "test-value"))
                    .build();
            var res = getStore().query(query);
            assertThat(res).isSucceeded();
            assertThat(res.getContent()).isNotNull().isEmpty();
        }

        @Test
        void byAttestation() {
            var def1 = createCredentialDefinitionBuilder("id1", "Membership")
                    .attestations(Set.of("att1", "att2"))
                    .build();
            var def2 = createCredentialDefinitionBuilder("id2", "Iso9001Cert")
                    .participantContextId("other-participant")
                    .attestations(Set.of("att2", "att3"))
                    .build();

            var r = getStore().create(def1).compose(v -> getStore().create(def2));
            assertThat(r).isSucceeded();

            var query = QuerySpec.Builder.newInstance()
                    .filter(new Criterion("attestations", "contains", "att2"))
                    .build();

            var result = getStore().query(query);
            assertThat(result).isSucceeded();

            assertThat(result.getContent())
                    .hasSize(2)
                    .usingRecursiveFieldByFieldElementComparator()
                    .containsExactlyInAnyOrder(def1, def2);
        }

        @Test
        void byAdditionalContext() {
            var def1 = createCredentialDefinitionBuilder("id1", "Membership")
                    .additionalContext(List.of("https://example.com/context1", "https://example.com/context2"))
                    .build();
            var def2 = createCredentialDefinitionBuilder("id2", "Iso9001Cert")
                    .additionalContext(List.of("https://example.com/context2", "https://example.com/context3"))

                    .build();

            var r = getStore().create(def1).compose(v -> getStore().create(def2));
            assertThat(r).isSucceeded();

            var query = QuerySpec.Builder.newInstance()
                    .filter(new Criterion("additionalContext", "contains", "https://example.com/context1"))
                    .build();

            var result = getStore().query(query);
            assertThat(result).isSucceeded();

            assertThat(result.getContent())
                    .hasSize(1)
                    .usingRecursiveFieldByFieldElementComparator()
                    .containsExactlyInAnyOrder(def1);
        }

        @Test
        void byProfile() {
            var def1 = createCredentialDefinitionBuilder("id1", "Membership")
                    .build();
            var def2 = createCredentialDefinitionBuilder("id2", "Iso9001Cert")
                    .profile("vc20-bssl/jwt")
                    .build();

            var r = getStore().create(def1).compose(v -> getStore().create(def2));
            assertThat(r).isSucceeded();

            var query = QuerySpec.Builder.newInstance()
                    .filter(new Criterion("profile", "=", "vc20-bssl/jwt"))
                    .build();

            var result = getStore().query(query);
            assertThat(result).isSucceeded();

            assertThat(result.getContent())
                    .usingRecursiveFieldByFieldElementComparator()
                    .containsExactly(def2);
        }

        @Test
        void byParticipantContext() {
            var def1 = createCredentialDefinitionBuilder("id1", "Membership")
                    .attestations(Set.of("att1", "att2"))
                    .build();
            var def2 = createCredentialDefinitionBuilder("id2", "Iso9001Cert")
                    .participantContextId("other-participant")
                    .attestations(Set.of("att2", "att3"))
                    .build();

            var r = getStore().create(def1).compose(v -> getStore().create(def2));
            assertThat(r).isSucceeded();

            var query = QuerySpec.Builder.newInstance()
                    .filter(new Criterion("participantContextId", "=", def1.getParticipantContextId()))
                    .build();

            var result = getStore().query(query);
            assertThat(result).isSucceeded();

            assertThat(result.getContent())
                    .hasSize(1)
                    .usingRecursiveFieldByFieldElementComparator()
                    .containsExactlyInAnyOrder(def1);
        }


        @Test
        void byMappings() {
            var def1 = createCredentialDefinitionBuilder("id1", "Membership")
                    .mapping(new MappingDefinition("test-input", "test-output", true))
                    .attestations(Set.of("att1", "att2"))
                    .build();
            var def2 = createCredentialDefinitionBuilder("id2", "Iso9001Cert")
                    .mapping(new MappingDefinition("test-input", "another-test-output", true))
                    .attestations(Set.of("att2", "att3"))
                    .build();

            var r = getStore().create(def1).compose(v -> getStore().create(def2));
            assertThat(r).isSucceeded();

            var query = QuerySpec.Builder.newInstance()
                    .filter(new Criterion("mappings.input", "=", "test-input"))
                    .build();

            var result = getStore().query(query);
            assertThat(result).isSucceeded();

            assertThat(result.getContent())
                    .hasSize(2)
                    .usingRecursiveFieldByFieldElementComparator()
                    .containsExactlyInAnyOrder(def1, def2);
        }

        @Test
        void byMappings_severalMatchingElements_returnsEachDefinitionOnce() {
            range(0, 3).mapToObj(i -> createCredentialDefinitionBuilder("id" + i, "Membership" + i)
                            .mapping(new MappingDefinition("test-input", "test-output", true))
                            .mapping(new MappingDefinition("test-input", "another-test-output", true))
                            .build())
                    .forEach(definition -> assertThat(getStore().create(definition)).isSucceeded());

            var query = QuerySpec.Builder.newInstance()
                    .filter(new Criterion("mappings.input", "=", "test-input"))
                    .sortField("id")
                    .sortOrder(SortOrder.ASC)
                    .limit(2)
                    .offset(1)
                    .build();

            var result = getStore().query(query);
            assertThat(result).isSucceeded();

            assertThat(result.getContent())
                    .extracting(CredentialDefinition::getId)
                    .containsExactly("id1", "id2");
        }

        @Test
        void byPrivateProperties() {
            var def1 = createCredentialDefinitionBuilder("id1", "Membership")
                    .privateProperty("key1", "value1")
                    .build();
            var def2 = createCredentialDefinitionBuilder("id2", "Iso9001Cert")
                    .privateProperty("key1", "value2")
                    .build();

            var r = getStore().create(def1).compose(v -> getStore().create(def2));
            assertThat(r).isSucceeded();

            var query = QuerySpec.Builder.newInstance()
                    .filter(new Criterion("privateProperties.key1", "=", "value1"))
                    .build();

            var result = getStore().query(query);
            assertThat(result).isSucceeded();

            assertThat(result.getContent())
                    .hasSize(1)
                    .usingRecursiveFieldByFieldElementComparator()
                    .containsExactlyInAnyOrder(def1);
        }
    }

}
