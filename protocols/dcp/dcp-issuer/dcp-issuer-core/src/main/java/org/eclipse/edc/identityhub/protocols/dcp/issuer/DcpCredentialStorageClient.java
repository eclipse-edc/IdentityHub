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

package org.eclipse.edc.identityhub.protocols.dcp.issuer;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.eclipse.edc.http.spi.EdcHttpClient;
import org.eclipse.edc.iam.decentralizedclaims.spi.CredentialServiceUrlResolver;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.spi.authentication.ParticipantSecureTokenService;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialProfile;
import org.eclipse.edc.issuerservice.spi.holder.model.Holder;
import org.eclipse.edc.issuerservice.spi.holder.store.HolderStore;
import org.eclipse.edc.issuerservice.spi.issuance.delivery.CredentialStorageClient;
import org.eclipse.edc.issuerservice.spi.issuance.model.IssuanceProcess;
import org.eclipse.edc.jsonld.spi.JsonLdKeywords;
import org.eclipse.edc.participantcontext.spi.store.ParticipantContextStore;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContext;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.iam.TokenRepresentation;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.security.Vault;
import org.eclipse.edc.spi.types.TypeManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

import static jakarta.json.stream.JsonCollectors.toJsonArray;
import static org.eclipse.edc.iam.decentralizedclaims.spi.DcpConstants.DSPACE_DCP_V_1_0_CONTEXT;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialMessage.CREDENTIALS_TERM;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialMessage.CREDENTIAL_MESSAGE_TERM;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialMessage.HOLDER_PID_TERM;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialMessage.ISSUER_PID_TERM;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialMessage.REJECTION_REASON_TERM;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialMessage.STATUS_REJECTED;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialMessage.STATUS_TERM;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialMessage.TYPE_TERM;
import static org.eclipse.edc.identityhub.spi.verification.SelfIssuedTokenConstants.TOKEN_CLAIM;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.AUDIENCE;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.EXPIRATION_TIME;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.ISSUED_AT;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.ISSUER;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.SUBJECT;
import static org.eclipse.edc.spi.result.Result.failure;

/**
 * {@link CredentialStorageClient} that sends the credentials, or the rejection of the credential request, as DCP
 * {@code CredentialMessage} to the Storage API of the Holder's Credential Service. The service URL is resolved from the
 * Holder's DID. The request is authenticated with a Self-Issued ID token, which carries the Holder's access token if
 * the {@link Vault} holds one for the issuance process.
 */
public class DcpCredentialStorageClient implements CredentialStorageClient {
    public static final String STORAGE_ENDPOINT = "/credentials";
    private static final String VERIFIABLE_CREDENTIAL = "VerifiableCredential";
    private final EdcHttpClient httpClient;
    private final ParticipantContextStore participantContextStore;
    private final HolderStore holderStore;
    private final CredentialServiceUrlResolver credentialServiceUrlResolver;
    private final ParticipantSecureTokenService secureTokenService;
    private final Vault vault;
    private final Monitor monitor;
    private final TypeManager typeManager;
    private final String typeContext;

    public DcpCredentialStorageClient(EdcHttpClient httpClient, ParticipantContextStore participantContextStore,
                                      HolderStore holderStore, CredentialServiceUrlResolver credentialServiceUrlResolver,
                                      ParticipantSecureTokenService secureTokenService, Vault vault, Monitor monitor, TypeManager typeManager, String typeContext) {
        this.httpClient = httpClient;
        this.participantContextStore = participantContextStore;
        this.holderStore = holderStore;
        this.credentialServiceUrlResolver = credentialServiceUrlResolver;
        this.secureTokenService = secureTokenService;
        this.vault = vault;
        this.monitor = monitor;
        this.typeManager = typeManager;
        this.typeContext = typeContext;
    }

    @Override
    public Result<Void> deliverCredentials(IssuanceProcess issuanceProcess, Collection<VerifiableCredentialContainer> credentials) {
        return prepareRequest(issuanceProcess, () -> createCredentialMessage(issuanceProcess, credentials), "Error delivering credentials")
                .compose(this::sendRequest);
    }

    @Override
    public CompletableFuture<Result<Void>> deliverCredentialsAsync(IssuanceProcess issuanceProcess, Collection<VerifiableCredentialContainer> credentials) {
        return sendRequestAsync(prepareRequest(issuanceProcess, () -> createCredentialMessage(issuanceProcess, credentials), "Error delivering credentials"));
    }

    @Override
    public Result<Void> deliverRejection(IssuanceProcess issuanceProcess, @Nullable String rejectionReason) {
        return prepareRequest(issuanceProcess, () -> createRejectionMessage(issuanceProcess, rejectionReason), "Error delivering rejection")
                .compose(this::sendRequest);
    }

    @Override
    public CompletableFuture<Result<Void>> deliverRejectionAsync(IssuanceProcess issuanceProcess, @Nullable String rejectionReason) {
        return sendRequestAsync(prepareRequest(issuanceProcess, () -> createRejectionMessage(issuanceProcess, rejectionReason), "Error delivering rejection"));
    }

    /**
     * Prepares the HTTP request carrying the message to the Holder's Storage API: resolves the Holder's Credential
     * Service and creates the self-issued token. Nothing is sent yet.
     */
    private Result<Request> prepareRequest(IssuanceProcess issuanceProcess, Supplier<JsonObject> messageSupplier, String errorMessage) {
        try {
            var issuerDid = participantContextStore.findById(issuanceProcess.getParticipantContextId()).map(ParticipantContext::getIdentity)
                    .orElseThrow(failure -> new EdcException("Participant context not found"));
            var participantDid = holderStore.findById(issuanceProcess.getParticipantContextId(), issuanceProcess.getHolderId()).map(Holder::getDid)
                    .orElseThrow(failure -> new EdcException("Participant not found"));

            var credentialServiceBaseUrl = credentialServiceUrlResolver.resolve(participantDid)
                    .orElseThrow(failure -> new EdcException("Credential service URL not found"));
            var url = credentialServiceBaseUrl + STORAGE_ENDPOINT;

            var selfIssuedTokenJwt = getAuthToken(issuanceProcess.getParticipantContextId(), participantDid, issuerDid, resolveHolderAccessToken(issuanceProcess))
                    .orElseThrow(failure -> new EdcException("Error creating self-issued token"));

            return createRequest(messageSupplier.get(), url, selfIssuedTokenJwt);
        } catch (EdcException e) {
            monitor.warning(errorMessage, e);
            return failure("%s: %s".formatted(errorMessage, e.getMessage()));
        }
    }

    private @NotNull Result<Request> createRequest(JsonObject credentialMessage, String url, TokenRepresentation selfIssuedTokenJwt) {
        var requestJson = typeManager.getMapper(typeContext).writeValueAsString(credentialMessage);
        return Result.success(new Request.Builder()
                .post(RequestBody.create(requestJson, MediaType.parse("application/json")))
                .url(url)
                .addHeader("Authorization", "Bearer %s".formatted(selfIssuedTokenJwt.getToken()))
                .build());
    }

    private Result<Void> sendRequest(Request request) {
        try (var response = httpClient.execute(request)) {
            return mapResponse(response);
        } catch (IOException e) {
            monitor.warning("Error writing credentials", e);
            return failure("Error writing credentials: %s".formatted(e.getMessage()));
        }
    }

    /**
     * Sends the prepared request asynchronously, so that the state machine goes on with other issuance processes while
     * waiting for the Holder. The returned future never completes exceptionally.
     */
    private CompletableFuture<Result<Void>> sendRequestAsync(Result<Request> request) {
        if (request.failed()) {
            return CompletableFuture.completedFuture(request.mapFailure());
        }
        try {
            return httpClient.executeAsync(request.getContent(), List.of())
                    .thenApply(response -> {
                        try (response) {
                            return mapResponse(response);
                        }
                    })
                    .exceptionally(throwable -> {
                        var cause = throwable instanceof CompletionException && throwable.getCause() != null ? throwable.getCause() : throwable;
                        monitor.warning("Error writing credentials", cause);
                        return failure("Error writing credentials: %s".formatted(cause.getMessage()));
                    });
        } catch (Exception e) {
            monitor.warning("Error writing credentials", e);
            return CompletableFuture.completedFuture(failure("Error writing credentials: %s".formatted(e.getMessage())));
        }
    }

    private Result<Void> mapResponse(Response response) {
        if (response.isSuccessful()) {
            return Result.success();
        }
        return failure("Credential Message failed: HTTP %s".formatted(response.code()));
    }

    private JsonObject createCredentialMessage(IssuanceProcess issuanceProcess, Collection<VerifiableCredentialContainer> credentials) {
        return Json.createObjectBuilder()
                .add(JsonLdKeywords.CONTEXT, Json.createArrayBuilder()
                        .add(DSPACE_DCP_V_1_0_CONTEXT))
                .add(TYPE_TERM, CREDENTIAL_MESSAGE_TERM)
                .add(ISSUER_PID_TERM, issuanceProcess.getId())
                .add(HOLDER_PID_TERM, issuanceProcess.getHolderPid())
                .add(CREDENTIALS_TERM, credentials.stream().map(this::toJson).collect(toJsonArray()))
                .add(STATUS_TERM, "ISSUED")
                .build();
    }

    /**
     * A {@code CredentialMessage} reporting that the request was rejected. It carries the same pids as a successful
     * delivery would, so the Holder correlates it with the request it is waiting on, and an empty credentials array, as
     * the {@code credentials} property is required.
     */
    private JsonObject createRejectionMessage(IssuanceProcess issuanceProcess, @Nullable String rejectionReason) {
        var builder = Json.createObjectBuilder()
                .add(JsonLdKeywords.CONTEXT, Json.createArrayBuilder()
                        .add(DSPACE_DCP_V_1_0_CONTEXT))
                .add(TYPE_TERM, CREDENTIAL_MESSAGE_TERM)
                .add(ISSUER_PID_TERM, issuanceProcess.getId())
                .add(HOLDER_PID_TERM, issuanceProcess.getHolderPid())
                .add(CREDENTIALS_TERM, Json.createArrayBuilder())
                .add(STATUS_TERM, STATUS_REJECTED);

        // the reason is OPTIONAL, and the spec requires that it discloses nothing confidential
        if (rejectionReason != null && !rejectionReason.isBlank()) {
            builder.add(REJECTION_REASON_TERM, rejectionReason);
        }
        return builder.build();
    }

    private JsonObject toJson(VerifiableCredentialContainer credential) {
        return Json.createObjectBuilder()
                .add("credentialType", credentialType(credential.credential()))
                .add("format", CredentialProfile.profileForFormat(credential.format()).orElseThrow(f -> new IllegalArgumentException("Invalid credential format: " + credential.format())))
                .add("payload", credential.rawVc())
                .build();
    }

    /**
     * The type of the credential, i.e. the type of its credential definition, which it has besides
     * {@code VerifiableCredential}.
     */
    private String credentialType(VerifiableCredential credential) {
        return credential.getType().stream()
                .filter(type -> !VERIFIABLE_CREDENTIAL.equals(type))
                .findFirst()
                .orElse(VERIFIABLE_CREDENTIAL);
    }

    /**
     * Reads the Holder's access token from the vault. Delivery runs on a state machine thread, so a vault that cannot
     * serve a lookup there must not prevent the credentials from being delivered.
     */
    private @Nullable String resolveHolderAccessToken(IssuanceProcess issuanceProcess) {
        try {
            return vault.resolveSecret(issuanceProcess.getId());
        } catch (Exception e) {
            monitor.debug("Could not read the access token for issuance process '%s': %s".formatted(issuanceProcess.getId(), e.getMessage()));
            return null;
        }
    }

    private Result<TokenRepresentation> getAuthToken(String participantContextId, String audience, String myOwnDid, @Nullable String holderAccessToken) {
        var siTokenClaims = new HashMap<String, String>(Map.of(
                ISSUED_AT, Instant.now().toString(),
                AUDIENCE, audience,
                ISSUER, myOwnDid,
                SUBJECT, myOwnDid,
                EXPIRATION_TIME, Instant.now().plus(5, ChronoUnit.MINUTES).toString()));

        // if the Holder granted access to its Credential Service, that access token must be presented back to it
        if (holderAccessToken != null && !holderAccessToken.isBlank()) {
            siTokenClaims.put(TOKEN_CLAIM, holderAccessToken);
        }
        return secureTokenService.createToken(participantContextId, siTokenClaims, null);
    }
}
