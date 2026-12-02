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

package org.eclipse.edc.identityhub.core.services.verifiablecredential;

import jakarta.json.JsonObject;
import org.eclipse.edc.iam.did.spi.resolution.DidPublicKeyResolver;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialFormat;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialSubject;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderCredentialRequest;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState;
import org.eclipse.edc.identityhub.spi.credential.request.store.HolderCredentialRequestStore;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.generator.CredentialWriteRequest;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.generator.CredentialWriter;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialProfile;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialUsage;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VcStatus;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames;
import org.eclipse.edc.keys.spi.PublicKeyResolver;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.query.SortOrder;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.token.spi.TokenValidationRule;
import org.eclipse.edc.token.spi.TokenValidationService;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.eclipse.edc.transform.spi.TypeTransformerRegistry;
import org.eclipse.edc.validator.spi.Validator;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.eclipse.edc.iam.did.spi.document.VerificationRelationship.ASSERTION_METHOD;
import static org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState.ISSUED;
import static org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState.REQUESTED;
import static org.eclipse.edc.spi.result.ServiceResult.from;
import static org.eclipse.edc.spi.result.ServiceResult.success;
import static org.eclipse.edc.spi.result.StoreFailure.Reason.ALREADY_EXISTS;


/**
 * {@link CredentialWriter} that stores delivered credentials in the {@link CredentialStore} and moves their
 * {@link HolderCredentialRequest} to {@link HolderRequestState#ISSUED}, or to {@link HolderRequestState#ERROR} if the
 * Issuer rejected the request. A delivery is only accepted from the Issuer the request was sent to, and is rolled back as
 * a whole if it fails. A stored credential supersedes the earlier ones from the same Issuer for the same credential
 * object and format, which are set to {@link VcStatus#EXPIRED}.
 */
public class CredentialWriterImpl implements CredentialWriter {

    private static final List<HolderRequestState> ALLOWED_STATES = List.of(REQUESTED, ISSUED);
    private final CredentialStore credentialStore;
    private final TypeTransformerRegistry credentialTransformerRegistry;
    private final TransactionContext transactionContext;
    private final ObjectMapper objectMapper;
    private final HolderCredentialRequestStore holderCredentialRequestStore;
    private final TokenValidationService tokenValidationService;
    private final DidPublicKeyResolver publicKeyResolver;
    private final Validator<VerifiableCredentialContainer> credentialFormatValidator;
    private final Monitor monitor;
    private final Clock clock;
    private final boolean rejectUnverifiedCredentials;

    public CredentialWriterImpl(CredentialStore credentialStore, TypeTransformerRegistry credentialTransformerRegistry, TransactionContext transactionContext, ObjectMapper objectMapper,
                                HolderCredentialRequestStore holderCredentialRequestStore, TokenValidationService tokenValidationService, DidPublicKeyResolver publicKeyResolver,
                                Validator<VerifiableCredentialContainer> credentialFormatValidator, Monitor monitor, Clock clock, boolean rejectUnverifiedCredentials) {
        this.monitor = monitor;
        this.clock = clock;
        this.credentialStore = credentialStore;
        this.credentialTransformerRegistry = credentialTransformerRegistry;
        this.transactionContext = transactionContext;
        this.objectMapper = objectMapper;
        this.holderCredentialRequestStore = holderCredentialRequestStore;
        this.tokenValidationService = tokenValidationService;
        this.publicKeyResolver = publicKeyResolver;
        this.credentialFormatValidator = credentialFormatValidator;
        this.rejectUnverifiedCredentials = rejectUnverifiedCredentials;
    }

    @Override
    public ServiceResult<Void> write(String holderPid, String holderDid, String issuerPid, String issuerDid, Collection<CredentialWriteRequest> writeRequests, String participantContextId) {
        // a delivery that may not act on the request at all is rejected before any DID is resolved for it
        var originResult = checkOrigin(holderPid, issuerDid, participantContextId);
        if (originResult.failed()) {
            return originResult;
        }

        // verifying a proof may resolve the Issuer's DID. It is therefore done before the transaction is opened and the
        // request is leased, so that waiting for the DID document neither holds a database connection nor the request.
        // The request may change in the meantime, so all checks are made again once it is leased.
        var proofResult = verifyProofs(holderPid, issuerDid, writeRequests);
        if (proofResult.failed()) {
            return proofResult;
        }

        try {
            return transactionContext.execute(() -> {

                // get holder request
                var holderRequestResult = holderCredentialRequestStore.findByIdAndLease(holderPid);
                if (holderRequestResult.failed()) {
                    return from(holderRequestResult).mapEmpty();
                }

                var holderRequest = holderRequestResult.getContent();

                var result = writeCredentials(holderRequest, holderPid, holderDid, issuerPid, issuerDid, writeRequests, participantContextId);
                if (result.failed()) {
                    // the request remains open for another delivery attempt, so it must not stay leased. The credentials
                    // of this delivery that were stored before the failure must not be kept either
                    holderCredentialRequestStore.breakLease(holderRequest);
                    throw new RollbackException(result);
                }
                return result;
            });
        } catch (RollbackException e) {
            return e.failure();
        }
    }

    @Override
    public ServiceResult<Void> reject(String holderPid, String issuerPid, String issuerDid, @Nullable String rejectionReason, String participantContextId) {
        // a rejection that may not act on the request at all must not lease it, or else the lease of a request of
        // another participant context would become observable
        var originResult = checkOrigin(holderPid, issuerDid, participantContextId);
        if (originResult.failed()) {
            return originResult;
        }

        return transactionContext.execute(() -> {

            var holderRequestResult = holderCredentialRequestStore.findByIdAndLease(holderPid);
            if (holderRequestResult.failed()) {
                return from(holderRequestResult).mapEmpty();
            }

            var holderRequest = holderRequestResult.getContent();

            var result = rejectRequest(holderRequest, holderPid, issuerPid, issuerDid, rejectionReason, participantContextId);
            if (result.failed()) {
                holderCredentialRequestStore.breakLease(holderRequest);
            }
            return result;
        });
    }

    private ServiceResult<Void> rejectRequest(HolderCredentialRequest holderRequest, String holderPid, String issuerPid, String issuerDid,
                                              @Nullable String rejectionReason, String participantContextId) {
        var origin = checkOrigin(holderRequest, holderPid, issuerDid, participantContextId);
        if (origin.failed()) {
            return origin;
        }

        // once the Issuer's process ID is known it is fixed for this request, so a rejection reporting a different one
        // belongs to a different issuance and must not fail this request
        var knownIssuerPid = holderRequest.getIssuerPid();
        if (knownIssuerPid != null && !knownIssuerPid.isBlank() && !knownIssuerPid.equals(issuerPid)) {
            return ServiceResult.badRequest("HolderCredentialRequest '%s' is tracked under issuerPid '%s', but the message reported '%s'"
                    .formatted(holderPid, knownIssuerPid, issuerPid));
        }

        // the credentials already arrived, so a rejection that trails a completed issuance must not undo it. It is
        // acknowledged rather than rejected, because there is nothing for the Issuer to retry.
        if (holderRequest.stateAsEnum() == ISSUED) {
            holderCredentialRequestStore.breakLease(holderRequest);
            return success();
        }

        if (holderRequest.stateAsEnum() != REQUESTED) {
            return ServiceResult.badRequest("HolderCredentialRequest is expected to be in state '%s' but was '%s'".formatted(REQUESTED, holderRequest.stateAsString()));
        }

        monitor.debug("Issuer '%s' rejected credential request '%s'".formatted(issuerDid, holderPid));
        holderRequest.transitionError(rejectionReason == null || rejectionReason.isBlank()
                ? "The Issuer rejected the credential request '%s'".formatted(issuerPid)
                : "The Issuer rejected the credential request '%s': %s".formatted(issuerPid, rejectionReason));
        var saved = holderCredentialRequestStore.save(holderRequest);
        if (saved.failed()) {
            return ServiceResult.fromFailure(saved);
        }
        return success();
    }

    @Override
    public ServiceResult<Void> checkOrigin(String holderPid, String issuerDid, String participantContextId) {
        return transactionContext.execute(() -> {
            var holderRequest = holderCredentialRequestStore.findById(holderPid);
            if (holderRequest == null) {
                return ServiceResult.notFound("HolderCredentialRequest with ID '%s' does not exist".formatted(holderPid));
            }
            return checkOrigin(holderRequest, holderPid, issuerDid, participantContextId);
        });
    }

    /**
     * Establishes that an inbound message may act on this request at all: it must belong to the addressed participant
     * context, and it must come from the Issuer the request was sent to. Asking that Issuer for the credentials is what
     * makes it trusted for this request.
     */
    private ServiceResult<Void> checkOrigin(HolderCredentialRequest holderRequest, String holderPid, String issuerDid, String participantContextId) {
        // requests of other participant contexts are not writable here, and their existence must not be observable either
        if (!holderRequest.getParticipantContextId().equals(participantContextId)) {
            return ServiceResult.notFound("HolderCredentialRequest with ID '%s' does not exist".formatted(holderPid));
        }

        if (!holderRequest.getIssuerDid().equals(issuerDid)) {
            return ServiceResult.unauthorized("HolderCredentialRequest '%s' was not sent to Issuer '%s'".formatted(holderPid, issuerDid));
        }
        return success();
    }

    private ServiceResult<Void> writeCredentials(HolderCredentialRequest holderRequest, String holderPid, String holderDid, String issuerPid, String issuerDid,
                                                 Collection<CredentialWriteRequest> writeRequests, String participantContextId) {
        var origin = checkOrigin(holderRequest, holderPid, issuerDid, participantContextId);
        if (origin.failed()) {
            return origin;
        }

        if (!ALLOWED_STATES.contains(holderRequest.stateAsEnum())) {
            return ServiceResult.badRequest("HolderCredentialRequest is expected to be in any of the states '%s' but was '%s'".formatted(ALLOWED_STATES, holderRequest.stateAsString()));
        }

        // a message without credentials is accepted as a no-op: nothing was issued, so the request stays as it is and
        // waits for the credentials to arrive. The lease acquired above must not be held on to.
        if (writeRequests.isEmpty()) {
            holderCredentialRequestStore.breakLease(holderRequest);
            return success();
        }

        // credentials for this request were already stored, so this is the Issuer re-sending them, e.g. after an
        // ambiguous outcome of its earlier delivery. Accept it, but do not store a second copy. Nothing is written here,
        // so the checks guarding the write below are not needed.
        if (holderRequest.stateAsEnum() == ISSUED) {
            // nothing changes about the request, but the lease acquired above must not be held on to
            holderCredentialRequestStore.breakLease(holderRequest);
            return success();
        }

        // once the Issuer's process ID is known it is fixed for this request, so a message reporting a different one
        // belongs to a different issuance and must not silently take over this request
        var knownIssuerPid = holderRequest.getIssuerPid();
        if (knownIssuerPid != null && !knownIssuerPid.isBlank() && !knownIssuerPid.equals(issuerPid)) {
            return ServiceResult.badRequest("HolderCredentialRequest '%s' is tracked under issuerPid '%s', but the message reported '%s'"
                    .formatted(holderPid, knownIssuerPid, issuerPid));
        }

        // store actual credentials
        for (var writeRequest : writeRequests) { // use for loop to abort early: merging ServiceResults in a stream operation is not really possible
            var convertResult = convertToResource(writeRequest, participantContextId);
            if (convertResult.failed()) {
                return convertResult.mapEmpty();
            }
            var resource = convertResult.getContent();

            // the request was sent to one Issuer only, so it cannot be answered with credentials issued by somebody else.
            // This also makes the credential's issuer trustworthy for deciding which credentials it supersedes.
            if (!holderRequest.getIssuerDid().equals(resource.getIssuerId())) {
                return ServiceResult.unauthorized("HolderCredentialRequest '%s' was sent to Issuer '%s', but the credential was issued by '%s'"
                        .formatted(holderPid, holderRequest.getIssuerDid(), resource.getIssuerId()));
            }

            // verify that the received credentials correspond to the credential request that was made prior
            var receivedCredential = resource.getVerifiableCredential();
            var receivedTypes = receivedCredential.credential().getType();

            // convert received format to a CredentialFormat
            var receivedFormat = CredentialProfile.formatForProfile(writeRequest.credentialFormat());
            if (receivedFormat.failed()) {
                return receivedFormat.mapFailure();
            }

            // check if the list of originally requested credentials contains the received credential
            var requestedCredential = holderRequest.getIdsAndFormats().stream()
                    .filter(rqc -> receivedTypes.contains(rqc.credentialType()))
                    // for compatibility, we need to convert both to a CredentialFormat and compare that:
                    .filter(rqc -> {
                        var requestedFormat = CredentialProfile.formatForProfile(rqc.format());
                        if (requestedFormat.failed()) {
                            return false;
                        }
                        return requestedFormat.getContent().equals(receivedFormat.getContent());
                    })
                    .findFirst();

            if (requestedCredential.isEmpty()) {
                return ServiceResult.unauthorized("No credential request was made for Credentials of type '%s' serialized as '%s'".formatted(receivedTypes, receivedFormat.getContent()));
            }

            // a credential is only usable by the Holder it was issued to, so every subject must be bound to its DID
            var boundToHolder = receivedCredential.credential().getCredentialSubject().stream()
                    .map(CredentialSubject::getId)
                    .allMatch(holderDid::equals);
            if (!boundToHolder) {
                return ServiceResult.unauthorized("Not all credentialSubject.id entries match the holder's DID");
            }

            // store the credential object ID for later use, e.g. automatic re-issuance
            resource.getMetadata().put(VerifiableCredentialResource.METADATA_CREDENTIAL_OBJECT_ID, requestedCredential.get().id());

            var createResult = credentialStore.create(resource);

            if (createResult.failed()) {
                monitor.debug("Could not store credential '%s' delivered for request '%s': %s".formatted(resource.getId(), holderPid, createResult.getFailureDetail()));
                return createResult.reason() == ALREADY_EXISTS
                        ? ServiceResult.conflict("A delivered credential is already stored")
                        : from(createResult);
            }

            var supersededResult = expireSupersededCredentials(resource, participantContextId);
            if (supersededResult.failed()) {
                return supersededResult;
            }
        }

        // update holder request. The credentials are stored already, so a failure must roll them back, or they would be
        // committed while the request stays REQUESTED
        holderRequest.transitionIssued(issuerPid);
        var saved = holderCredentialRequestStore.save(holderRequest);
        if (saved.failed()) {
            throw new RollbackException(ServiceResult.fromFailure(saved));
        }

        return success();
    }

    /**
     * A delivered credential replaces any credential that was previously obtained from the same Issuer for the same
     * {@code CredentialObject} in the same format, e.g. on re-issuance after automatic renewal. The Issuer may revoke the
     * replaced credential at any time, so it must no longer be used in DCP interactions: it is moved to
     * {@link VcStatus#EXPIRED}, which excludes it from presentations immediately, and marked as superseded so the
     * credential watchdog neither re-activates it nor requests re-issuance for it. The watchdog may still move it on to {@link VcStatus#REVOKED} once the Issuer revokes it.
     * <p>
     * The replaced credentials are locked, so that a concurrent check by the watchdog cannot overwrite the supersession,
     * and in the order of their IDs, so that concurrent deliveries cannot deadlock.
     */
    private ServiceResult<Void> expireSupersededCredentials(VerifiableCredentialResource newCredential, String participantContextId) {
        var query = QuerySpec.Builder.newInstance()
                .filter(new Criterion("participantContextId", "=", participantContextId))
                .filter(new Criterion("usage", "=", CredentialUsage.Holder.toString()))
                .filter(new Criterion("metadata.%s".formatted(VerifiableCredentialResource.METADATA_CREDENTIAL_OBJECT_ID), "=",
                        newCredential.getMetadata().get(VerifiableCredentialResource.METADATA_CREDENTIAL_OBJECT_ID)))
                .filter(new Criterion("verifiableCredential.format", "=", newCredential.getVerifiableCredential().format().ordinal()))
                // CredentialObject IDs are chosen by each Issuer, so only the Issuer's own credentials can be replaced
                .filter(new Criterion("issuerId", "=", newCredential.getIssuerId()))
                .filter(new Criterion("id", "!=", newCredential.getId()))
                // a revocation is authoritative and must not be masked by the supersession
                .filter(new Criterion("state", "!=", VcStatus.REVOKED.code()))
                .sortField("id")
                .sortOrder(SortOrder.ASC)
                .build();

        var queryResult = credentialStore.queryForUpdate(query);
        if (queryResult.failed()) {
            return from(queryResult).mapEmpty();
        }

        for (var superseded : queryResult.getContent()) {
            superseded.getMetadata().put(VerifiableCredentialResource.METADATA_SUPERSEDED_BY, newCredential.getId());
            superseded.setExpired();
            var updateResult = credentialStore.update(superseded);
            if (updateResult.failed()) {
                return from(updateResult);
            }
            monitor.debug("Credential '%s' was superseded by re-issued credential '%s' and is now in state %s"
                    .formatted(superseded.getId(), newCredential.getId(), VcStatus.EXPIRED));
        }
        return success();
    }

    /**
     * Verifies that the delivered credentials are in the format they were delivered as, and that they actually carry the
     * signature of the Issuer that delivered them, because only those are stored.
     */
    private ServiceResult<Void> verifyProofs(String holderPid, String issuerDid, Collection<CredentialWriteRequest> writeRequests) {
        for (var writeRequest : writeRequests) {
            var format = CredentialProfile.formatForProfile(writeRequest.credentialFormat());
            if (format.failed()) {
                return format.mapFailure();
            }
            var formatResult = credentialFormatValidator.validate(new VerifiableCredentialContainer(writeRequest.rawCredential(), format.getContent(), null));
            if (formatResult.failed()) {
                monitor.warning("Rejecting a credential delivered for request '%s': %s".formatted(holderPid, formatResult.getFailureDetail()));
                return ServiceResult.badRequest("The credential does not match its format '%s': %s".formatted(writeRequest.credentialFormat(), formatResult.getFailureDetail()));
            }
            var proofResult = verifyProof(writeRequest.rawCredential(), format.getContent(), issuerDid);
            if (proofResult.failed()) {
                monitor.warning("Rejecting a credential delivered for request '%s': %s".formatted(holderPid, proofResult.getFailureDetail()));
                return ServiceResult.badRequest("Could not verify the credential's proof: %s".formatted(proofResult.getFailureDetail()));
            }
        }
        return success();
    }

    /**
     * Verifies that a credential was actually signed by the Issuer that delivered it. Token-based credentials are verified
     * against the key material resolved from that Issuer's DID document, so a key of any other DID is not accepted, and
     * must not have expired. Credentials carrying an embedded Linked-Data proof are not verified here, as that requires a
     * different verification suite. They are rejected if so configured, and stored with a warning otherwise.
     */
    private Result<Void> verifyProof(String rawCredential, CredentialFormat format, String issuerDid) {
        if (format != CredentialFormat.VC1_0_JWT && format != CredentialFormat.VC2_0_JOSE) {
            if (rejectUnverifiedCredentials) {
                return Result.failure("credentials in format '%s' cannot be verified".formatted(format));
            }
            monitor.warning("Received a credential in format '%s', which is stored without verifying its proof. Only '%s' and '%s' credentials are verified."
                    .formatted(format, CredentialFormat.VC1_0_JWT, CredentialFormat.VC2_0_JOSE));
            return Result.success();
        }
        var result = tokenValidationService.validate(rawCredential, issuerKeyResolver(publicKeyResolver, issuerDid),
                List.of(issuerRule(issuerDid), expirationRule(clock)));
        return result.failed() ? Result.failure(result.getFailureDetail()) : Result.success();
    }

    /**
     * Resolves only keys of the Issuer's own DID that have the assertionMethod relationship with it. The DID part of the
     * key ID is compared literally, so that a key named by the credential is never resolved from a different DID document.
     */
    private PublicKeyResolver issuerKeyResolver(DidPublicKeyResolver resolver, String issuerDid) {
        return keyId -> keyId != null && keyId.startsWith(issuerDid + "#")
                ? resolver.resolveKey(keyId, ASSERTION_METHOD)
                : Result.failure("Key ID '%s' does not belong to Issuer '%s'".formatted(keyId, issuerDid));
    }

    /**
     * A credential secured with JOSE may leave out the 'iss' claim, as its issuer is part of the credential itself,
     * which is compared to the Issuer separately. If it is present, it must name the Issuer.
     */
    private TokenValidationRule issuerRule(String issuerDid) {
        return (token, additional) -> {
            var iss = token.getStringClaim(JwtRegisteredClaimNames.ISSUER);
            return iss == null || iss.equals(issuerDid)
                    ? Result.success()
                    : Result.failure("Claim 'iss' ('%s') does not match Issuer '%s'".formatted(iss, issuerDid));
        };
    }

    /**
     * A credential is not required to expire, but one that has already expired is not stored. A credential that is not
     * valid yet is accepted, as it is stored as {@link VcStatus#NOT_YET_VALID}.
     */
    private TokenValidationRule expirationRule(Clock clock) {
        return (token, additional) -> {
            var exp = token.getInstantClaim(JwtRegisteredClaimNames.EXPIRATION_TIME);
            return exp == null || exp.isAfter(clock.instant())
                    ? Result.success()
                    : Result.failure("The credential has expired");
        };
    }

    private ServiceResult<VerifiableCredentialResource> convertToResource(CredentialWriteRequest credentialWriteRequest, String participantContextId) {

        var profile = credentialWriteRequest.credentialFormat();
        var mappedFormat = CredentialProfile.formatForProfile(profile);

        if (mappedFormat.failed()) {
            return mappedFormat.mapFailure();
        }

        //attempt to convert the raw credential to JSON -> would mean LD, or JWT otherwise
        var transformationResult = tryConvertToJson(credentialWriteRequest.rawCredential())
                .map(jsonObjectCredential -> Result.success(objectMapper.convertValue(jsonObjectCredential, VerifiableCredential.class)))
                .orElseGet(() -> credentialTransformerRegistry.transform(credentialWriteRequest.rawCredential(), VerifiableCredential.class));

        if (transformationResult.failed()) {
            return ServiceResult.unexpected(transformationResult.getFailureDetail());
        }
        var credential = transformationResult.getContent();

        var container = new VerifiableCredentialContainer(credentialWriteRequest.rawCredential(), mappedFormat.getContent(), credential);

        var resource = VerifiableCredentialResource.Builder.newHolder()
                .credential(container)
                .id(credential.getId())
                .state(VcStatus.ISSUED)
                .holderId(extractHolder(credential))
                .issuerId(credential.getIssuer().id())
                .timestamp(clock.millis())
                .participantContextId(participantContextId)
                .build();

        return ServiceResult.success(resource);
    }


    private Optional<JsonObject> tryConvertToJson(@NotNull String rawCredential) {
        try {
            return Optional.of(objectMapper.readValue(rawCredential, JsonObject.class));
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    private String extractHolder(VerifiableCredential credential) {
        return credential.getCredentialSubject().stream().findFirst().map(CredentialSubject::getId).orElse(null);
    }

    /**
     * Rolls back a write that failed after some of its credentials may have been stored, and carries its failure out of
     * the transaction.
     */
    private static class RollbackException extends EdcException {
        private final ServiceResult<Void> failure;

        RollbackException(ServiceResult<Void> failure) {
            super(failure.getFailureDetail());
            this.failure = failure;
        }

        <T> ServiceResult<T> failure() {
            return failure.mapFailure();
        }
    }
}
