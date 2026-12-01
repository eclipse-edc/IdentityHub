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

package org.eclipse.edc.identityhub.spi.participantcontext;

import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.spi.result.ServiceResult;

/**
 * The STS Account provisioner listens for certain events in an IdentityHub, for example {@link org.eclipse.edc.identityhub.spi.participantcontext.events.ParticipantContextCreated}
 * and performs related actions such as creating, updating or deleting STS Accounts.
 */
public interface StsAccountProvisioner {
    /**
     * Key of the additional property of a {@link ParticipantManifest} that holds the vault alias of the STS client
     * secret, not the secret itself. See {@link ParticipantManifest#clientSecretAlias}.
     */
    String CLIENT_SECRET_PROPERTY = "clientSecret";

    /**
     * Creates the STS account of a participant context, generates its client secret and stores the secret in the vault
     * under {@link ParticipantManifest#clientSecretAlias}.
     *
     * @return the client ID, which is the DID of the manifest, and the client secret, or a failure if the account could
     *         not be created or the secret could not be stored
     */
    ServiceResult<AccountCredentials> create(ParticipantManifest manifest);

    /**
     * Replaces the client secret of the STS account of a participant context with a new, random one. The new secret is
     * stored under the same alias as the old one.
     *
     * @param participantContextId the ID of the participant context
     * @return the new client secret, or a failure, e.g. if the participant context has no STS account
     */
    ServiceResult<String> regenerateClientSecret(String participantContextId);
}
