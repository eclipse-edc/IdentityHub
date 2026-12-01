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

package org.eclipse.edc.issuerservice.spi.issuance.model;

import java.util.Arrays;

/**
 * The states that an {@link IssuanceProcess} goes through, each with the code that is kept as the state of the process.
 */
public enum IssuanceProcessStates {
    SUBMITTED(50),
    /**
     * The credential request was accepted. The credentials are generated and recorded by the Issuer in this state.
     */
    APPROVED(100),
    /**
     * The credentials are recorded by the Issuer and are being delivered to the Holder.
     */
    DELIVERING(150),
    /**
     * The credentials were delivered to the Holder. Terminal state.
     */
    DELIVERED(200),
    /**
     * The process has failed, and the Holder is being notified of that.
     */
    REJECTING(250),
    /**
     * The process has failed, and the Holder was notified, or notifying it was given up. Terminal state.
     */
    ERRORED(300);

    private final int code;

    IssuanceProcessStates(int code) {
        this.code = code;
    }

    /**
     * Resolves the state with the given code.
     *
     * @return the state, or null if no state has that code
     */
    public static IssuanceProcessStates from(int code) {
        return Arrays.stream(values()).filter(ips -> ips.code == code).findFirst().orElse(null);
    }

    public int code() {
        return code;
    }
}
