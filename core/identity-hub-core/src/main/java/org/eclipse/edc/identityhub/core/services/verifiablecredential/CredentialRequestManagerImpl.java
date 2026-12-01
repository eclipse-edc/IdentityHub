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

import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.instrumentation.annotations.WithSpan;
import jakarta.json.Json;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.eclipse.edc.http.spi.EdcHttpClient;
import org.eclipse.edc.iam.did.spi.resolution.DidResolverRegistry;
import org.eclipse.edc.identityhub.core.CredentialRequestConfiguration;
import org.eclipse.edc.identityhub.http.IssuerEndpoints;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialRequestMessage;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialRequestSpecifier;
import org.eclipse.edc.identityhub.protocols.dcp.spi.model.CredentialRequestStatus;
import org.eclipse.edc.identityhub.spi.authentication.ParticipantSecureTokenService;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderCredentialRequest;
import org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState;
import org.eclipse.edc.identityhub.spi.credential.request.model.RequestedCredential;
import org.eclipse.edc.identityhub.spi.credential.request.store.HolderCredentialRequestStore;
import org.eclipse.edc.identityhub.spi.participantcontext.IdentityHubParticipantContextService;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.CredentialRequestManager;
import org.eclipse.edc.jsonld.spi.JsonLd;
import org.eclipse.edc.spi.iam.TokenRepresentation;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.persistence.EdcPersistenceException;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.response.ResponseStatus;
import org.eclipse.edc.spi.response.StatusResult;
import org.eclipse.edc.spi.result.Result;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.spi.result.StoreResult;
import org.eclipse.edc.statemachine.AbstractStateEntityManager;
import org.eclipse.edc.statemachine.Processor;
import org.eclipse.edc.statemachine.ProcessorImpl;
import org.eclipse.edc.statemachine.StateMachineManager;
import org.eclipse.edc.statemachine.retry.processor.Process;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.eclipse.edc.transform.spi.TypeTransformerRegistry;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.StringReader;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static java.util.Objects.requireNonNull;
import static java.util.Optional.ofNullable;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.eclipse.edc.identityhub.protocols.dcp.spi.DcpConstants.DCP_SCOPE_V_1_0;
import static org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState.CREATED;
import static org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState.ERROR;
import static org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState.REQUESTED;
import static org.eclipse.edc.identityhub.spi.credential.request.model.HolderRequestState.REQUESTING;
import static org.eclipse.edc.identityhub.store.QueryPages.forEachPage;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.AUDIENCE;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.EXPIRATION_TIME;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.ISSUED_AT;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.ISSUER;
import static org.eclipse.edc.jwt.spi.JwtRegisteredClaimNames.SUBJECT;
import static org.eclipse.edc.spi.persistence.StateEntityStore.hasState;
import static org.eclipse.edc.spi.persistence.StateEntityStore.isNotPending;
import static org.eclipse.edc.spi.response.ResponseStatus.ERROR_RETRY;
import static org.eclipse.edc.spi.response.ResponseStatus.FATAL_ERROR;
import static org.eclipse.edc.spi.result.Result.failure;

/**
 * {@link CredentialRequestManager} that processes {@link HolderCredentialRequest}s in a state machine. A request in
 * {@link HolderRequestState#CREATED} is moved to {@link HolderRequestState#REQUESTING} and sent to the Credential
 * Request API of the Issuer, whose endpoint is taken from the Issuer's DID document. Once the Issuer accepted it, the
 * request waits in {@link HolderRequestState#REQUESTED} for its credentials, while a poller asks the Issuer for its
 * status. A request that fails for good, is rejected or times out ends in {@link HolderRequestState#ERROR}.
 */
public class CredentialRequestManagerImpl extends AbstractStateEntityManager<HolderCredentialRequest, HolderCredentialRequestStore>
        implements CredentialRequestManager {
    private static final int HTTP_CONFLICT = 409;
    private static final String UNKNOWN_ISSUER_PID = "";
    // the Issuer-assigned issuance process ID is used as a path segment of the status URL and is shown to the Holder
    private static final Pattern ISSUER_PID_PATTERN = Pattern.compile("[A-Za-z0-9._~:-]{1,256}");
    private static final String ISSUER_PID_PROPERTY = "issuerPid";
    private static final int STATUS_POLL_PAGE_SIZE = 100;
    private static final String STATUS_POLLER = "CredentialRequestStatusPoller";
    // each run of the status poller is delayed by up to this fraction of the interval at random
    private static final double STATUS_POLL_JITTER = 0.2;
    // a request is asked about its status at intervals of this fraction of the time it has been waiting for its credentials
    private static final long STATUS_POLL_BACKOFF_DIVISOR = 10;
    // when each pending request is due for its next status query. Only the status poller thread accesses it.
    private final Map<String, Long> nextStatusPoll = new HashMap<>();
    private ScheduledExecutorService statusPollScheduler;
    private DidResolverRegistry didResolverRegistry;
    private TypeTransformerRegistry dcpTypeTransformerRegistry;
    private JsonLd jsonLd;
    private EdcHttpClient httpClient;
    private ParticipantSecureTokenService secureTokenService;
    private TransactionContext transactionContext;
    private IdentityHubParticipantContextService participantContextService;
    private CredentialRequestConfiguration configuration;
    private boolean restrictIssuerEndpoints;
    private Set<String> allowedIssuerHosts = Set.of();

    private CredentialRequestManagerImpl() {

    }

    @WithSpan(value = "credential-request.initiate", kind = SpanKind.INTERNAL)
    @Override
    public ServiceResult<String> initiateRequest(String participantContextId, String issuerDid, String holderPid, List<RequestedCredential> requestedCredentials) {

        var traceContext = telemetry.getCurrentTraceContext();

        var newRequest = HolderCredentialRequest.Builder.newInstance()
                .id(holderPid)
                .issuerDid(issuerDid)
                .requestedCredentials(requestedCredentials)
                .participantContextId(participantContextId)
                .state(CREATED.code())
                .traceContext(traceContext)
                .build();

        return transactionContext.execute(() -> {
            if (findById(holderPid) != null) {
                return ServiceResult.conflict("Holder Credential Request with holderPid '%s' already exists".formatted(holderPid));
            }
            try {
                return ServiceResult.from(updateRequest(newRequest)).map(u -> holderPid);
            } catch (EdcPersistenceException e) {
                return ServiceResult.badRequest(e.getMessage());
            }
        });
    }

    @Override
    public @Nullable HolderCredentialRequest findById(String holderPid) {
        return transactionContext.execute(() -> store.findById(holderPid));
    }

    /**
     * Polls the Issuer's Credential Request Status API for requests that were accepted but not yet fulfilled. An
     * issuance can still fail on the Issuer side after it acknowledged the request, and the Holder would otherwise never
     * learn about it. A request that the Issuer reports as {@code REJECTED} is transitioned to
     * {@link HolderRequestState#ERROR}; anything else leaves it untouched so that it is polled again later.
     * <p>
     * Polling is disabled if the configured interval is not positive.
     */
    @Override
    public void start() {
        super.start();
        if (configuration.statusPollInterval() <= 0) {
            monitor.info("Polling the status of credential requests is disabled, so requests awaiting their credentials do not time out");
            return;
        }
        statusPollScheduler = executorInstrumentation.instrument(Executors.newSingleThreadScheduledExecutor(), STATUS_POLLER);
        scheduleStatusPoll();
    }

    @Override
    public void stop() {
        if (statusPollScheduler != null) {
            statusPollScheduler.shutdownNow();
        }
        super.stop();
    }

    @Override
    protected StateMachineManager.Builder configureStateMachineManager(StateMachineManager.Builder builder) {
        return builder
                .processor(processRequestsInState(CREATED, this::processCreated))
                .processor(processRequestsInState(REQUESTING, this::processRequesting));
    }

    /**
     * Records that the Issuer accepted a credential request by transitioning it to
     * {@link HolderRequestState#REQUESTED} and storing the Issuer-assigned issuance process ID.
     * <p>
     * Issuers might not disclose that ID when acknowledging a request, e.g. when a request for that ID already exists,
     * in which case {@link #UNKNOWN_ISSUER_PID} is passed here. An ID obtained from the earlier attempt is then retained, since
     * overwriting it would lose the only correlation the Holder has until the credentials are delivered.
     *
     * @param issuerPid  the issuance process ID as reported by the Issuer, or {@link #UNKNOWN_ISSUER_PID} if it did not
     *                   report one
     * @param newRequest the request that was sent to the Issuer
     */
    private StatusResult<Void> handleCredentialResponse(String issuerPid, HolderCredentialRequest newRequest) {
        var effectiveIssuerPid = UNKNOWN_ISSUER_PID.equals(issuerPid) && newRequest.getIssuerPid() != null
                ? newRequest.getIssuerPid()
                : issuerPid;
        return transitionRequested(newRequest, effectiveIssuerPid);
    }

    /**
     * Prepares the {@code CredentialRequestMessage} for the given request to the Issuer's Credential Request API,
     * authenticated with a freshly created Self-Issued ID token. It is sent by {@link #sendCredentialRequest(Request)}.
     * <p>
     * The request was persisted in {@link HolderRequestState#REQUESTING} before, so that an interruption cannot lose the
     * fact that the Issuer may already have received the message. Recovery, like a retry, re-enters this method with the
     * same {@code holderPid}, which lets the Issuer recognize the duplicate - see {@link #mapResponseAsIssuerPid(Response)}
     * for how that answer is interpreted.
     *
     * @param request  the request to send, in state {@link HolderRequestState#REQUESTING}
     * @param endpoint the base URL of the Issuer's Issuer Service, as resolved from its DID document
     * @return a StatusResult containing the HTTP request to send. Fails with {@link ResponseStatus#ERROR_RETRY} if the
     *         token could not be created, and with {@link ResponseStatus#FATAL_ERROR} if the message could not be assembled.
     */
    private StatusResult<Request> prepareCredentialRequest(HolderCredentialRequest request, String endpoint) {
        var issuerDid = request.getIssuerDid();
        var holderPid = request.getId();
        var requestedCredentials = request.getIdsAndFormats();

        // minting the token may fail for a moment, e.g. while the Vault is unavailable. Nothing was sent yet, so another
        // attempt is safe, and one that keeps failing still ends in ERROR once the retry limit is exhausted.
        var token = getAuthToken(request.getParticipantContextId(), issuerDid);
        if (token.failed()) {
            return StatusResult.failure(ERROR_RETRY, "Error creating the Self-Issued ID token: %s".formatted(token.getFailureDetail()));
        }
        // failing to assemble the message is a programming or configuration error, which another attempt would run
        // into just the same
        var httpRequest = createCredentialsRequest(token.getContent(), endpoint, holderPid, requestedCredentials);
        if (httpRequest.failed()) {
            return StatusResult.failure(FATAL_ERROR, httpRequest.getFailureDetail());
        }
        return StatusResult.success(httpRequest.getContent());
    }

    /**
     * Performs the HTTP exchange with the Issuer's Credential Request API asynchronously, so that the state machine goes
     * on with other requests while waiting for the Issuer. No transaction is open while the message is sent, so that
     * waiting for the Issuer does not hold a database connection, nor any locks. The lease on the request keeps other
     * runtimes from processing it in the meantime.
     * <p>
     * An Issuer that cannot be reached at all is reported as retryable, because that is precisely the temporary outage
     * another attempt is meant to ride out. The returned future never completes exceptionally.
     *
     * @return a future containing the Issuer-assigned issuance process ID, or {@link #UNKNOWN_ISSUER_PID} if the Issuer
     *         accepted the request without reporting one. This can happen if an issuance request already exists on the
     *         issuer side and HTTP 409 is returned. Fails with {@link ResponseStatus#ERROR_RETRY} if another attempt may
     *         succeed, i.e. unless the Issuer refused the request.
     */
    private CompletableFuture<StatusResult<String>> sendCredentialRequest(Request httpRequest) {
        try {
            return httpClient.executeAsync(httpRequest, List.of())
                    .thenApply(this::mapResponseAsIssuerPid)
                    .exceptionally(throwable -> StatusResult.failure(ERROR_RETRY, "Error sending DCP Credential Request: %s".formatted(causeMessage(throwable))));
        } catch (Exception e) {
            return CompletableFuture.completedFuture(StatusResult.failure(ERROR_RETRY, "Error sending DCP Credential Request: %s".formatted(e.getMessage())));
        }
    }

    private static String causeMessage(Throwable throwable) {
        return throwable instanceof CompletionException && throwable.getCause() != null ? throwable.getCause().getMessage() : throwable.getMessage();
    }

    private StatusResult<Void> transitionRequested(HolderCredentialRequest req, String issuerPid) {
        req.transitionRequested(issuerPid);
        return save(req);
    }

    private StatusResult<Void> transitionRetry(HolderCredentialRequest request) {
        request.transitionRetry();
        return save(request);
    }

    private StatusResult<Void> transitionError(HolderCredentialRequest request, String failureDetail) {
        request.transitionError(failureDetail);
        return save(request)
                .onSuccess(v -> monitor.warning("A Holder Credential Request has been transitioned to '%s': %s".formatted(ERROR, failureDetail)));
    }

    /**
     * Saves the request. That fails if the request was saved by someone else since it was read, e.g. by another runtime
     * that leased it after the lease of this one expired, or if someone else holds its lease. Callers act on the new
     * state only if the result succeeded.
     */
    private StatusResult<Void> save(HolderCredentialRequest request) {
        return StatusResult.from(updateRequest(request));
    }

    private StoreResult<Void> updateRequest(HolderCredentialRequest request) {
        return transactionContext.execute(() -> update(request));
    }

    private Processor processRequestsInState(HolderRequestState state, Function<HolderCredentialRequest, CompletableFuture<StatusResult<Void>>> function) {
        var filter = new Criterion[]{ hasState(state.code()), isNotPending() };
        return createProcessor(function, filter);
    }

    private ProcessorImpl<HolderCredentialRequest> createProcessor(Function<HolderCredentialRequest, CompletableFuture<StatusResult<Void>>> function, Criterion[] filter) {
        return ProcessorImpl.Builder.newInstance(() -> store.nextNotLeased(batchSize, filter), entityRetryProcessConfiguration, clock, monitor)
                .process(telemetry.contextPropagationMiddleware(function))
                .onNotProcessed(this::breakLease)
                .build();
    }

    /**
     * Processes a request in {@link HolderRequestState#CREATED} state by transitioning it to
     * {@link HolderRequestState#REQUESTING}. The message is only sent once that is persisted, see
     * {@link #processRequesting(HolderCredentialRequest)}.
     *
     * @return a CompletableFuture containing the result of processing the request.
     */
    private CompletableFuture<StatusResult<Void>> processCreated(HolderCredentialRequest holderCredentialRequest) {
        holderCredentialRequest.transitionRequesting();
        return CompletableFuture.completedFuture(save(holderCredentialRequest));
    }

    /**
     * Processes a request in {@link HolderRequestState#REQUESTING} state by sending it to the Issuer. Credential requests
     * that were interrupted before receiving the Issuer's response are in this state as well.
     * <p>
     * A failure that may resolve itself - an Issuer that is unreachable or answering 5xx, a DID document that cannot be
     * resolved for a moment, a token that cannot be minted, or any unexpected exception - leaves the request in its
     * current state, so that the state machine attempts it again with a growing delay. Only a failure that would recur
     * on every attempt, or one that outlives the retry limit, moves the request to {@link HolderRequestState#ERROR}.
     *
     * @return a CompletableFuture containing the result of processing the request.
     */
    private CompletableFuture<StatusResult<Void>> processRequesting(HolderCredentialRequest holderCredentialRequest) {
        monitor.debug("Processing '%s' request '%s'".formatted(holderCredentialRequest.stateAsString(), holderCredentialRequest.getHolderPid()));

        return telemetry.contextPropagationMiddleware(() -> entityRetryProcessFactory.<HolderCredentialRequest, Void>retryProcessor(holderCredentialRequest)
                .doProcess(Process.result("Resolve the Issuer's CredentialRequest endpoint", (request, unused) -> retryOnException(() -> getCredentialRequestEndpoint(request))))
                .doProcess(Process.result("Prepare the DCP CredentialRequestMessage", (request, endpoint) -> retryOnException(() -> prepareCredentialRequest(request, endpoint))))
                .doProcess(Process.futureResult("Send the DCP CredentialRequestMessage", (request, httpRequest) -> sendCredentialRequest(httpRequest)))
                .onSuccess((request, issuerPid) -> transactionContext.execute(() -> handleCredentialResponse(issuerPid, request)))
                .onFailure((request, throwable) -> transactionContext.execute(() -> transitionRetry(request)))
                .onFinalFailure((request, throwable) -> transactionContext.execute(() -> transitionError(request, throwable.getMessage())))
                .execute(), holderCredentialRequest).get();
    }

    /**
     * Runs a step of {@link #processRequesting(HolderCredentialRequest)}, reporting an exception it throws as a failure
     * another attempt may overcome, e.g. a database that is unavailable for a moment. The state machine would otherwise
     * move the request to {@link HolderRequestState#ERROR} at once.
     */
    private <T> StatusResult<T> retryOnException(Supplier<StatusResult<T>> step) {
        try {
            return step.get();
        } catch (Exception e) {
            return StatusResult.failure(ERROR_RETRY, "Unexpected error: %s".formatted(e.getMessage()));
        }
    }

    /**
     * send credential request message over DCP to the issuer endpoint
     *
     * @param token                    the token that should be used in the Authorization header of the DCP request
     * @param issuerRequestEndpointUrl the URL of the Issuer's Credential Request API endpoint
     * @param holderPid                the request ID property that will be attached to the request
     * @param idsAndFormats            a map of credential-object-id-to-format entries. The credential-type is the entry's key, the format is the entry's value
     * @return a Result containing the Issuer-assigned issuance process ID
     */
    private Result<Request> createCredentialsRequest(TokenRepresentation token, String issuerRequestEndpointUrl, String holderPid, List<RequestedCredential> idsAndFormats) {
        var rqMessage = CredentialRequestMessage.Builder.newInstance();
        rqMessage.holderPid(holderPid);

        idsAndFormats.forEach((rq) -> rqMessage.credential(new CredentialRequestSpecifier(rq.id())));

        var jsonObj = dcpTypeTransformerRegistry.transform(rqMessage.build(), JsonObject.class)
                .compose(json -> jsonLd.compact(json, DCP_SCOPE_V_1_0));

        return jsonObj.map(JsonObject::toString)
                .map(json -> new Request.Builder()
                        .url(issuerRequestEndpointUrl + "/credentials")
                        .post(RequestBody.create(json, MediaType.parse("application/json")))
                        .header("Authorization", "Bearer " + token.getToken())
                        .build());
    }

    /**
     * Asks the Issuer about every request that was accepted but not yet fulfilled. An issuance can still fail on the
     * Issuer side after it acknowledged the request, and the Holder would otherwise wait for credentials that will never
     * arrive.
     * <p>
     * This deliberately runs outside the state machine: leasing a request for the duration of the status call would
     * block the Issuer from delivering the credentials for that very request. Only a rejection or a timeout acquires the
     * request.
     * <p>
     * Every runtime polls, so a request is only asked about once it had time to be fulfilled, and less often the longer
     * it has been waiting, see {@link #isDueForStatusPoll(HolderCredentialRequest, long)}. A request that waits for longer
     * than its timeout is given up on.
     */
    private void pollPendingRequests() {
        try {
            var now = clock.millis();
            var pending = new HashSet<String>();
            var query = QuerySpec.Builder.newInstance()
                    .filter(Criterion.criterion("state", "=", REQUESTED.code()))
                    .build();
            forEachPage(query, STATUS_POLL_PAGE_SIZE, page -> transactionContext.execute(() -> store.query(page)), HolderCredentialRequest::getId,
                    requests -> requests.forEach(request -> {
                        pending.add(request.getId());
                        if (isOverdue(request)) {
                            giveUpOnOverdue(request);
                        } else if (isTracked(request) && isDueForStatusPoll(request, now)) {
                            pollStatus(request);
                        }
                    }));
            // requests that are no longer pending are not polled again
            nextStatusPoll.keySet().retainAll(pending);
        } catch (Exception e) {
            monitor.debug("Error while polling the Issuer for credential request states: %s".formatted(e.getMessage()));
        }
    }

    /**
     * Schedules the next run of the status poller, delayed at random by up to {@link #STATUS_POLL_JITTER} of the
     * interval, so that runtimes that started at the same time do not keep polling at the same time.
     */
    private void scheduleStatusPoll() {
        if (statusPollScheduler.isShutdown()) {
            return;
        }
        var interval = configuration.statusPollInterval();
        var delay = interval + ThreadLocalRandom.current().nextLong((long) (interval * STATUS_POLL_JITTER) + 1);
        statusPollScheduler.schedule(() -> {
            pollPendingRequests();
            scheduleStatusPoll();
        }, delay, MILLISECONDS);
    }

    /**
     * Whether the Issuer should be asked about the status of the request in this run. Most Issuers deliver the
     * credentials shortly after they accepted the request, so it is only asked about once it waited for the configured
     * minimum age. After that, the interval between two queries grows with the time the request has been waiting, from
     * the poll interval up to the configured maximum, as an issuance that is not done yet is unlikely to be done soon.
     * <p>
     * When the request is due, its next query is scheduled.
     */
    private boolean isDueForStatusPoll(HolderCredentialRequest request, long now) {
        var waiting = now - request.getStateTimestamp();
        if (waiting < configuration.statusPollMinAge() || nextStatusPoll.getOrDefault(request.getId(), 0L) > now) {
            return false;
        }
        var interval = configuration.statusPollInterval();
        var maxInterval = Math.max(configuration.statusPollMaxInterval(), interval);
        var pollInterval = Math.min(Math.max(waiting / STATUS_POLL_BACKOFF_DIVISOR, interval), maxInterval);
        nextStatusPoll.put(request.getId(), now + pollInterval);
        return true;
    }

    /**
     * Whether the status of the request can be queried, which requires the Issuer-assigned issuance process ID.
     */
    private boolean isTracked(HolderCredentialRequest request) {
        return request.getIssuerPid() != null && !request.getIssuerPid().isBlank();
    }

    /**
     * Gives up on a request whose credentials did not arrive within its timeout. Otherwise, the request would wait for its
     * credentials forever if the Issuer failed to issue them without saying so, and so would a credential it is meant to
     * renew. That includes requests whose status cannot be queried, because the Issuer did not report its issuance process
     * ID, e.g. an Issuer that answered a re-sent request with 409 and without a {@code Location} header. Those time out
     * sooner, as nothing tells the Holder that they are still under way.
     */
    private void giveUpOnOverdue(HolderCredentialRequest request) {
        transactionContext.execute(() -> {
            // the request is only acquired now: it may be held by an incoming credential delivery, in which case this
            // round is skipped
            var leased = store.findByIdAndLease(request.getId());
            if (leased.failed()) {
                monitor.debug("Could not acquire credential request '%s' to time it out: %s".formatted(request.getId(), leased.getFailureDetail()));
                return null;
            }
            var current = leased.getContent();
            if (current.stateAsEnum() != REQUESTED || !isOverdue(current)) {
                // the credentials arrived, or the request changed in the meantime
                store.breakLease(current);
                return null;
            }
            var reason = isTracked(current)
                    ? "No credentials were received for the request within %s".formatted(timeoutFor(current))
                    : ("No credentials were received for the request within %s, and its status cannot be queried, " +
                    "because the Issuer did not report its issuance process ID").formatted(timeoutFor(current));
            transitionError(current, reason);
            return null;
        });
    }

    private boolean isOverdue(HolderCredentialRequest request) {
        return clock.millis() - request.getStateTimestamp() > timeoutFor(request).toMillis();
    }

    private Duration timeoutFor(HolderCredentialRequest request) {
        return Duration.ofSeconds(isTracked(request) ? configuration.trackedTimeout() : configuration.untrackedTimeout());
    }

    private void pollStatus(HolderCredentialRequest request) {
        var endpoint = getCredentialRequestEndpoint(request);
        if (endpoint.failed()) {
            monitor.debug("Could not read the status of credential request '%s': %s".formatted(request.getId(), endpoint.getFailureDetail()));
            return;
        }
        getAuthToken(request.getParticipantContextId(), request.getIssuerDid())
                .map(token -> createStatusRequest(request, endpoint.getContent(), token))
                .compose(httpRequest -> httpClient.execute(httpRequest, this::mapResponseAsStatus))
                .onSuccess(status -> handleStatusResponse(status, request))
                .onFailure(f -> monitor.debug("Could not read the status of credential request '%s': %s".formatted(request.getId(), f.getFailureDetail())));
    }

    /**
     * Acts on the status the Issuer reports. Only a rejection is terminal and is recorded on the request; any other
     * status leaves it in {@link HolderRequestState#REQUESTED} to be polled again later.
     */
    private void handleStatusResponse(CredentialRequestStatus status, HolderCredentialRequest request) {
        if (status.getStatus() != CredentialRequestStatus.Status.REJECTED) {
            return;
        }
        transactionContext.execute(() -> {
            // the request is only acquired now: it may be held by an incoming credential delivery, in which case this
            // round is skipped and the rejection is picked up later
            var leased = store.findByIdAndLease(request.getId());
            if (leased.failed()) {
                monitor.debug("Could not acquire credential request '%s' to record the Issuer's rejection: %s"
                        .formatted(request.getId(), leased.getFailureDetail()));
                return null;
            }
            var current = leased.getContent();
            if (current.stateAsEnum() != HolderRequestState.REQUESTED) {
                // the credentials arrived in the meantime, so the rejection is stale
                store.breakLease(current);
                return null;
            }
            transitionError(current, "The Issuer rejected the credential request '%s'".formatted(request.getIssuerPid()));
            return null;
        });
    }

    private @NotNull Request createStatusRequest(HolderCredentialRequest request, String endpoint, TokenRepresentation token) {
        var url = requireNonNull(HttpUrl.parse(endpoint + "/requests")).newBuilder()
                .addPathSegment(request.getIssuerPid())
                .build();
        return new Request.Builder()
                .url(url)
                .get()
                .header("Authorization", "Bearer " + token.getToken())
                .build();
    }

    private Result<CredentialRequestStatus> mapResponseAsStatus(Response response) {
        try (var body = response.body()) {
            if (!response.isSuccessful()) {
                return failure("Error fetching the credential request status: code: '%s', message: '%s'".formatted(response.code(), response.message()));
            }
            try (var reader = Json.createReader(new StringReader(IssuerEndpoints.readBody(body)))) {
                return jsonLd.expand(reader.readObject())
                        .compose(expanded -> dcpTypeTransformerRegistry.transform(expanded, CredentialRequestStatus.class));
            }
        } catch (IOException e) {
            return failure("Error fetching the credential request status: %s".formatted(e.getMessage()));
        }
    }

    /**
     * Maps a {@link Response} to a result containing the Issuer-assigned issuance process ID. The Issuer conveys it in
     * the {@code Location} header, which points at the request-status resource, i.e. its last path segment is the ID.
     * Falls back to the response body for Issuers that return the ID there, see {@link #issuerPidFromBody(String)}.
     */
    private StatusResult<String> mapResponseAsIssuerPid(Response response) {
        try (var body = response.body()) {
            if (response.code() == HTTP_CONFLICT) {
                // The Issuer already tracks an issuance process for this holderPid, which happens when a request is re-sent
                // after having been interrupted, e.g. by a restart. It was accepted earlier, so this is not a failure. EDC
                // Issuers report the existing process in the Location header, like for a new one. Other Issuers may not, in
                // which case the request is given up on after a while, c.f. #giveUpOnOverdue
                monitor.debug("Issuer reports an already existing issuance process, treating the re-sent request as accepted");
                return StatusResult.success(ofNullable(issuerPidFromLocation(response)).orElse(UNKNOWN_ISSUER_PID));
            }
            if (response.isSuccessful()) {
                var issuerPid = issuerPidFromLocation(response);
                if (issuerPid != null) {
                    return StatusResult.success(issuerPid);
                }
                return StatusResult.success(ofNullable(issuerPidFromBody(IssuerEndpoints.readBody(body))).orElse(UNKNOWN_ISSUER_PID));
            } else {
                // an Issuer that refuses the request as it stands would refuse the identical retry just the same, whereas
                // a server-side error says nothing about the request and may well be gone by the next attempt
                var status = response.code() >= 400 && response.code() < 500 ? FATAL_ERROR : ERROR_RETRY;
                return StatusResult.failure(status, "Error sending DCP Credential Request: code: '%s', message: '%s', body: '%s'"
                        .formatted(response.code(), response.message(), IssuerEndpoints.readBody(body)));
            }
        } catch (IOException e) {
            return StatusResult.failure(ERROR_RETRY, "Error sending DCP Credential Request: code: '%s', message: '%s'"
                    .formatted(response.code(), response.message()));
        }
    }

    /**
     * Takes the Issuer-assigned issuance process ID from the {@code Location} header, which points at the request-status
     * resource, i.e. its last path segment is the ID. The {@code Location} may be relative to the request URL.
     *
     * @return the ID, or null if there is no {@code Location} header, or its last path segment is not a valid ID
     */
    private @Nullable String issuerPidFromLocation(Response response) {
        var location = response.header("Location");
        if (location == null || location.isBlank()) {
            return null;
        }
        var url = response.request().url().resolve(location.trim());
        if (url == null) {
            return null;
        }
        var segments = url.pathSegments();
        return validIssuerPid(segments.get(segments.size() - 1));
    }

    /**
     * Takes the Issuer-assigned issuance process ID from the response body, which is either a JSON object with an
     * {@code issuerPid} property, or the plain ID.
     *
     * @return the ID, or null if the body does not contain a valid ID
     */
    private @Nullable String issuerPidFromBody(String body) {
        var trimmed = body.trim();
        if (trimmed.startsWith("{")) {
            try (var reader = Json.createReader(new StringReader(trimmed))) {
                var json = reader.readObject();
                return json.get(ISSUER_PID_PROPERTY) instanceof JsonString issuerPid ? validIssuerPid(issuerPid.getString()) : null;
            } catch (JsonException e) {
                return null;
            }
        }
        return validIssuerPid(trimmed);
    }

    private @Nullable String validIssuerPid(String issuerPid) {
        if (ISSUER_PID_PATTERN.matcher(issuerPid).matches()) {
            return issuerPid;
        }
        monitor.debug("Ignoring the issuance process ID reported by the Issuer, because it is not a valid ID");
        return null;
    }

    /**
     * Fetches the authentication token from the SecureTokenService.
     *
     * @param participantContextId The ID of the participant context on behalf of which the token is generated
     * @param audience             the String used as {@code aud} claim
     * @return a JWT token that can be used to send DCP messages to the issuer
     */
    private Result<TokenRepresentation> getAuthToken(String participantContextId, String audience) {
        var now = clock.instant();
        return getParticipantContext(participantContextId)
                .map(participantContext -> Map.of(
                        ISSUED_AT, now.toString(),
                        AUDIENCE, audience,
                        ISSUER, participantContext.getDid(),
                        SUBJECT, participantContext.getDid(),
                        EXPIRATION_TIME, now.plus(5, ChronoUnit.MINUTES).toString())
                )
                .compose(siTokenClaims -> secureTokenService
                        .createToken(participantContextId, siTokenClaims, configuration.bearerAccessScope()));
    }

    private Result<IdentityHubParticipantContext> getParticipantContext(String participantContextId) {
        var result = participantContextService.getParticipantContext(participantContextId);
        if (result.failed()) {
            return failure("Invalid participant");
        }
        return Result.success(result.getContent());

    }

    /**
     * Extracts the {@code CredentialRequest} service endpoint from the DID document.
     *
     * @param request The request whose Issuer's DID document is resolved
     * @return A result containing the service endpoint. A DID that cannot be resolved may be unavailable for a moment, so
     *         that failure is retryable. A DID that no resolver supports, a document without such an endpoint, and, if
     *         Issuer endpoints are restricted, an endpoint that requests must not be sent to, see
     *         {@link IssuerEndpoints#check(String, Set)}, are terminal, as another attempt would fail just the same.
     */
    private StatusResult<String> getCredentialRequestEndpoint(HolderCredentialRequest request) {
        var issuerDid = request.getIssuerDid();
        // a DID that no resolver supports would not be resolved on a retry either
        if (!didResolverRegistry.isSupported(issuerDid)) {
            return StatusResult.failure(FATAL_ERROR, "The Issuer's DID '%s' is not supported by any DID resolver".formatted(issuerDid));
        }
        var didDocument = didResolverRegistry.resolve(issuerDid);
        if (didDocument.failed()) {
            // e.g. the host of the Issuer's DID document is unavailable for a moment
            return StatusResult.failure(ERROR_RETRY, didDocument.getFailureDetail());
        }
        var service = didDocument.getContent().getService().stream()
                .filter(s -> s.getType().equalsIgnoreCase(ISSUER_SERVICE_ENDPOINT_TYPE))
                .findAny();
        if (service.isEmpty()) {
            return StatusResult.failure(FATAL_ERROR, "The Issuer's DID Document does not contain any '%s' endpoint".formatted(ISSUER_SERVICE_ENDPOINT_TYPE));
        }
        var endpoint = service.get().getServiceEndpoint();
        if (restrictIssuerEndpoints) {
            // the HTTP client enforces this as well, checking it here only saves retrying a request that cannot succeed
            var check = IssuerEndpoints.check(endpoint, allowedIssuerHosts);
            if (check.failed()) {
                return StatusResult.failure(FATAL_ERROR, check.getFailureDetail());
            }
        }
        return StatusResult.success(endpoint);
    }

    public static class Builder
            extends AbstractStateEntityManager.Builder<HolderCredentialRequest, HolderCredentialRequestStore, CredentialRequestManagerImpl, Builder> {

        protected Builder(CredentialRequestManagerImpl service) {
            super(service);
        }

        public static Builder newInstance() {
            return new Builder(new CredentialRequestManagerImpl());
        }

        public Builder didResolverRegistry(DidResolverRegistry didResolverRegistry) {
            manager.didResolverRegistry = didResolverRegistry;
            return this;
        }

        public Builder typeTransformerRegistry(TypeTransformerRegistry typeTransformerRegistry) {
            manager.dcpTypeTransformerRegistry = typeTransformerRegistry;
            return this;
        }

        public Builder jsonLd(JsonLd jsonLd) {
            manager.jsonLd = jsonLd;
            return this;
        }

        public Builder httpClient(EdcHttpClient httpClient) {
            manager.httpClient = httpClient;
            return this;
        }

        public Builder secureTokenService(ParticipantSecureTokenService secureTokenService) {
            manager.secureTokenService = secureTokenService;
            return this;
        }

        public Builder participantContextService(IdentityHubParticipantContextService participantContextService) {
            manager.participantContextService = participantContextService;
            return this;
        }

        public Builder transactionContext(TransactionContext transactionContext) {
            manager.transactionContext = transactionContext;
            return this;
        }

        @Override
        public Builder self() {
            return this;
        }

        @Override
        public Builder monitor(Monitor monitor) {
            manager.monitor = monitor;
            return this;
        }

        @Override
        public Builder store(HolderCredentialRequestStore store) {
            manager.store = store;
            return this;
        }

        public Builder configuration(CredentialRequestConfiguration configuration) {
            manager.configuration = configuration;
            return this;
        }

        /**
         * Whether requests to an Issuer's endpoint may only be sent to public HTTPS hosts, unless they are
         * {@link #allowedIssuerHosts(Set) allow-listed}. The HTTP client must enforce the same restrictions, see
         * {@link IssuerEndpoints#restrict(okhttp3.OkHttpClient, Set)}.
         */
        public Builder restrictIssuerEndpoints(boolean restrictIssuerEndpoints) {
            manager.restrictIssuerEndpoints = restrictIssuerEndpoints;
            return this;
        }

        /**
         * The hosts that requests to an Issuer's endpoint may be sent to although they are not public HTTPS hosts, if
         * {@link #restrictIssuerEndpoints(boolean) Issuer endpoints are restricted}.
         */
        public Builder allowedIssuerHosts(Set<String> allowedIssuerHosts) {
            manager.allowedIssuerHosts = allowedIssuerHosts;
            return this;
        }

        @Override
        public CredentialRequestManagerImpl build() {
            super.build();
            requireNonNull(manager.didResolverRegistry);
            requireNonNull(manager.dcpTypeTransformerRegistry);
            requireNonNull(manager.jsonLd);
            requireNonNull(manager.httpClient);
            requireNonNull(manager.secureTokenService);
            requireNonNull(manager.transactionContext);
            requireNonNull(manager.participantContextService);
            return manager;
        }
    }
}
