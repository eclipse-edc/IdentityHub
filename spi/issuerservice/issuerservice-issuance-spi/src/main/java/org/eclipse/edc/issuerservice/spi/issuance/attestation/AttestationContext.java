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

package org.eclipse.edc.issuerservice.spi.issuance.attestation;

import org.eclipse.edc.issuerservice.spi.holder.model.Holder;
import org.eclipse.edc.spi.iam.ClaimToken;
import org.jetbrains.annotations.Nullable;

/**
 * Provides access to context data for attestation evaluation.
 */
public interface AttestationContext {

    /**
     * Key of the validated claims of the Holder's Self-Issued ID token. They include the access token to the Holder's
     * Credential Service, if the Holder supplied one.
     */
    String SELF_ISSUED_TOKEN_CLAIMS = "selfIssuedTokenClaims";

    /**
     * Returns validated token claims for the current request.
     *
     * @param type the key of the claims, for example {@link #SELF_ISSUED_TOKEN_CLAIMS}
     * @return the claims, or {@code null} if there are none for that key
     */
    @Nullable
    ClaimToken getClaimToken(String type);

    /**
     * Returns the participant ID associated with the current request.
     */
    String participantContextId();

    /**
     * Returns the holder associated with the current request
     *
     * @return the holder
     */
    Holder holder();

}
