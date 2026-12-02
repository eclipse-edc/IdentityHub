/*
 *  Copyright (c) 2023 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.api.validation;

import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.eclipse.edc.iam.decentralizedclaims.spi.model.PresentationQueryMessage;
import org.eclipse.edc.jsonld.spi.JsonLdKeywords;
import org.eclipse.edc.jsonld.spi.JsonLdNamespace;
import org.eclipse.edc.validator.spi.ValidationResult;
import org.eclipse.edc.validator.spi.Validator;

import static org.eclipse.edc.iam.decentralizedclaims.spi.model.PresentationQueryMessage.PRESENTATION_QUERY_MESSAGE_DEFINITION_TERM;
import static org.eclipse.edc.iam.decentralizedclaims.spi.model.PresentationQueryMessage.PRESENTATION_QUERY_MESSAGE_SCOPE_TERM;
import static org.eclipse.edc.validator.spi.ValidationResult.failure;
import static org.eclipse.edc.validator.spi.ValidationResult.success;
import static org.eclipse.edc.validator.spi.Violation.violation;

/**
 * Validates, that a JsonObject representing a {@link PresentationQueryMessage} contains <em>either</em> a {@code scope} property,
 * <em>or</em> a {@code presentationDefinition} query, and no more than a maximum number of scopes. Like the
 * {@code PresentationQueryMessage} transformer, it counts each space-separated part of a scope string as one scope.
 */
public class PresentationQueryValidator implements Validator<JsonObject> {

    private final JsonLdNamespace namespace;
    private final int maxScopes;

    public PresentationQueryValidator(JsonLdNamespace namespace, int maxScopes) {
        this.namespace = namespace;
        this.maxScopes = maxScopes;
    }

    @Override
    public ValidationResult validate(JsonObject input) {
        if (input == null) {
            return failure(violation("Presentation query was null", "."));
        }
        var scope = input.get(namespace.toIri(PRESENTATION_QUERY_MESSAGE_SCOPE_TERM));

        var presentationDef = input.get(namespace.toIri(PRESENTATION_QUERY_MESSAGE_DEFINITION_TERM));

        if (isNullObject(scope) && isNullObject(presentationDef)) {
            return failure(violation("Must contain either a non-null, non-empty 'scopes' property or a non-empty 'presentationDefinition' property.", null));
        }

        if (!isNullObject(scope) && !isNullObject(presentationDef)) {
            return failure(violation("Must contain either a non-null, non-empty 'scopes' property or a non-empty 'presentationDefinition' property, not both.", null));
        }

        var scopeCount = countScopes(scope);
        if (scopeCount > maxScopes) {
            return failure(violation("Must not contain more than %d scopes, but contained %d.".formatted(maxScopes, scopeCount), PRESENTATION_QUERY_MESSAGE_SCOPE_TERM));
        }

        return success();
    }

    private long countScopes(JsonValue scope) {
        if (!(scope instanceof JsonArray scopes)) {
            return 0;
        }
        return scopes.stream()
                .filter(entry -> entry instanceof JsonObject)
                .map(entry -> entry.asJsonObject().get(JsonLdKeywords.VALUE))
                .filter(value -> value instanceof JsonString)
                .mapToLong(value -> ((JsonString) value).getString().split(" ").length)
                .sum();
    }

    /**
     * Checks if the given JsonValue object is the Null-Object. Due to JSON-LD expansion, a {@code "presentation_query": null}
     * would get expanded to an array, thus a simple equals-null check is not sufficient.
     *
     * @param value the JsonValue to check
     * @return true if the JsonValue object is either null, or its value type is NULL, false otherwise
     */
    private boolean isNullObject(JsonValue value) {
        if (value instanceof JsonArray jsonArray) {
            if (jsonArray.isEmpty()) {
                return true;
            }
            value = jsonArray.get(0).asJsonObject().get(JsonLdKeywords.VALUE);

            if (value.getValueType() == JsonValue.ValueType.NULL) {
                return true;
            }
            return isNullObject(value);
        }
        return value == null || (value instanceof JsonObject jsonObject && jsonObject.isEmpty());
    }
}
