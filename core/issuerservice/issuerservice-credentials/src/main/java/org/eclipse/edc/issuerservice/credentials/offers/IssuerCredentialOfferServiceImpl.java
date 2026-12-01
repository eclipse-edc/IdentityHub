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

package org.eclipse.edc.issuerservice.credentials.offers;

import jakarta.json.JsonObject;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.eclipse.edc.http.spi.EdcHttpClient;
import org.eclipse.edc.iam.decentralizedclaims.spi.CredentialServiceUrlResolver;
import org.eclipse.edc.identityhub.protocols.dcp.issuer.spi.DcpIssuerMetadataService;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialObject;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialOfferMessage;
import org.eclipse.edc.identityhub.spi.authentication.ParticipantSecureTokenService;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.issuerservice.spi.credentials.IssuerCredentialOfferService;
import org.eclipse.edc.issuerservice.spi.holder.store.HolderStore;
import org.eclipse.edc.jsonld.spi.JsonLd;
import org.eclipse.edc.spi.iam.TokenRepresentation;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.eclipse.edc.transform.spi.TypeTransformerRegistry;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;

import static java.util.stream.Collectors.toSet;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.DcpConstants.DCP_SCOPE_V_1_0;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialObject.OFFER_REASON_REISSUE;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.AUDIENCE;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.EXPIRATION_TIME;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.ISSUED_AT;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.ISSUER;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.SUBJECT;

/**
 * {@link IssuerCredentialOfferService} that sends a DCP {@link CredentialOfferMessage} to the Credential Service of the
 * holder, which is resolved from the holder's DID. The offered {@link CredentialObject}s are taken from the issuer
 * metadata, and the request is authenticated with a self-issued token.
 */
public class IssuerCredentialOfferServiceImpl implements IssuerCredentialOfferService {

    private final TransactionContext transactionContext;
    private final HolderStore holderStore;
    private final CredentialServiceUrlResolver credentialServiceUrlResolver;
    private final ParticipantSecureTokenService secureTokenService;
    private final IdentityHubParticipantContextService participantContextService;
    private final Monitor monitor;
    private final EdcHttpClient httpClient;
    private final TypeTransformerRegistry dcpTransformerRegistry;
    private final DcpIssuerMetadataService dcpIssuerMetadataService;
    private final JsonLd jsonLd;
    private final Clock clock;

    public IssuerCredentialOfferServiceImpl(TransactionContext transactionContext,
                                            HolderStore holderStore,
                                            CredentialServiceUrlResolver credentialServiceUrlResolver,
                                            ParticipantSecureTokenService secureTokenService,
                                            IdentityHubParticipantContextService participantContextService,
                                            EdcHttpClient httpClient, Monitor monitor,
                                            TypeTransformerRegistry dcpTransformerRegistry, DcpIssuerMetadataService dcpIssuerMetadataService,
                                            JsonLd jsonLd, Clock clock) {
        this.transactionContext = transactionContext;
        this.holderStore = holderStore;
        this.credentialServiceUrlResolver = credentialServiceUrlResolver;
        this.secureTokenService = secureTokenService;
        this.participantContextService = participantContextService;
        this.monitor = monitor;
        this.httpClient = httpClient;
        this.dcpTransformerRegistry = dcpTransformerRegistry;
        this.dcpIssuerMetadataService = dcpIssuerMetadataService;
        this.jsonLd = jsonLd;
        this.clock = clock;
    }

    @Override
    public ServiceResult<Void> sendCredentialOffer(String participantContextId, String holderId, Collection<String> credentialObjectIds, @Nullable String offerReason) {
        // only the reads need a transaction. The holder's DID is resolved and the offer is sent outside of it, so that
        // waiting for the holder does not hold a database connection
        return transactionContext.execute(() -> prepareOffer(participantContextId, holderId, credentialObjectIds, offerReason))
                .compose(offer -> ServiceResult.from(credentialServiceUrlResolver.resolve(offer.holderDid())
                        .compose(url -> getAuthToken(participantContextId, offer.holderDid(), offer.issuerDid())
                                //compose CredentialOfferMessage
                                .compose(tokenRepresentation -> createOfferMessageRequest(url, offer.issuerDid(), offer.credentials(), tokenRepresentation.getToken())))))
                .compose(this::sendRequest)
                .mapEmpty();
    }

    private ServiceResult<Offer> prepareOffer(String participantContextId, String holderId, Collection<String> credentialObjectIds, @Nullable String offerReason) {
        var holder = holderStore.findById(participantContextId, holderId);
        if (holder.failed()) {
            return ServiceResult.from(holder.mapFailure());
        }
        var holderDid = holder.getContent().getDid();
        return participantContextService.getParticipantContext(participantContextId)
                // get credential objects based on IDs
                .compose(participantContext -> ServiceResult.from(getCredentialObjects(participantContext, credentialObjectIds)
                        .map(offered -> new Offer(holderDid, participantContext.getDid(), withOfferReason(offered, offerReason)))));
    }

    /**
     * Restates the offered credentials with the reason this particular offer is being made. The objects come from the
     * Issuer Metadata API, whose {@code offerReason} is a placeholder: metadata advertises what can be requested rather
     * than making an offer, so the reason only becomes meaningful here.
     */
    private Collection<CredentialObject> withOfferReason(Collection<CredentialObject> credentialObjects, @Nullable String offerReason) {
        var reason = offerReason == null || offerReason.isBlank() ? OFFER_REASON_REISSUE : offerReason;
        return credentialObjects.stream()
                .map(co -> CredentialObject.Builder.newInstance()
                        .id(co.getId())
                        .credentialType(co.getCredentialType())
                        .credentialSchema(co.getCredentialSchema())
                        .bindingMethods(co.getBindingMethods())
                        .profile(co.getProfile())
                        .issuancePolicy(co.getIssuancePolicy())
                        .offerReason(reason)
                        .build())
                .toList();
    }

    /**
     * Retrieves a list of {@link CredentialObject}s based on the provided IDs from the issuer's metadata. These
     * credential objects are the same ones that would be published in the IssuerMetadata API.
     * <p>
     * If no credential objects are found with the provided IDs, an error is returned.
     */
    private Result<Collection<CredentialObject>> getCredentialObjects(IdentityHubParticipantContext participantContext, Collection<String> credentialObjectIds) {
        var metadata = dcpIssuerMetadataService.getIssuerMetadata(participantContext);
        if (metadata.failed()) {
            return Result.failure(metadata.getFailureDetail());
        }
        var offeredCredentialObjects = metadata.getContent().getCredentialsSupported().stream()
                .filter(co -> credentialObjectIds.contains(co.getId()))
                .collect(toSet());

        if (offeredCredentialObjects.isEmpty()) {
            return Result.failure("No credential objects found with any of the provided IDs: " + credentialObjectIds);
        }
        return Result.success(offeredCredentialObjects);
    }


    /**
     * Sends a request to the credential service URL with the provided request.
     * <p>
     * Note: This method currently does not perform any actual network interaction and will only log a warning.
     *
     * @param request the request to send
     * @return a ServiceResult containing the response body as a string
     */
    private ServiceResult<String> sendRequest(Request request) {
        return ServiceResult.from(httpClient.execute(request, this::mapResponse));
    }

    private Result<String> mapResponse(Response response) {
        try {
            if (response.isSuccessful() && response.body() != null) {
                return Result.success(response.body().string());
            }
            return Result.failure("Response not successful or body is empty");
        } catch (IOException e) {
            return Result.failure(e.getMessage());
        }
    }

    /**
     * Creates an HTTP request to send a CredentialOfferMessage to the holder.
     *
     * @param credentialServiceUrl the base URL of the credential service to which the offer message will be sent
     * @param issuerDid            the DID of the issuing entity creating the offer message
     * @param credentialObjects    a collection of {@link CredentialObject} instances to be included in the metadata structure
     * @param token                the self-issued ID token to authorize the request without "Bearer " prefix.
     * @return a {@link Result} containing the constructed {@link Request}, or a failure result if the offer message creation fails
     */
    private Result<Request> createOfferMessageRequest(String credentialServiceUrl, String issuerDid, Collection<CredentialObject> credentialObjects, String token) {
        var url = credentialServiceUrl + OFFER_ENDPOINT;
        var offerMessage = createOfferMessage(issuerDid, credentialObjects);
        if (offerMessage.failed()) {
            return offerMessage.mapFailure();
        }

        return offerMessage.map(JsonObject::toString)
                .map(jsonBody -> new Request.Builder()
                        .url(url)
                        .header("Authorization", "Bearer " + token)
                        .post(RequestBody.create(jsonBody, MediaType.parse("application/json")))
                        .build());
    }

    /**
     * Creates a CredentialOfferMessage using the provided issuer DID and credential objects
     * and transforms it into a JSON representation.
     *
     * @param issuerDid         the DID of the issuing entity creating the offer message
     * @param credentialObjects a collection of {@link CredentialObject} instances to include in the offer
     * @return a {@link Result} containing the transformed {@link JsonObject} or a failure.
     */
    private Result<JsonObject> createOfferMessage(String issuerDid, Collection<CredentialObject> credentialObjects) {
        var credentialOfferMessage = CredentialOfferMessage.Builder.newInstance()
                .issuer(issuerDid)
                .credentials(new ArrayList<>(credentialObjects))
                .build();

        return dcpTransformerRegistry.transform(credentialOfferMessage, JsonObject.class)
                .compose(json -> jsonLd.compact(json, DCP_SCOPE_V_1_0));

    }

    private Result<TokenRepresentation> getAuthToken(String participantContextId, String audience, String myOwnDid) {
        var now = clock.instant();
        var siTokenClaims = Map.of(
                ISSUED_AT, now.toString(),
                AUDIENCE, audience,
                ISSUER, myOwnDid,
                SUBJECT, myOwnDid,
                EXPIRATION_TIME, now.plus(5, ChronoUnit.MINUTES).toString());
        return secureTokenService.createToken(participantContextId, siTokenClaims, null);
    }

    private record Offer(String holderDid, String issuerDid, Collection<CredentialObject> credentials) {
    }
}
