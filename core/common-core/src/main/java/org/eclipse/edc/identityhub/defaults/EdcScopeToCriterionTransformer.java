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

import org.eclipse.edc.identityhub.spi.transformation.DiscriminatorMappingRegistry;
import org.eclipse.edc.identityhub.spi.transformation.ScopeToCriterionTransformer;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.result.Result;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import static org.eclipse.edc.spi.result.Result.failure;
import static org.eclipse.edc.spi.result.Result.success;

/**
 * Implementation of the {@link ScopeToCriterionTransformer} interface that converts a scope string to a {@link Criterion} object.
 * This is a default/example implementation, that assumes scope strings adhere to the following format:
 * <pre>
 *  org.eclipse.dspace.dcp.vc.type:SomeCredential[:read|:all|:*]
 * </pre>
 * The operation is optional, a scope without one grants read access. It can only be left out if the credential type
 * contains no {@code :}.
 * This scope string will get translated into a {@link Criterion} like:
 * <pre>
 *     verifiableCredential.credential.types like SomeCredential
 * </pre>
 *
 * <em>This MUST be adapted to the needs and requirements of the dataspace!</em>
 * <em>Do NOT use this in production code!</em>
 */
public class EdcScopeToCriterionTransformer implements ScopeToCriterionTransformer {
    public static final String TYPE_OPERAND = "verifiableCredential.credential.type";
    // this has to include the "@" for Postgres queries to work because they operate on JSON
    public static final String CONTEXT_OPERAND = "verifiableCredential.credential.@context";
    public static final String ALIAS_LITERAL = "org.eclipse.dspace.dcp.vc.type";
    public static final String ID_OPERAND = "verifiableCredential.credential.id";
    public static final String ALIAS_LITERAL_ID = "org.eclipse.dspace.dcp.vc.id";
    public static final String EQUALS_OPERATOR = "=";
    public static final String CONTAINS_OPERATOR = "contains";
    private static final String SCOPE_SEPARATOR = ":";
    private final List<String> allowedOperations = List.of("read", "*", "all");

    private final DiscriminatorMappingRegistry discriminatorMappingRegistry;

    public EdcScopeToCriterionTransformer(DiscriminatorMappingRegistry discriminatorMappingRegistry) {
        this.discriminatorMappingRegistry = discriminatorMappingRegistry;
    }

    /**
     * Transforms the scope using only the runtime-wide discriminator mappings. Prefer {@link #transformScope(String, String)}
     * whenever the participant context is known, so that its own mappings are taken into account.
     */
    @Override
    public Result<List<Criterion>> transformScope(String scope) {
        return transformScope(scope, discriminatorMappingRegistry::getMapping);
    }

    @Override
    public Result<List<Criterion>> transformScope(String participantContextId, String scope) {
        return transformScope(scope, alias -> discriminatorMappingRegistry.getMapping(participantContextId, alias));
    }

    private Result<List<Criterion>> transformScope(String scope, UnaryOperator<String> discriminatorResolver) {
        if (scope == null) {
            return failure("Scope was null");
        }

        var idAliasPrefix = ALIAS_LITERAL_ID + SCOPE_SEPARATOR;
        if (scope.regionMatches(true, 0, idAliasPrefix, 0, idAliasPrefix.length())) {
            return convertIdAlias(scope.substring(idAliasPrefix.length()));
        }

        var discriminator = parseDiscriminator(scope);
        if (discriminator.failed()) {
            return failure("Scope string cannot be converted: %s".formatted(discriminator.getFailureDetail()));
        }

        // see if there's a mapping for the discriminator
        var mappedDiscriminator = discriminatorResolver.apply(discriminator.getContent());

        return convertDiscriminator(mappedDiscriminator);
    }

    /**
     * Extracts the discriminator of a type scope, which is everything after the alias, without a trailing operation.
     * The last segment is an operation only if it is one of the allowed ones. Without one, a credential type that
     * contains a separator is refused, because its last segment could just as well be an operation that is not allowed.
     */
    private Result<String> parseDiscriminator(String scope) {
        var firstSeparatorIndex = scope.indexOf(SCOPE_SEPARATOR);
        if (firstSeparatorIndex == -1) {
            return failure("Scope string has invalid format.");
        }

        var alias = scope.substring(0, firstSeparatorIndex);
        if (!ALIAS_LITERAL.equalsIgnoreCase(alias)) {
            return failure("Scope alias MUST be %s but was %s".formatted(ALIAS_LITERAL, alias));
        }

        var discriminator = scope.substring(firstSeparatorIndex + 1);
        var lastSeparatorIndex = discriminator.lastIndexOf(SCOPE_SEPARATOR);
        if (lastSeparatorIndex != -1 && allowedOperations.contains(discriminator.substring(lastSeparatorIndex + 1))) {
            return success(discriminator.substring(0, lastSeparatorIndex));
        }

        var type = discriminator.substring(discriminator.lastIndexOf("#") + 1);
        if (type.contains(SCOPE_SEPARATOR)) {
            return failure("Invalid scope operation in '%s': MUST be one of %s, and can only be left out if the credential type contains no '%s'"
                    .formatted(type, allowedOperations, SCOPE_SEPARATOR));
        }

        return success(discriminator);
    }

    /**
     * Converts the {@code org.eclipse.dspace.dcp.vc.id} alias, which grants read access to one credential by id. Unlike
     * the type alias it carries no operation part, and everything after the first separator is the id, so ids that
     * themselves contain separators (URNs, for instance) survive intact.
     */
    private Result<List<Criterion>> convertIdAlias(String credentialId) {
        if (credentialId.isBlank()) {
            return failure("Scope string cannot be converted: no credential ID given after the '%s' alias".formatted(ALIAS_LITERAL_ID));
        }
        return success(List.of(new Criterion(ID_OPERAND, EQUALS_OPERATOR, credentialId)));
    }

    private Result<List<Criterion>> convertDiscriminator(String discriminator) {
        if (discriminator == null) {
            return failure("discriminator was null");
        }

        var lastHashIndex = discriminator.lastIndexOf("#");
        var typePart = discriminator.substring(lastHashIndex + 1);
        if (typePart.isBlank()) {
            // a scope without a type would select every credential, or every credential of a context
            return failure("Scope string cannot be converted: no credential type given in discriminator '%s'".formatted(discriminator));
        }

        if (lastHashIndex == -1) {
            // No hash found, treat entire string as type
            var typeCriterion = new Criterion(TYPE_OPERAND, CONTAINS_OPERATOR, discriminator);
            return success(List.of(typeCriterion));
        }

        var list = new ArrayList<Criterion>();
        var contextPart = discriminator.substring(0, lastHashIndex);
        if (!contextPart.isEmpty()) {
            var contextCriterion = new Criterion(CONTEXT_OPERAND, CONTAINS_OPERATOR, contextPart);
            list.add(contextCriterion);
        }

        list.add(new Criterion(TYPE_OPERAND, CONTAINS_OPERATOR, typePart));

        return success(list);
    }
}
