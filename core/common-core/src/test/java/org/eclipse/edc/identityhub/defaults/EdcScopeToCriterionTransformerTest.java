/*
 *  Copyright (c) 2024 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.defaults;

import org.eclipse.edc.spi.query.Criterion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;

class EdcScopeToCriterionTransformerTest {
    private final DiscriminatorMappingRegistryImpl discriminatorMappingRegistry = new DiscriminatorMappingRegistryImpl();
    private final EdcScopeToCriterionTransformer transformer = new EdcScopeToCriterionTransformer(discriminatorMappingRegistry);

    @ParameterizedTest
    @ValueSource(strings = {
            "org.eclipse.dspace.dcp.vc.type:TestCredential:read",
            "org.eclipse.dspace.dcp.vc.type:TestCredential:*",
            "org.eclipse.dspace.dcp.vc.type:TestCredential:all",
            "org.eclipse.dspace.dcp.vc.type:foo:all",
            "org.eclipse.dspace.dcp.vc.type:https://example.com/contexts/v1#TestCredential:read",
            "org.eclipse.dspace.dcp.vc.type:https://example.com/contexts/v1/#TestCredential:read",
            "org.eclipse.dspace.dcp.vc.type:TestCredential",
            "org.eclipse.dspace.dcp.vc.type:https://example.com/contexts/v1#TestCredential",
            "org.eclipse.dspace.dcp.vc.type:#TestCredential",
    })
    void transform_validScope(String scope) {
        assertThat(transformer.transformScope(scope)).isSucceeded();
    }

    @Test
    void transform_typeOnly_shouldYieldTypeCriterion() {
        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.type:TestCredential:read")).isSucceeded()
                .satisfies(criteria -> assertThat(criteria).singleElement()
                        .satisfies(c -> {
                            assertThat(c.getOperandLeft()).isEqualTo(EdcScopeToCriterionTransformer.TYPE_OPERAND);
                            assertThat(c.getOperandRight()).isEqualTo("TestCredential");
                        }));
    }

    @Test
    void transform_contextAndType_shouldYieldContextAndTypeCriteria() {
        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.type:https://example.com/contexts/v1#TestCredential:read")).isSucceeded()
                .satisfies(criteria -> assertThat(criteria).extracting(Criterion::getOperandLeft, Criterion::getOperandRight)
                        .containsExactly(
                                tuple(EdcScopeToCriterionTransformer.CONTEXT_OPERAND, "https://example.com/contexts/v1"),
                                tuple(EdcScopeToCriterionTransformer.TYPE_OPERAND, "TestCredential")));
    }

    @Test
    void transform_emptyContext_shouldYieldTypeCriterionOnly() {
        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.type:#TestCredential:read")).isSucceeded()
                .satisfies(criteria -> assertThat(criteria).singleElement()
                        .satisfies(c -> {
                            assertThat(c.getOperandLeft()).isEqualTo(EdcScopeToCriterionTransformer.TYPE_OPERAND);
                            assertThat(c.getOperandRight()).isEqualTo("TestCredential");
                        }));
    }

    // the operation is optional: a scope without one selects the same credentials as the forms that name one
    @ParameterizedTest
    @ValueSource(strings = {
            "TestCredential",
            "https://example.com/contexts/v1#TestCredential",
            "#TestCredential",
            "SomeFancyCredential",
    })
    void transform_withoutOperation_shouldYieldSameCriteriaAsWithOperation(String discriminator) {
        discriminatorMappingRegistry.addMapping("SomeFancyCredential", "https://example.com/contexts/v1#TestCredential");
        var scope = "org.eclipse.dspace.dcp.vc.type:" + discriminator;

        var criteria = transformer.transformScope(scope);

        assertThat(criteria).isSucceeded();
        assertThat(List.of(scope + ":read", scope + ":*", scope + ":all"))
                .allSatisfy(withOperation -> assertThat(transformer.transformScope(withOperation)).isSucceeded()
                        .satisfies(c -> assertThat(c).usingRecursiveComparison().isEqualTo(criteria.getContent())));
    }

    // only a last segment that is an operation is taken as one, so these are credential types
    @ParameterizedTest
    @ValueSource(strings = { "read", "all", "*" })
    void transform_withoutOperation_typeNamedLikeOperation(String type) {
        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.type:" + type)).isSucceeded()
                .satisfies(criteria -> assertThat(criteria).extracting(Criterion::getOperandLeft, Criterion::getOperandRight)
                        .containsExactly(tuple(EdcScopeToCriterionTransformer.TYPE_OPERAND, type)));
        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.type:%s:read".formatted(type))).isSucceeded()
                .satisfies(criteria -> assertThat(criteria).extracting(Criterion::getOperandRight).containsExactly(type));
    }

    // without an allowed operation at the end, the last segment of a type with a separator could be an operation
    @ParameterizedTest
    @ValueSource(strings = {
            "org.eclipse.dspace.dcp.vc.type:TestCredential:write", // unrecognized operation
            "org.eclipse.dspace.dcp.vc.type:TestCredential:", // incomplete expression
            "org.eclipse.dspace.dcp.vc.type:TestCredential:READ", //case is wrong
            "org.eclipse.dspace.dcp.vc.type:TestCredential:read:write", // too many operations
            "org.eclipse.dspace.dcp.vc.type:https://example.com/contexts/v1#TestCredential:write", // unrecognized operation
            "org.eclipse.dspace.dcp.vc.type:https://example.com/types/TestCredential", // type must be a fragment after '#'
            "org.eclipse.dspace.dcp.vc.type:ex:TestCredential", // TestCredential would be interpreted as operation
    })
    void transform_withoutOperation_typeWithSeparator_shouldFail(String scope) {
        assertThat(transformer.transformScope(scope)).isFailed()
                .detail().contains("Invalid scope operation");
        assertThat(transformer.transformScope("participant1", scope)).isFailed()
                .detail().contains("Invalid scope operation");
    }

    // a credential type with a separator stays usable, as long as the scope names the operation
    @ParameterizedTest
    @CsvSource({
            "org.eclipse.dspace.dcp.vc.type:ex:TestCredential:read, ex:TestCredential",
            "org.eclipse.dspace.dcp.vc.type:https://example.com/types/TestCredential:*, https://example.com/types/TestCredential",
            "org.eclipse.dspace.dcp.vc.type:TestCredential:write:all, TestCredential:write",
    })
    void transform_withOperation_typeWithSeparator(String scope, String type) {
        assertThat(transformer.transformScope(scope)).isSucceeded()
                .satisfies(criteria -> assertThat(criteria).extracting(Criterion::getOperandLeft, Criterion::getOperandRight)
                        .containsExactly(tuple(EdcScopeToCriterionTransformer.TYPE_OPERAND, type)));
    }

    // the check applies to the scope, a mapped discriminator is configuration and taken as it is
    @Test
    void transform_withAlias_mappedToTypeWithSeparator() {
        discriminatorMappingRegistry.addMapping("SomeFancyCredential", "https://example.com/types/TestCredential");

        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.type:SomeFancyCredential")).isSucceeded()
                .satisfies(criteria -> assertThat(criteria).extracting(Criterion::getOperandRight)
                        .containsExactly("https://example.com/types/TestCredential"));
    }

    @Test
    void transform_withoutOperation_withoutType_shouldFail() {
        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.type:")).isFailed()
                .detail().contains("no credential type given");
        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.type:https://example.com/contexts/v1#")).isFailed()
                .detail().contains("no credential type given");
    }

    // a scope without a type would select every credential, or every credential with the given context
    @ParameterizedTest
    @ValueSource(strings = {
            "org.eclipse.dspace.dcp.vc.type::read",
            "org.eclipse.dspace.dcp.vc.type::*",
            "org.eclipse.dspace.dcp.vc.type::all",
            "org.eclipse.dspace.dcp.vc.type: :read",
            "org.eclipse.dspace.dcp.vc.type:#:read",
            "org.eclipse.dspace.dcp.vc.type:##:read",
            "org.eclipse.dspace.dcp.vc.type:# :read",
            "org.eclipse.dspace.dcp.vc.type:https://www.w3.org/2018/credentials/v1#:read",
            "org.eclipse.dspace.dcp.vc.type:https://www.w3.org/2018/credentials/v1#:*",
            "org.eclipse.dspace.dcp.vc.type:https://www.w3.org/2018/credentials/v1# :read",
            "org.eclipse.dspace.dcp.vc.type:https://example.com/contexts/v1#TestCredential#:read",
    })
    void transform_withoutType_shouldFail(String scope) {
        assertThat(transformer.transformScope(scope)).isFailed()
                .detail().contains("no credential type given");
        assertThat(transformer.transformScope("participant1", scope)).isFailed()
                .detail().contains("no credential type given");
    }

    @Test
    void transform_withAlias_mappedToDiscriminatorWithoutType_shouldFail() {
        discriminatorMappingRegistry.addMapping("SomeFancyCredential", "https://example.com/contexts/v1#");

        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.type:SomeFancyCredential:read")).isFailed()
                .detail().contains("no credential type given");
    }

    @Test
    void transform_withParticipantAlias_mappedToDiscriminatorWithoutType_shouldFail() {
        discriminatorMappingRegistry.addMapping("participant1", "SomeFancyCredential", "#");

        assertThat(transformer.transformScope("participant1", "org.eclipse.dspace.dcp.vc.type:SomeFancyCredential:read")).isFailed()
                .detail().contains("no credential type given");
    }

    @Test
    void transform_withAlias() {
        discriminatorMappingRegistry.addMapping("SomeFancyCredential", "https://example.com/contexts/v1#TestCredential");
        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.type:SomeFancyCredential:read")).isSucceeded()
                .satisfies(criteria -> {
                    assertThat(criteria).hasSize(2);
                    assertThat(criteria).anyMatch(c -> c.getOperandRight().equals("https://example.com/contexts/v1"));
                    assertThat(criteria).anyMatch(c -> c.getOperandRight().equals("TestCredential"));
                });
    }

    @Test
    void transform_withParticipantAlias() {
        discriminatorMappingRegistry.addMapping("participant1", "SomeFancyCredential", "https://example.com/contexts/v1#TestCredential");

        assertThat(transformer.transformScope("participant1", "org.eclipse.dspace.dcp.vc.type:SomeFancyCredential:read")).isSucceeded()
                .satisfies(criteria -> {
                    assertThat(criteria).hasSize(2);
                    assertThat(criteria).anyMatch(c -> c.getOperandRight().equals("https://example.com/contexts/v1"));
                    assertThat(criteria).anyMatch(c -> c.getOperandRight().equals("TestCredential"));
                });
    }

    @Test
    void transform_withParticipantAlias_ofOtherParticipant_shouldNotApply() {
        discriminatorMappingRegistry.addMapping("participant1", "SomeFancyCredential", "https://example.com/contexts/v1#TestCredential");

        assertThat(transformer.transformScope("participant2", "org.eclipse.dspace.dcp.vc.type:SomeFancyCredential:read")).isSucceeded()
                .satisfies(criteria -> assertThat(criteria).singleElement()
                        .satisfies(c -> assertThat(c.getOperandRight()).isEqualTo("SomeFancyCredential")));
    }

    @Test
    void transform_withParticipantAlias_shouldTakePrecedenceOverRuntimeAlias() {
        discriminatorMappingRegistry.addMapping("SomeFancyCredential", "https://example.com/contexts/v1#TestCredential");
        discriminatorMappingRegistry.addMapping("participant1", "SomeFancyCredential", "https://other.com/contexts/v2#OtherCredential");

        assertThat(transformer.transformScope("participant1", "org.eclipse.dspace.dcp.vc.type:SomeFancyCredential:read")).isSucceeded()
                .satisfies(criteria -> {
                    assertThat(criteria).anyMatch(c -> c.getOperandRight().equals("https://other.com/contexts/v2"));
                    assertThat(criteria).anyMatch(c -> c.getOperandRight().equals("OtherCredential"));
                });
        assertThat(transformer.transformScope("participant2", "org.eclipse.dspace.dcp.vc.type:SomeFancyCredential:read")).isSucceeded()
                .satisfies(criteria -> assertThat(criteria).anyMatch(c -> c.getOperandRight().equals("TestCredential")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "invalidAlias:TestCredential:read",
            "org.eclipse.dspace.dcp.vc.type:TestCredential:write",
            "org.eclipse.dspace.dcp.vc.type:TestCredential:foo",
            "org.eclipse.edc::foo",
            "org.eclipse.edc:foo",
            "org.eclipse.edc:https://example.com/contexts/v1#:foo",
    })
    void transform_invalidScope(String scope) {
        assertThat(transformer.transformScope(scope)).isFailed();
    }

    // CS-PRES-11: the org.eclipse.dspace.dcp.vc.id alias MUST be supported and selects one credential by its id
    @Test
    @DisplayName("CS-PRES-11: the vc.id alias resolves to an equality criterion on the credential id")
    void transform_idAlias() {
        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.id:8247b87d-8d72-47e1-8128-9ce47e3d829d"))
                .isSucceeded()
                .satisfies(criteria -> {
                    assertThat(criteria).hasSize(1);
                    assertThat(criteria.get(0).getOperandLeft()).isEqualTo("verifiableCredential.credential.id");
                    assertThat(criteria.get(0).getOperator()).isEqualTo("=");
                    assertThat(criteria.get(0).getOperandRight()).isEqualTo("8247b87d-8d72-47e1-8128-9ce47e3d829d");
                });
    }

    // the alias carries no operation part, so everything after the first separator belongs to the id
    @Test
    @DisplayName("CS-PRES-11: an id containing separators is not truncated")
    void transform_idAlias_idWithSeparators() {
        assertThat(transformer.transformScope("org.eclipse.dspace.dcp.vc.id:urn:uuid:8247b87d-8d72-47e1-8128-9ce47e3d829d"))
                .isSucceeded()
                .satisfies(criteria -> assertThat(criteria.get(0).getOperandRight()).isEqualTo("urn:uuid:8247b87d-8d72-47e1-8128-9ce47e3d829d"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "org.eclipse.dspace.dcp.vc.id:",
            "org.eclipse.dspace.dcp.vc.id: ",
    })
    @DisplayName("CS-PRES-11: the vc.id alias without an id is rejected")
    void transform_idAlias_withoutId(String scope) {
        assertThat(transformer.transformScope(scope)).isFailed();
    }
}
