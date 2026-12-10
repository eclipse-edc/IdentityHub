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
 *       Metaform Systems Inc. - status list managers per status list type
 *       Metaform Systems Inc. - deleting credentials, taking status list credentials offline
 *
 */

package org.eclipse.edc.issuerservice.credentials;

import org.eclipse.edc.iam.verifiablecredentials.spi.model.CredentialStatus;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredential;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialUsage;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.identityhub.spi.verifiablecredentials.store.CredentialStore;
import org.eclipse.edc.issuerservice.credentials.statuslist.bitstring.BitstringConstants;
import org.eclipse.edc.issuerservice.spi.credentials.CredentialStatusService;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListCredentialPublisher;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListInfo;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListInfoFactoryRegistry;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListManager;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListManagerRegistry;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.monitor.Monitor;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.ServiceResult;
import org.eclipse.edc.transaction.spi.TransactionContext;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.HashMap;

import static java.util.Optional.ofNullable;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;
import static org.eclipse.edc.spi.result.ServiceResult.badRequest;
import static org.eclipse.edc.spi.result.ServiceResult.from;
import static org.eclipse.edc.spi.result.ServiceResult.success;
import static org.eclipse.edc.spi.result.ServiceResult.unexpected;

/**
 * {@link CredentialStatusService} that assigns issued credentials an entry on the active status list credential of the
 * {@link StatusListManager} for their status list type, which the {@link StatusListManagerRegistry} holds. It reads and
 * changes the status of a credential through a {@link StatusListInfo}, created by the factory that the
 * {@link StatusListInfoFactoryRegistry} holds for the type of its {@code credentialStatus}.
 * Only revocation is supported: suspending and resuming throw an {@link UnsupportedOperationException}.
 */
public class CredentialStatusServiceImpl implements CredentialStatusService {
    private static final String PUBLISHED = "metadata.published";
    private static final int PAGE_SIZE = 100;
    private final CredentialStore credentialStore;
    private final TransactionContext transactionContext;
    private final Monitor monitor;
    private final StatusListInfoFactoryRegistry statusListInfoFactoryRegistry;
    private final StatusListManagerRegistry statusListManagerRegistry;
    private final StatusListCredentialPublisher statusListCredentialPublisher;

    public CredentialStatusServiceImpl(CredentialStore credentialStore, TransactionContext transactionContext, Monitor monitor,
                                       StatusListInfoFactoryRegistry statusListInfoFactoryRegistry, StatusListManagerRegistry statusListManagerRegistry,
                                       StatusListCredentialPublisher statusListCredentialPublisher) {
        this.credentialStore = credentialStore;
        this.transactionContext = transactionContext;
        this.monitor = monitor;
        this.statusListInfoFactoryRegistry = statusListInfoFactoryRegistry;
        this.statusListManagerRegistry = statusListManagerRegistry;
        this.statusListCredentialPublisher = statusListCredentialPublisher;
    }

    @Override
    public ServiceResult<VerifiableCredential> addCredential(String participantContextId, VerifiableCredential credential, String statusListType) {
        var managerResult = getManager(statusListType);
        if (managerResult.failed()) {
            return managerResult.mapFailure();
        }
        var statusListManager = managerResult.getContent();
        // reading the index and incrementing it happen in one transaction, during which the status list credential stays
        // locked: otherwise another runtime could hand out the same index to another credential
        return transactionContext.execute(() -> {
            var entryResult = statusListManager.getActiveCredential(participantContextId);
            if (entryResult.failed()) {
                return entryResult.mapFailure();
            }

            var entry = entryResult.getContent();
            var cred = credential.toBuilder()
                    .credentialStatus(entry.createCredentialStatus())
                    .build();
            // update the status list: increment index, possible create new credential
            return statusListManager.incrementIndex(entry).compose(v -> success(cred));
        });
    }

    @Override
    public ServiceResult<Void> revokeCredential(String participantContextId, String holderCredentialId) {
        try {
            return transactionContext.execute(() -> {

                var revocationStatus = getCredential(participantContextId, holderCredentialId)
                        .compose(this::getRevocationStatus);
                if (revocationStatus.failed()) {
                    return revocationStatus.mapFailure();
                }
                // the status list of the credential may be of another type than those of new credentials
                var statusListType = revocationStatus.getContent().type();

                var result = createInfo(revocationStatus.getContent());
                if (result.failed()) {
                    return result.mapFailure();
                }
                var revocationInfo = result.getContent();

                var status = revocationInfo.getStatus();
                if (status.failed()) {
                    return unexpected(status.getFailureDetail());
                }

                if (BitstringConstants.REVOCATION.equalsIgnoreCase(status.getContent())) {
                    monitor.info("Revocation not necessary, credential is already revoked.");
                    return success();
                }

                var setStatusResult = revocationInfo.setStatus(true);
                if (setStatusResult.failed()) {
                    return unexpected(setStatusResult.getFailureDetail());
                }

                return updateStatusCredential(statusListType, revocationInfo.statusListCredential())
                        .compose(updatedStatusListCredential -> getCredential(participantContextId, holderCredentialId)
                                .onSuccess(VerifiableCredentialResource::revoke)
                                .compose(userCredential -> update(updatedStatusListCredential, userCredential))
                                .compose(v -> publish(updatedStatusListCredential))
                        );
            });
        } catch (UpdateFailedException e) {
            return e.failure();
        }
    }

    @Override
    public ServiceResult<Void> suspendCredential(String participantContextId, String credentialId, @Nullable String reason) {
        throw new UnsupportedOperationException("Not supported by this implementation.");
    }

    @Override
    public ServiceResult<Void> resumeCredential(String participantContextId, String credentialId, @Nullable String reason) {
        throw new UnsupportedOperationException("Not supported by this implementation.");
    }

    @Override
    public ServiceResult<String> getCredentialStatus(String participantContextId, String credentialId) {
        return transactionContext.execute(() -> getCredential(participantContextId, credentialId)
                .compose(this::getRevocationInfo)
                .compose(r -> from(r.getStatus())));
    }

    @Override
    public ServiceResult<Collection<VerifiableCredentialResource>> queryCredentials(QuerySpec query) {
        return ServiceResult.from(credentialStore.query(query));
    }

    @Override
    public ServiceResult<VerifiableCredentialResource> getCredentialById(String participantContextId, String credentialId) {
        return getCredential(participantContextId, credentialId);
    }

    @Override
    public ServiceResult<Void> deleteCredential(String participantContextId, String credentialId) {
        try {
            return transactionContext.execute(() -> getCredential(participantContextId, credentialId)
                    .compose(credential -> {
                        var usage = credential.getUsage();
                        if (usage != CredentialUsage.StatusList) {
                            // records of issued credentials and credentials the participant context holds are not deleted here
                            return ServiceResult.badRequest("Credential '%s' cannot be deleted: only status list credentials can be deleted, but its usage is '%s'."
                                    .formatted(credentialId, usage));
                        }
                        unpublish(credential);
                        return from(credentialStore.deleteById(participantContextId, credentialId));
                    }));
        } catch (UpdateFailedException e) {
            return e.failure();
        }
    }

    @Override
    public ServiceResult<Void> unpublishStatusListCredentials(String participantContextId) {
        // unpublished credentials do not match the query anymore, so each page is read from the start
        var query = queryByParticipantContextId(participantContextId)
                .filter(new Criterion("usage", "=", CredentialUsage.StatusList.toString()))
                .filter(new Criterion(PUBLISHED, "=", true))
                .limit(PAGE_SIZE)
                .build();
        try {
            return transactionContext.execute(() -> {
                Collection<VerifiableCredentialResource> page;
                do {
                    var result = credentialStore.query(query);
                    if (result.failed()) {
                        throw new UpdateFailedException(from(result).mapEmpty());
                    }
                    page = result.getContent();
                    page.forEach(this::unpublish);
                } while (page.size() == PAGE_SIZE);
                return success();
            });
        } catch (UpdateFailedException e) {
            return e.failure();
        }
    }

    /**
     * Takes a status list credential offline: it is marked as not published, which is what the local publisher goes by,
     * and withdrawn by the publisher. Throws an {@link UpdateFailedException} if that fails, so that the surrounding
     * transaction is rolled back.
     */
    private void unpublish(VerifiableCredentialResource statusListCredential) {
        var metadata = new HashMap<>(statusListCredential.getMetadata());
        metadata.put("published", false);
        update(statusListCredential.toBuilder().metadata(metadata).build());

        var result = statusListCredentialPublisher.unpublish(statusListCredential);
        if (result.failed()) {
            throw new UpdateFailedException(unexpected("Could not unpublish status list credential '%s': %s"
                    .formatted(statusListCredential.getId(), result.getFailureDetail())));
        }
    }

    /**
     * Writes the given credentials, which together make up one status change. If one of them cannot be written, the ones
     * written before must not be committed on their own: otherwise e.g. the status list could report a credential as
     * revoked while the issuer's record of it does not. The surrounding transaction only rolls back when an exception is
     * thrown, so this throws an {@link UpdateFailedException} instead of returning a failure.
     */
    private ServiceResult<Void> update(VerifiableCredentialResource... credentials) {
        for (var credential : credentials) {
            var result = credentialStore.update(credential);
            if (result.failed()) {
                throw new UpdateFailedException(ServiceResult.from(result));
            }
        }
        return success();
    }

    /**
     * Publishes the updated status list credential, so that the revocation can be verified. It keeps the URL it was
     * published at first, because the holder credentials refer to it. If it cannot be published, the revocation is rolled
     * back by throwing an {@link UpdateFailedException}, c.f. {@link #update(VerifiableCredentialResource...)}.
     */
    private ServiceResult<Void> publish(VerifiableCredentialResource statusListCredential) {
        var result = statusListCredentialPublisher.publish(statusListCredential);
        if (result.failed()) {
            throw new UpdateFailedException(unexpected("Could not publish status list credential '%s': %s"
                    .formatted(statusListCredential.getId(), result.getFailureDetail())));
        }
        return success();
    }

    private ServiceResult<VerifiableCredentialResource> getCredential(String participantContextId, String credentialId) {
        return credentialStore.findById(participantContextId, credentialId).flatMap(ServiceResult::from);
    }

    /**
     * updates the status list credential with the new bitstring. For this, the status list credential is converted into
     * a JWT and signed with the private key.
     */
    private ServiceResult<VerifiableCredentialResource> updateStatusCredential(String statusListType, VerifiableCredentialResource credentialResource) {
        // signing it again renews its validity, and extends a status list that is shorter than configured
        return getManager(statusListType).compose(manager -> manager.renew(credentialResource));
    }

    private ServiceResult<StatusListManager> getManager(String statusListType) {
        return ofNullable(statusListManagerRegistry.getManager(statusListType))
                .map(ServiceResult::success)
                .orElseGet(() -> unexpected("No StatusListManager found for status list type '%s'".formatted(statusListType)));
    }

    private ServiceResult<StatusListInfo> getRevocationInfo(VerifiableCredentialResource resource) {
        return getRevocationStatus(resource).compose(this::createInfo);
    }

    private ServiceResult<CredentialStatus> getRevocationStatus(VerifiableCredentialResource resource) {
        return resource.getVerifiableCredential().credential().getCredentialStatus().stream()
                .filter(st -> st.additionalProperties().values().stream().anyMatch(v -> v.toString().endsWith(BitstringConstants.REVOCATION)))
                .findFirst()
                .map(ServiceResult::success)
                .orElseGet(() -> badRequest("Credential did not contain a credentialStatus object with 'statusPurpose = revocation'"));
    }

    private ServiceResult<StatusListInfo> createInfo(CredentialStatus status) {
        return ofNullable(statusListInfoFactoryRegistry.getInfoFactory(status.type()))
                .map(statusListInfoServiceResult -> statusListInfoServiceResult.create(status))
                .orElseGet(() -> badRequest("No StatusList implementation for type '%s' found.".formatted(status.type())));
    }

    /**
     * Rolls back a status change that could not be written completely, and carries its failure out of the transaction.
     */
    private static class UpdateFailedException extends EdcException {
        private final ServiceResult<Void> failure;

        UpdateFailedException(ServiceResult<Void> failure) {
            super(failure.getFailureDetail());
            this.failure = failure;
        }

        ServiceResult<Void> failure() {
            return failure;
        }
    }
}
