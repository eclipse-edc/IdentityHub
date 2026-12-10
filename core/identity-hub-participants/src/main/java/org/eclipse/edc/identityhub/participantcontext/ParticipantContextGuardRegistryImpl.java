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

package org.eclipse.edc.identityhub.participantcontext;

import org.eclipse.edc.identityhub.spi.participantcontext.ParticipantContextGuard;
import org.eclipse.edc.identityhub.spi.participantcontext.ParticipantContextGuardRegistry;
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.spi.result.ServiceResult;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * Asks the guards in the order in which they were registered, and stops at the first one that objects.
 */
public class ParticipantContextGuardRegistryImpl implements ParticipantContextGuardRegistry {
    private final List<ParticipantContextGuard> guards = new CopyOnWriteArrayList<>();

    @Override
    public void register(ParticipantContextGuard guard) {
        guards.add(guard);
    }

    @Override
    public ServiceResult<Void> canCreate(ParticipantManifest manifest) {
        return firstFailure(guard -> guard.canCreate(manifest));
    }

    @Override
    public ServiceResult<Void> canDelete(IdentityHubParticipantContext participantContext) {
        return firstFailure(guard -> guard.canDelete(participantContext));
    }

    private ServiceResult<Void> firstFailure(Function<ParticipantContextGuard, ServiceResult<Void>> check) {
        return guards.stream()
                .map(check)
                .filter(ServiceResult::failed)
                .findFirst()
                .orElseGet(ServiceResult::success);
    }
}
