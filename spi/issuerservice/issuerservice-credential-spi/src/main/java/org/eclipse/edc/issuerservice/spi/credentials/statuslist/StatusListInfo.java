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

package org.eclipse.edc.issuerservice.spi.credentials.statuslist;

import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.VerifiableCredentialResource;
import org.eclipse.edc.spi.result.Result;

/**
 * A StatusListInfo is a proxy object that transparently allows getting and setting the status flag of a status list credential.
 * This does not specify the status purpose, it merely gets and sets status bits on the status list credential.
 * <p>
 * So, if there are two status list credentials, one for "revocation", one for "suspension", then there would be two {@link StatusListInfo} instances.
 * <p>
 * {@link StatusListInfo} objects are created by a {@link StatusListInfoFactory}.
 */
public interface StatusListInfo {
    /**
     * Reads the status of the holder credential from the status list credential.
     *
     * @return the status purpose of the status list credential, e.g. {@code revocation}, if the status is set, null if
     *         it is not set, or a failure if the status list cannot be decoded
     */
    Result<String> getStatus();

    /**
     * Sets or clears the status of the holder credential in the status list credential. Only the object returned by
     * {@link #statusListCredential} is changed: the status list credential is neither signed again nor stored.
     *
     * @param status true to set the status, false to clear it
     * @return a failure if the status list cannot be decoded or encoded
     */
    Result<Void> setStatus(boolean status);

    /**
     * The status list credential that holds the status, including the changes made by {@link #setStatus}.
     */
    VerifiableCredentialResource statusListCredential();
}
