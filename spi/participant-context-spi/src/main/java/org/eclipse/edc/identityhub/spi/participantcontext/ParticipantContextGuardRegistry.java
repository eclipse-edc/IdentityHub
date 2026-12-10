/*
 *  Copyright (c) 2026 Metaform Systems Inc.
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

package org.eclipse.edc.identityhub.spi.participantcontext;

import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.runtime.metamodel.annotation.ExtensionPoint;
import org.eclipse.edc.spi.result.ServiceResult;

/**
 * Holds the {@link ParticipantContextGuard}s that the {@link IdentityHubParticipantContextService} asks before it
 * creates or deletes a participant context.
 */
@ExtensionPoint
public interface ParticipantContextGuardRegistry {

    /**
     * Registers a guard. All registered guards must agree for a participant context to be created or deleted.
     */
    void register(ParticipantContextGuard guard);

    /**
     * Asks the registered guards whether a participant context may be created from the manifest.
     *
     * @return success if no guard objects, otherwise the failure of the first guard that objects
     */
    ServiceResult<Void> canCreate(ParticipantManifest manifest);

    /**
     * Asks the registered guards whether the participant context may be deleted.
     *
     * @return success if no guard objects, otherwise the failure of the first guard that objects
     */
    ServiceResult<Void> canDelete(IdentityHubParticipantContext participantContext);
}
