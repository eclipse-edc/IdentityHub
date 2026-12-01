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

package org.eclipse.edc.identityhub.protocols.dcp.spi.model;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

import static java.util.Objects.requireNonNull;

/**
 * DCP {@code CredentialMessage}, which an Issuer sends to the Storage API of a Holder in response to a credential
 * request. It either delivers the issued credentials ({@link #STATUS_ISSUED}) or reports that the request was rejected
 * ({@link #STATUS_REJECTED}). {@code holderPid} and {@code issuerPid} identify the request on either side.
 */
public class CredentialMessage {
    public static final String TYPE_TERM = "type";
    public static final String CREDENTIALS_TERM = "credentials";
    public static final String ISSUER_PID_TERM = "issuerPid";
    public static final String HOLDER_PID_TERM = "holderPid";
    public static final String STATUS_TERM = "status";
    public static final String REJECTION_REASON_TERM = "rejectionReason";
    public static final String CREDENTIAL_MESSAGE_TERM = "CredentialMessage";
    public static final String STATUS_ISSUED = "ISSUED";
    public static final String STATUS_REJECTED = "REJECTED";
    private static final List<String> ALLOWED_STATUS = List.of(STATUS_ISSUED, STATUS_REJECTED);

    private Collection<CredentialContainer> credentials = new ArrayList<>();
    private String issuerPid;
    private String holderPid;
    private String status;
    private String rejectionReason;

    public String getStatus() {
        return status;
    }

    public Collection<CredentialContainer> getCredentials() {
        return credentials;
    }

    public String getIssuerPid() {
        return issuerPid;
    }

    public String getHolderPid() {
        return holderPid;
    }

    /**
     * Why the Issuer rejected the request. Only carried on {@link #STATUS_REJECTED} messages, and {@code null} even
     * then unless the Issuer supplied one.
     */
    @Nullable
    public String getRejectionReason() {
        return rejectionReason;
    }

    public static final class Builder {
        private final CredentialMessage credentialMessage;

        private Builder(CredentialMessage credentialMessage) {
            this.credentialMessage = credentialMessage;
        }

        public static Builder newInstance() {
            return new Builder(new CredentialMessage());
        }

        public Builder credentials(Collection<CredentialContainer> credentials) {
            this.credentialMessage.credentials = credentials;
            return this;
        }

        public Builder credential(CredentialContainer credential) {
            this.credentialMessage.credentials.add(credential);
            return this;
        }

        public Builder issuerPid(String issuerPid) {
            this.credentialMessage.issuerPid = issuerPid;
            return this;
        }

        public Builder holderPid(String holderPid) {
            this.credentialMessage.holderPid = holderPid;
            return this;
        }

        public Builder status(String status) {
            this.credentialMessage.status = status;
            return this;
        }

        public Builder rejectionReason(String rejectionReason) {
            this.credentialMessage.rejectionReason = rejectionReason;
            return this;
        }

        public CredentialMessage build() {
            requireNonNull(credentialMessage.issuerPid, "issuerPid");
            requireNonNull(credentialMessage.holderPid, "holderPid");
            requireNonNull(credentialMessage.status, "status");

            // the status is accepted in any case, but kept in the form of the constants, so that it can be compared with them
            var status = credentialMessage.status.toUpperCase(Locale.ROOT);
            if (!ALLOWED_STATUS.contains(status)) {
                throw new IllegalArgumentException("Invalid status value! Expected %s but got %s".formatted(ALLOWED_STATUS, credentialMessage.status));
            }
            credentialMessage.status = status;
            return credentialMessage;
        }
    }
}
