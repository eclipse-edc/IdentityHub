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

import org.eclipse.edc.issuerservice.spi.holder.model.Holder;
import org.eclipse.edc.spi.iam.ClaimToken;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * Context for a DCP request. Contains the {@link Holder} and the validated claims of the request, keyed by their source.
 *
 * @param claims      the validated claims. The claims of the Holder's Self-Issued ID token are stored under
 *                    {@code AttestationContext.SELF_ISSUED_TOKEN_CLAIMS}.
 * @param accessToken the access token the Holder supplied in the {@code token} claim of its Self-Issued ID token. It
 *                    grants access to the Holder's Credential Service and is {@code null} unless the Holder sent one.
 */
public record DcpRequestContext(Holder holder, Map<String, ClaimToken> claims, @Nullable String accessToken) {

}
