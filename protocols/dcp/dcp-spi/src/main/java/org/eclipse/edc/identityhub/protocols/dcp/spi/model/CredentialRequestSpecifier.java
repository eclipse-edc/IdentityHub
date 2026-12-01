/*
 *  Copyright (c) 2025 Metaform Systems Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems Inc. - initial API and implementation
 *
 */

package org.eclipse.edc.identityhub.protocols.dcp.spi.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Entry of the {@code credentials} array of a {@link CredentialRequestMessage}: identifies a requested credential by
 * the ID of its {@link CredentialObject}, which is serialized as {@code id}.
 */
public record CredentialRequestSpecifier(@JsonProperty(value = "id", required = true) String credentialObjectId) {

    /**
     * Checks that the credential object ID is set.
     */
    public boolean validate() {
        return credentialObjectId != null;
    }
}
