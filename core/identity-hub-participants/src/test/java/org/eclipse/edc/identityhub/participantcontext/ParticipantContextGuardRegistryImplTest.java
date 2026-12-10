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
import org.eclipse.edc.identityhub.spi.participantcontext.model.IdentityHubParticipantContext;
import org.eclipse.edc.identityhub.spi.participantcontext.model.ParticipantManifest;
import org.eclipse.edc.spi.result.ServiceResult;
import org.junit.jupiter.api.Test;

import static org.eclipse.edc.junit.assertions.AbstractResultAssert.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ParticipantContextGuardRegistryImplTest {
    private final ParticipantContextGuardRegistryImpl registry = new ParticipantContextGuardRegistryImpl();
    private final ParticipantManifest manifest = mock();
    private final IdentityHubParticipantContext participantContext = mock();

    @Test
    void shouldSucceed_whenNoGuardIsRegistered() {
        assertThat(registry.canCreate(manifest)).isSucceeded();
        assertThat(registry.canDelete(participantContext)).isSucceeded();
    }

    @Test
    void shouldSucceed_whenGuardDoesNotOverrideChecks() {
        registry.register(new ParticipantContextGuard() {
        });

        assertThat(registry.canCreate(manifest)).isSucceeded();
        assertThat(registry.canDelete(participantContext)).isSucceeded();
    }

    @Test
    void canCreate_shouldReturnFailureOfFirstGuardThatObjects() {
        var agreeing = guard(ServiceResult.success());
        var objecting = guard(ServiceResult.conflict("first"));
        var notAsked = guard(ServiceResult.conflict("second"));
        registry.register(agreeing);
        registry.register(objecting);
        registry.register(notAsked);

        assertThat(registry.canCreate(manifest)).isFailed().detail().isEqualTo("first");

        verify(agreeing).canCreate(manifest);
        verify(objecting).canCreate(manifest);
        verifyNoInteractions(notAsked);
    }

    @Test
    void canDelete_shouldReturnFailureOfFirstGuardThatObjects() {
        var agreeing = guard(ServiceResult.success());
        var objecting = guard(ServiceResult.conflict("first"));
        var notAsked = guard(ServiceResult.conflict("second"));
        registry.register(agreeing);
        registry.register(objecting);
        registry.register(notAsked);

        assertThat(registry.canDelete(participantContext)).isFailed().detail().isEqualTo("first");

        verify(agreeing).canDelete(participantContext);
        verify(objecting).canDelete(participantContext);
        verifyNoInteractions(notAsked);
    }

    private ParticipantContextGuard guard(ServiceResult<Void> answer) {
        ParticipantContextGuard guard = mock();
        when(guard.canCreate(any())).thenReturn(answer);
        when(guard.canDelete(any())).thenReturn(answer);
        return guard;
    }
}
