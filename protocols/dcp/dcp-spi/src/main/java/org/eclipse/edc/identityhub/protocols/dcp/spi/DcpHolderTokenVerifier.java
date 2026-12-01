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

import org.eclipse.edc.identityhub.protocols.dcp.spi.model.DcpRequestContext;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.runtime.metamodel.annotation.ExtensionPoint;
import org.eclipse.edc.spi.iam.TokenRepresentation;
import org.eclipse.edc.spi.result.ServiceResult;

/**
 * Service interface for validating the SI token received from a participant request.
 */

@ExtensionPoint
public interface DcpHolderTokenVerifier {

    /**
     * Verifies the Self-Issued ID token that a Holder sent to the Issuer of the given participant context.
     *
     * @param issuerContext the participant context of the addressed Issuer
     * @return the request context with the Holder that sent the token and the access token it carries, if any;
     *         unauthorized if the token is not valid or its sender is not accepted as Holder
     */
    ServiceResult<DcpRequestContext> verify(IdentityHubParticipantContext issuerContext, TokenRepresentation tokenRepresentation);

}
