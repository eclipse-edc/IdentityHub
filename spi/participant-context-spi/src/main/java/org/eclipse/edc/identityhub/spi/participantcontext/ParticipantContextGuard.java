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
import org.eclipse.edc.spi.result.ServiceResult;

/**
 * Decides whether a participant context may be created or deleted. Guards are asked before anything is changed, so that
 * a refused request leaves no trace, e.g. no key material, no unpublished DID document. Register guards with the
 * {@link ParticipantContextGuardRegistry}.
 */
public interface ParticipantContextGuard {

    /**
     * Checks whether a participant context may be created from the manifest.
     *
     * @param manifest the manifest of the participant context that is about to be created
     * @return success if it may be created, otherwise the failure the request is answered with
     */
    default ServiceResult<Void> canCreate(ParticipantManifest manifest) {
        return ServiceResult.success();
    }

    /**
     * Checks whether the participant context may be deleted.
     *
     * @param participantContext the participant context that is about to be deleted
     * @return success if it may be deleted, otherwise the failure the request is answered with
     */
    default ServiceResult<Void> canDelete(IdentityHubParticipantContext participantContext) {
        return ServiceResult.success();
    }
}
