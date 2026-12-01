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

package org.eclipse.edc.identityhub.spi.verifiablecredentials.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.eclipse.edc.iam.verifiablecredentials.spi.model.VerifiableCredentialContainer;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityResource;
import org.eclipse.edc.policy.model.Policy;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VcStatus.EXPIRED;
import static org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VcStatus.REVOKED;
import static org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VcStatus.SUSPENDED;

/**
 * Represents a Verifiable Credential Resource.
 * The Verifiable Credential Resource extends the Identity Resource class and adds additional properties specific to verifiable credentials,
 * specifically the issuance and re-issuance policies as well as a representation of the VC
 */
public class VerifiableCredentialResource extends IdentityResource {

    /**
     * Metadata key holding the ID of the {@code CredentialObject} this credential was requested with. Links a stored
     * credential back to the Issuer's credential offering, e.g. for automatic re-issuance.
     */
    public static final String METADATA_CREDENTIAL_OBJECT_ID = "credentialObjectId";

    /**
     * Metadata key holding the ID of the credential that superseded this one. Set when a re-issued credential is delivered,
     * marking this resource as permanently out of use regardless of its own validity dates.
     */
    public static final String METADATA_SUPERSEDED_BY = "supersededBy";

    /**
     * Metadata key holding the ID of the {@code HolderCredentialRequest} that is currently renewing this credential.
     * Links a credential parked in {@link VcStatus#REQUESTED} to the request it waits for, so that a renewal which never
     * completes can be told apart from one that is still under way.
     */
    public static final String METADATA_RENEWAL_REQUEST_ID = "renewalRequestId";

    /**
     * Metadata key holding why the last renewal of this credential did not complete. Set when a renewal request ends
     * without delivering a replacement, and cleared when a new renewal is started.
     */
    public static final String METADATA_RENEWAL_ERROR = "renewalError";

    /**
     * Metadata key holding how many renewals of this credential in a row ended without delivering a replacement. Each
     * one doubles the time until the next renewal is started, c.f. {@link #METADATA_RENEWAL_NOT_BEFORE}. Cleared when a
     * renewal request is fulfilled.
     */
    public static final String METADATA_RENEWAL_FAILURES = "renewalFailures";

    /**
     * Metadata key holding the earliest time, in milliseconds since the epoch, at which the next renewal of this
     * credential may be started, after the last one ended without delivering a replacement. Cleared when a renewal
     * request is fulfilled.
     */
    public static final String METADATA_RENEWAL_NOT_BEFORE = "renewalNotBefore";

    /**
     * Metadata key holding the ID of the issuance process that issued this credential. Set on the Issuer's
     * {@link CredentialUsage#IssuanceTracking} record, which is stored before the credential is delivered, so that a
     * delivery that has to be repeated delivers the same credential again instead of a new one.
     */
    public static final String METADATA_ISSUANCE_PROCESS_ID = "issuanceProcessId";

    private Map<String, Object> metadata = new HashMap<>();
    private int state;
    private Instant timeOfLastStatusUpdate;
    private Policy issuancePolicy;
    private Policy reissuancePolicy;
    private VerifiableCredentialContainer verifiableCredential;
    private CredentialUsage usage = CredentialUsage.Holder;

    private VerifiableCredentialResource() {

    }

    /**
     * Holds metadata about a credential, for example could hold data if the credential is a status list credential
     */
    public Map<String, Object> getMetadata() {
        return metadata;
    }

    public int getState() {
        return state;
    }

    @JsonIgnore
    public VcStatus getStateAsEnum() {
        return VcStatus.from(state);
    }

    @Deprecated(since = "0.11.0")
    public Policy getIssuancePolicy() {
        return issuancePolicy;
    }

    @Deprecated(since = "0.11.0")
    public Policy getReissuancePolicy() {
        return reissuancePolicy;
    }

    @JsonIgnore
    public boolean isExpired() {
        return EXPIRED.code() == state;
    }

    @JsonIgnore
    public boolean isRevoked() {
        return REVOKED.code() == state;
    }

    @JsonIgnore
    public boolean isSuspended() {
        return SUSPENDED.code() == state;
    }

    /**
     * Whether this credential was replaced by a re-issued one. A superseded credential must no longer be used in DCP
     * interactions, no matter what its own validity dates say.
     */
    @JsonIgnore
    public boolean isSuperseded() {
        return metadata != null && metadata.containsKey(METADATA_SUPERSEDED_BY);
    }

    /**
     * Sets the state to {@link VcStatus#SUSPENDED}, see {@link #setCredentialStatus}.
     */
    public void suspend() {
        setCredentialStatus(SUSPENDED);
    }

    /**
     * Sets the state to {@link VcStatus#EXPIRED}, see {@link #setCredentialStatus}.
     */
    public void setExpired() {
        setCredentialStatus(EXPIRED);
    }

    /**
     * Sets the state to {@link VcStatus#REVOKED}, see {@link #setCredentialStatus}.
     */
    public void revoke() {
        setCredentialStatus(REVOKED);
    }

    public VerifiableCredentialContainer getVerifiableCredential() {
        return verifiableCredential;
    }

    public Instant getTimeOfLastStatusUpdate() {
        return timeOfLastStatusUpdate;
    }


    /**
     * Sets the state to the given status and records the current system time as the time of the last status update. The
     * current state is not checked, any status can be set.
     */
    public void setCredentialStatus(VcStatus status) {
        state = status.code();
        timeOfLastStatusUpdate = Instant.now();
    }

    /**
     * Returns a builder that wraps this instance, not a copy: everything set on the builder changes this resource.
     */
    public Builder toBuilder() {
        return new Builder(this);
    }

    public CredentialUsage getUsage() {
        return usage;
    }

    @Override
    public String toString() {
        return "VerifiableCredentialResource{" +
                "usage=" + usage +
                ", state=" + state +
                ", timeOfLastStatusUpdate=" + timeOfLastStatusUpdate +
                ", issuancePolicy=" + issuancePolicy +
                ", reissuancePolicy=" + reissuancePolicy +
                ", verifiableCredential=" + verifiableCredential +
                ", metadata=" + metadata +
                '}';
    }

    public static class Builder extends IdentityResource.Builder<VerifiableCredentialResource, Builder> {

        protected Builder(VerifiableCredentialResource resource) {
            super(resource);
        }

        public static Builder newInstance() {
            return new Builder(new VerifiableCredentialResource());
        }

        /**
         * Initializes a new {@link VerifiableCredentialResource} intended for use as {@link CredentialUsage#Holder}.
         */
        public static Builder newHolder() {
            var resource = new VerifiableCredentialResource();
            resource.usage = CredentialUsage.Holder;
            return new Builder(resource);
        }

        /**
         * Initializes a new {@link VerifiableCredentialResource} intended for use as {@link CredentialUsage#StatusList}.
         */
        public static Builder newStatusList() {
            var resource = new VerifiableCredentialResource();
            resource.usage = CredentialUsage.StatusList;
            return new Builder(resource);
        }

        /**
         * Initializes a new {@link VerifiableCredentialResource} intended for use as {@link CredentialUsage#IssuanceTracking}.
         */
        public static Builder newIssuanceTracker() {
            var resource = new VerifiableCredentialResource();
            resource.usage = CredentialUsage.IssuanceTracking;
            return new Builder(resource);
        }

        public Builder state(VcStatus state) {
            entity.state = state.code();
            return self();
        }

        public Builder issuancePolicy(Policy issuancePolicy) {
            entity.issuancePolicy = issuancePolicy;
            return self();
        }

        public Builder reissuancePolicy(Policy reissuancePolicy) {
            entity.reissuancePolicy = reissuancePolicy;
            return self();
        }

        public Builder metadata(Map<String, Object> metadata) {
            entity.metadata = metadata;
            return self();
        }

        public Builder metadata(String key, Object value) {
            entity.metadata.put(key, value);
            return self();
        }

        public Builder credential(VerifiableCredentialContainer credential) {
            entity.verifiableCredential = credential;
            return self();
        }

        public Builder usage(CredentialUsage usage) {
            entity.usage = usage;
            return self();
        }

        @Override
        public Builder self() {
            return this;
        }

        @Override
        public VerifiableCredentialResource build() {
            if (entity.state == 0) {
                entity.state = VcStatus.INITIAL.code();
            }
            return super.build();
        }
    }
}
