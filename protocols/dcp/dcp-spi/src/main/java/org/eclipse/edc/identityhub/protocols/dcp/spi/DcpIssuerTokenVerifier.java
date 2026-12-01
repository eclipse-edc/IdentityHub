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

package org.eclipse.edc.identityhub.protocols.dcp.spi;

import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.runtime.metamodel.annotation.ExtensionPoint;
import org.eclipse.edc.spi.iam.ClaimToken;
import org.eclipse.edc.spi.iam.TokenRepresentation;
import org.eclipse.edc.spi.result.Result;

/**
 * Validates Self-Issued ID tokens sent from an issuer upon receiving a {@code CredentialMessage}
 */

@ExtensionPoint
public interface DcpIssuerTokenVerifier {

    /**
     * Verifies the Self-Issued ID token that an Issuer sent to the Holder of the given participant context.
     *
     * @param participantContext the participant context of the addressed Holder
     * @return the claims of the verified token
     */
    Result<ClaimToken> verify(IdentityHubParticipantContext participantContext, TokenRepresentation tokenRepresentation);

    /**
     * Wraps the serialized token in a {@link TokenRepresentation} and verifies it.
     */
    default Result<ClaimToken> verify(IdentityHubParticipantContext participantContext, String token) {
        return verify(participantContext, TokenRepresentation.Builder.newInstance().token(token).build());
    }
}
