/*
 *  Copyright (c) 2023 Bayerische Motoren Werke Aktiengesellschaft (BMW AG)
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Bayerische Motoren Werke Aktiengesellschaft (BMW AG) - initial API and implementation
 *
 */

package org.eclipse.edc.identityservice.api.validation;


import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import org.eclipse.edc.iam.decentralizedclaims.spi.DcpConstants;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.presentationdefinition.Constraints;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.presentationdefinition.Field;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.presentationdefinition.InputDescriptor;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.presentationdefinition.PresentationDefinition;
import org.eclipse.edc.identityhub.api.validation.PresentationQueryValidator;
import org.eclipse.edc.jsonld.TitaniumJsonLd;
import org.eclipse.edc.jsonld.spi.JsonLd;
import org.eclipse.edc.jsonld.spi.JsonLdKeywords;
import org.eclipse.edc.jsonld.spi.JsonLdNamespace;
import org.eclipse.edc.jsonld.util.JacksonJsonLd;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.ArgumentsProvider;
import org.junit.jupiter.params.provider.ArgumentsSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.support.ParameterDeclarations;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static jakarta.json.Json.createArrayBuilder;
import static jakarta.json.Json.createObjectBuilder;
import static org.eclipse.edc.iam.decentralizedclaims.spi.model.PresentationQueryMessage.PRESENTATION_QUERY_MESSAGE_DEFINITION_TERM;
import static org.eclipse.edc.iam.decentralizedclaims.spi.model.PresentationQueryMessage.PRESENTATION_QUERY_MESSAGE_SCOPE_TERM;
import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.mockito.Mockito.mock;

class PresentationQueryValidatorTest {
    public static final ObjectMapper MAPPER = JacksonJsonLd.createObjectMapper();
    private final JsonLd jsonLd = new TitaniumJsonLd(mock());
    private final JsonLdNamespace namespace = DcpConstants.DSPACE_DCP_NAMESPACE_V_1_0;
    private final PresentationQueryValidator validator = new PresentationQueryValidator(namespace, 3);

    @Test
    void validate_withScope_success() {
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_DEFINITION_TERM), createScopeArray())
                .build();

        assertThat(validator.validate(jo)).isSucceeded();
    }

    @Test
    void validate_withEmptyScopeArray_fails() {
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createArrayBuilder().build())
                .build();

        assertThat(validator.validate(jo)).isFailed().detail().contains("Must contain either a non-null, non-empty 'scopes' property or a non-empty 'presentationDefinition' property.");
    }

    @Test
    void validate_withPresentationDefinition_success() throws JacksonException {
        var presDef = PresentationDefinition.Builder.newInstance()
                .id(UUID.randomUUID().toString())
                .inputDescriptors(List.of(InputDescriptor.Builder.newInstance().id(UUID.randomUUID().toString()).constraints(new Constraints(List.of(Field.Builder.newInstance().build()))).build()))
                .build();
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_DEFINITION_TERM), createPresentationDefArray(presDef))
                .build();

        assertThat(validator.validate(jo)).isSucceeded();
    }

    @Test
    void validate_withNone_fails() {
        var jo = createObjectBuilder().build();
        assertThat(validator.validate(jo)).isFailed().detail().contains("Must contain either a non-null, non-empty 'scopes' property or a non-empty 'presentationDefinition' property.");
    }

    @Test
    void validate_withBoth_fails() throws JacksonException {
        var presDef = PresentationDefinition.Builder.newInstance()
                .id(UUID.randomUUID().toString())
                .inputDescriptors(List.of(InputDescriptor.Builder.newInstance().id(UUID.randomUUID().toString()).constraints(new Constraints(List.of(Field.Builder.newInstance().build()))).build()))
                .build();
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createScopeArray())
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_DEFINITION_TERM), createPresentationDefArray(presDef))
                .build();

        assertThat(validator.validate(jo)).isFailed().detail().contains("Must contain either a non-null, non-empty 'scopes' property or a non-empty 'presentationDefinition' property, not both.");
    }

    @Test
    void validate_withMaxScopes_success() {
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createScopeArray("scope1", "scope2", "scope3"))
                .build();

        assertThat(validator.validate(jo)).isSucceeded();
    }

    @Test
    void validate_withTooManyScopes_fails() {
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createScopeArray("scope1", "scope2", "scope3", "scope4"))
                .build();

        assertThat(validator.validate(jo)).isFailed().detail().contains("Must not contain more than 3 scopes, but contained 4.");
    }

    @Test
    void validate_withTooManySpaceSeparatedScopes_fails() {
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createScopeArray("scope1 scope2", "scope3 scope4"))
                .build();

        assertThat(validator.validate(jo)).isFailed().detail().contains("Must not contain more than 3 scopes, but contained 4.");
    }

    @ParameterizedTest
    @ArgumentsSource(InvalidScopeValues.class)
    void validate_withInvalidScope_fails(JsonValue invalidScope) {
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createArrayBuilder().add(invalidScope))
                .build();

        assertThat(validator.validate(jo)).isFailed().detail().contains("Scope at index 0 is not a string, or is blank.");
    }

    @ParameterizedTest
    @ArgumentsSource(InvalidScopeValues.class)
    void validate_withInvalidScopeAfterValidScope_fails(JsonValue invalidScope) {
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createArrayBuilder()
                        .add(createObjectBuilder().add(JsonLdKeywords.VALUE, "scope1"))
                        .add(invalidScope))
                .build();

        assertThat(validator.validate(jo)).isFailed().detail().contains("Scope at index 1 is not a string, or is blank.");
    }

    @Test
    void validate_withValidScopeAfterInvalidScope_fails() {
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createArrayBuilder()
                        .add(createObjectBuilder().add(JsonLdKeywords.ID, "urn:x"))
                        .add(createObjectBuilder().add(JsonLdKeywords.VALUE, "scope1")))
                .build();

        assertThat(validator.validate(jo)).isFailed().detail().contains("Scope at index 0 is not a string, or is blank.");
    }

    @Test
    void validate_withNonStringScopeAndPresentationDefinition_fails() throws JacksonException {
        var presDef = PresentationDefinition.Builder.newInstance()
                .id(UUID.randomUUID().toString())
                .inputDescriptors(List.of(InputDescriptor.Builder.newInstance().id(UUID.randomUUID().toString()).constraints(new Constraints(List.of(Field.Builder.newInstance().build()))).build()))
                .build();
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createArrayBuilder().add(createObjectBuilder().add(JsonLdKeywords.ID, "urn:x")))
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_DEFINITION_TERM), createPresentationDefArray(presDef))
                .build();

        assertThat(validator.validate(jo)).isFailed().detail().contains("not both.");
    }

    @Test
    void validate_withScopeOfNullValue_fails() {
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createArrayBuilder().add(createObjectBuilder().add(JsonLdKeywords.VALUE, JsonValue.NULL)))
                .build();

        assertThat(validator.validate(jo)).isFailed().detail().contains("Must contain either a non-null, non-empty 'scopes' property or a non-empty 'presentationDefinition' property.");
    }

    @ParameterizedTest
    @ValueSource(strings = { " scope1", "scope1 ", "scope1  scope2", " scope1 scope2 " })
    void validate_withEmptySpaceSeparatedPart_fails(String scope) {
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createScopeArray("scope0", scope))
                .build();

        assertThat(validator.validate(jo)).isFailed().detail().contains("Scope at index 1 has an empty space-separated part.");
    }

    @ParameterizedTest
    @ValueSource(strings = { "scope1", "scope1 scope2", "scope1\tscope2" })
    void validate_withoutEmptySpaceSeparatedPart_success(String scope) {
        var jo = createObjectBuilder()
                .add(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM), createScopeArray(scope))
                .build();

        assertThat(validator.validate(jo)).isSucceeded();
    }

    private JsonArray createScopeArray(String... scopes) {
        var array = createArrayBuilder();
        for (var scope : scopes) {
            array.add(createObjectBuilder().add(JsonLdKeywords.VALUE, scope));
        }
        return array.build();
    }

    private JsonArray createScopeArray() {
        return createArrayBuilder()
                .add(createObjectBuilder().add(JsonLdKeywords.VALUE, "scope1"))
                .add(createObjectBuilder().add(JsonLdKeywords.VALUE, "scope2"))
                .build();
    }

    private JsonArray createPresentationDefArray(PresentationDefinition presDef) throws JacksonException {
        var val = MAPPER.writeValueAsString(presDef);
        return createArrayBuilder()
                .add(createObjectBuilder()
                        .add(JsonLdKeywords.TYPE, JsonLdKeywords.JSON)
                        .add(JsonLdKeywords.VALUE, MAPPER.readValue(val, JsonObject.class))
                        .build())
                .build();
    }

    private static class InvalidScopeValues implements ArgumentsProvider {
        @Override
        public Stream<? extends Arguments> provideArguments(ParameterDeclarations parameters, ExtensionContext context) {
            return Stream.of(
                    createObjectBuilder().add(JsonLdKeywords.VALUE, ""),
                    createObjectBuilder().add(JsonLdKeywords.VALUE, " "),
                    createObjectBuilder().add(JsonLdKeywords.VALUE, "   "),
                    createObjectBuilder().add(JsonLdKeywords.VALUE, "\t\n"),
                    createObjectBuilder().add(JsonLdKeywords.VALUE, 1),
                    createObjectBuilder().add(JsonLdKeywords.VALUE, true),
                    createObjectBuilder().add(JsonLdKeywords.VALUE, createObjectBuilder().add("foo", "bar")),
                    createObjectBuilder().add(JsonLdKeywords.ID, "urn:x"),
                    createObjectBuilder().add(JsonLdKeywords.TYPE, createArrayBuilder().add("urn:type")),
                    createObjectBuilder(),
                    Json.createValue("scope1")
            ).map(value -> value instanceof JsonObjectBuilder builder ? builder.build() : value).map(Arguments::of);
        }
    }
}
