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

package org.eclipse.edc.identityhub.core.services.query;

import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import org.eclipse.edc.iam.decentralizedclaims.spi.model.PresentationQueryMessage;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.RevocationServiceRegistry;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.spi.transformation.ScopeToCriterionTransformer;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialUsage;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VcStatus;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.resolution.CredentialQueryResolver;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.resolution.QueryResult;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.AbstractResult;
import org.eclipse.edc.spi.result.Result;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource.METADATA_SUPERSEDED_BY;
import static org.eclipse.edc.spi.result.Result.failure;
import static org.eclipse.edc.spi.result.Result.success;


/**
 * {@link CredentialQueryResolver} that converts scopes to query criteria with the {@link ScopeToCriterionTransformer}
 * and looks up the matching holder credentials in the {@link CredentialStore}. Returns the credentials that match the
 * requested scopes and are granted by the access token scopes, or all granted ones if no scopes are requested. A query
 * that requests scopes while the access token grants none is unauthorized. Credentials that are superseded, not yet
 * valid, expired, revoked or suspended are left out. Presentation definitions are not supported.
 */
public class CredentialQueryResolverImpl implements CredentialQueryResolver {

    private final CredentialStore credentialStore;
    private final ScopeToCriterionTransformer scopeTransformer;
    private final RevocationServiceRegistry revocationServiceRegistry;
    private final Monitor monitor;
    private final Clock clock;

    public CredentialQueryResolverImpl(CredentialStore credentialStore, ScopeToCriterionTransformer scopeTransformer, RevocationServiceRegistry revocationServiceRegistry, Monitor monitor, Clock clock) {
        this.credentialStore = credentialStore;
        this.scopeTransformer = scopeTransformer;
        this.revocationServiceRegistry = revocationServiceRegistry;
        this.monitor = monitor;
        this.clock = clock;
    }

    @Override
    @WithSpan(value = "presentation.credential-query", kind = SpanKind.INTERNAL)
    public QueryResult query(String participantContextId, PresentationQueryMessage query, List<String> accessTokenScopes) {
        if (query.getPresentationDefinition() != null) {
            throw new UnsupportedOperationException("Querying with a DIF Presentation Exchange definition is not yet supported.");
        }
        var requestedScopes = query.getScopes().stream().distinct().toList();
        // check that all access token scopes are valid
        var accessTokenScopesParseResult = parseScopes(participantContextId, accessTokenScopes);
        if (accessTokenScopesParseResult.failed()) {
            return QueryResult.invalidScope(accessTokenScopesParseResult.getFailureMessages());
        }
        var allowedScopes = accessTokenScopesParseResult.getContent();

        if (allowedScopes.isEmpty()) {
            // no scopes granted, no scopes requested, return empty list
            if (requestedScopes.isEmpty()) {
                return QueryResult.success(Stream.empty());
            }
            // no scopes granted, but some requested -> unauthorized! This is a shortcut to save some database communication
            var msg = "Permission was not granted on any credentials (empty access token scope list), but %d were requested.".formatted(requestedScopes.size());
            monitor.warning(msg);
            return QueryResult.unauthorized(msg);
        }

        // the client did not request any scopes, so we simply return all they have access to
        if (requestedScopes.isEmpty()) {
            var allowedCredentials = queryCredentials(allowedScopes.values(), participantContextId);
            if (allowedCredentials.failed()) {
                return QueryResult.storageFailure(allowedCredentials.getFailureMessages());
            }
            return QueryResult.success(validCredentials(allowedCredentials.getContent().stream()));
        }

        // requested scopes that are also access token scopes are granted as they are, only the others have to be
        // checked against the credentials the access token grants
        var grantedScopes = requestedScopes.stream().filter(allowedScopes::containsKey).toList();
        var otherScopes = requestedScopes.stream().filter(scope -> !allowedScopes.containsKey(scope)).toList();

        // check that all prover scopes are valid
        var otherScopesParseResult = parseScopes(participantContextId, otherScopes);
        if (otherScopesParseResult.failed()) {
            return QueryResult.invalidScope(otherScopesParseResult.getFailureMessages());
        }

        var grantedCredentialResult = queryCredentials(grantedScopes.stream().map(allowedScopes::get).toList(), participantContextId);
        if (grantedCredentialResult.failed()) {
            return QueryResult.storageFailure(grantedCredentialResult.getFailureMessages());
        }
        var credentials = new LinkedHashMap<String, VerifiableCredentialResource>();
        grantedCredentialResult.getContent().forEach(c -> credentials.put(c.getId(), c));

        if (!otherScopes.isEmpty()) {
            // the credentials of the access token scopes that were not requested are loaded only now, because they
            // are needed only to check the other requested scopes
            var remainingAllowedScopes = allowedScopes.entrySet().stream()
                    .filter(entry -> !grantedScopes.contains(entry.getKey()))
                    .map(Map.Entry::getValue)
                    .toList();
            var remainingAllowedResult = queryCredentials(remainingAllowedScopes, participantContextId);
            if (remainingAllowedResult.failed()) {
                return QueryResult.storageFailure(remainingAllowedResult.getFailureMessages());
            }
            var otherCredentialResult = queryCredentials(otherScopesParseResult.getContent().values(), participantContextId);
            if (otherCredentialResult.failed()) {
                return QueryResult.storageFailure(otherCredentialResult.getFailureMessages());
            }

            var allowedCredentials = Stream.concat(grantedCredentialResult.getContent().stream(), remainingAllowedResult.getContent().stream()).toList();
            var requestedCredentials = otherCredentialResult.getContent();

            // the DCP spec requires that only those credentials are returned that the client is eligible for. This check
            // checks whether the client has requested credentials outside their permitted scopes
            var allowedIds = allowedCredentials.stream().map(VerifiableCredentialResource::getId).collect(Collectors.toSet());
            var hasRequestedMore = !allowedIds.containsAll(requestedCredentials.stream().map(VerifiableCredentialResource::getId).toList());

            if (hasRequestedMore) {
                var allowedTypes = allowedCredentials.stream().map(VerifiableCredentialResource::getVerifiableCredential).map(vc -> vc.credential().getType()).flatMap(List::stream).distinct().toList();
                var requestedTypes = requestedCredentials.stream().map(VerifiableCredentialResource::getVerifiableCredential).map(vc -> vc.credential().getType()).flatMap(List::stream).distinct().toList();
                monitor.debug("Client has requested more credentials than allowed. Allowed credentials: %s. Requested credentials: %s".formatted(allowedTypes, requestedTypes));
            }

            requestedCredentials.stream()
                    .filter(c -> allowedIds.contains(c.getId()))
                    .forEach(c -> credentials.putIfAbsent(c.getId(), c));
        }

        return QueryResult.success(validCredentials(credentials.values().stream()));
    }

    private Stream<VerifiableCredentialContainer> validCredentials(Stream<VerifiableCredentialResource> credentials) {
        // filter out any superseded, expired, revoked or suspended credentials
        return credentials
                .filter(this::filterInvalidCredentials)
                .map(VerifiableCredentialResource::getVerifiableCredential);
    }

    private boolean filterInvalidCredentials(VerifiableCredentialResource verifiableCredentialResource) {
        if (verifiableCredentialResource.isSuperseded()) {
            monitor.warning("Credential '%s' was superseded by '%s'.".formatted(verifiableCredentialResource.getId(),
                    verifiableCredentialResource.getMetadata().get(METADATA_SUPERSEDED_BY)));
            return false;
        }
        var now = clock.instant();
        var credential = verifiableCredentialResource.getVerifiableCredential().credential();
        // issuance date can not be null, due to builder validation
        if (credential.getIssuanceDate().isAfter(now)) {
            monitor.warning("Credential '%s' is not yet valid.".formatted(credential.getId()));
            return false;
        }
        if (credential.getExpirationDate() != null && credential.getExpirationDate().isBefore(now)) {
            monitor.warning("Credential '%s' is expired.".formatted(credential.getId()));
            return false;
        }
        var credentialStatus = credential.getCredentialStatus();
        var revocationResult = (credentialStatus == null || credentialStatus.isEmpty()) ? Result.success() : revocationServiceRegistry.checkValidity(credential);
        if (revocationResult.failed()) {
            monitor.warning("Credential '%s' not valid: %s".formatted(credential.getId(), revocationResult.getFailureDetail()));
            return false;
        }
        return true;
    }

    /**
     * Converts scope strings to {@link Criterion} lists, keyed by the scope string. Repeated scope strings are converted
     * only once. Fails if any scope string cannot be converted or converts to no criteria, because such a scope would
     * select every credential of the participant context.
     */
    private Result<Map<String, List<Criterion>>> parseScopes(String participantContextId, List<String> scopes) {
        var criteria = new LinkedHashMap<String, List<Criterion>>();
        var failures = new ArrayList<String>();
        scopes.stream().distinct().forEach(scope -> {
            var result = scopeTransformer.transformScope(participantContextId, scope);
            if (result.failed()) {
                failures.addAll(result.getFailureMessages());
            } else if (result.getContent().isEmpty()) {
                failures.add("Scope '%s' does not restrict the credentials it selects.".formatted(scope));
            } else {
                criteria.put(scope, result.getContent());
            }
        });
        return failures.isEmpty() ? success(criteria) : failure(failures);
    }

    private Result<Collection<VerifiableCredentialResource>> queryCredentials(Collection<List<Criterion>> criteria, String participantContextId) {
        var results = criteria.stream()
                .map(criterion -> convertToQuerySpec(criterion, participantContextId))
                .map(credentialStore::query)
                .toList();

        if (results.stream().anyMatch(AbstractResult::failed)) {
            return Result.failure(results.stream().flatMap(r -> r.getFailureMessages().stream()).toList());
        }
        // a credential that matches several scopes is returned by several queries, but must appear only once
        return Result.success(results.stream()
                .flatMap(result -> result.getContent().stream())
                .collect(Collectors.toMap(VerifiableCredentialResource::getId, Function.identity(), (first, duplicate) -> first, LinkedHashMap::new))
                .values());
    }

    private QuerySpec convertToQuerySpec(List<Criterion> criteria, String participantContextId) {
        var filterByParticipant = new Criterion("participantContextId", "=", participantContextId);
        var filterNotRevoked = new Criterion("state", "!=", VcStatus.REVOKED.code());
        var filterNotExpired = new Criterion("state", "!=", VcStatus.EXPIRED.code());
        var filterNotError = new Criterion("state", "!=", VcStatus.ERROR.code());
        var filterUsageHolder = new Criterion("usage", "=", CredentialUsage.Holder.toString());

        var allCriteria = Stream.concat(criteria.stream(),
                Stream.of(filterByParticipant, filterNotRevoked, filterNotExpired, filterNotError, filterUsageHolder)).toList();

        // a presentation contains all matching credentials, not just the first page of the default size
        return QuerySpec.Builder.newInstance()
                .filter(allCriteria)
                .limit(Integer.MAX_VALUE)
                .build();
    }

}
