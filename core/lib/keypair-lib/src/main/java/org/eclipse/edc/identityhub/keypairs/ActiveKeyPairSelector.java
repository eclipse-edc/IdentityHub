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

package org.eclipse.edc.identityhub.keypairs;

import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairResource;
import org.eclipse.edc.identityhub.spi.keypair.model.KeyPairState;
import org.eclipse.edc.identityhub.spi.keypair.store.KeyPairResourceStore;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyPairUsage;
import org.eclipse.edc.spi.query.Criterion;
import org.eclipse.edc.spi.result.ServiceResult;

import java.util.Comparator;

import static org.eclipse.edc.participantcontext.spi.types.ParticipantResource.queryByParticipantContextId;

/**
 * Selects the active key pair of a participant context to use for a {@link KeyPairUsage}: the default key pair, or the one
 * that was added last if there is no default.
 */
public class ActiveKeyPairSelector {
    // the ID only makes the selection deterministic
    private static final Comparator<KeyPairResource> PRECEDENCE = Comparator.comparing(KeyPairResource::isDefaultPair)
            .thenComparing(KeyPairResource::getTimestamp)
            .thenComparing(KeyPairResource::getId);
    private final KeyPairResourceStore keyPairResourceStore;

    public ActiveKeyPairSelector(KeyPairResourceStore keyPairResourceStore) {
        this.keyPairResourceStore = keyPairResourceStore;
    }

    public ServiceResult<KeyPairResource> select(String participantContextId, KeyPairUsage usage) {
        var query = queryByParticipantContextId(participantContextId)
                .filter(new Criterion("state", "=", KeyPairState.ACTIVATED.code()))
                .limit(Integer.MAX_VALUE)
                .build();

        var keyPairs = keyPairResourceStore.query(query);
        if (keyPairs.failed()) {
            return ServiceResult.unexpected("Error obtaining private key for participant '%s': %s".formatted(participantContextId, keyPairs.getFailureDetail()));
        }

        return keyPairs.getContent().stream()
                .filter(keyPair -> keyPair.getUsage().contains(usage))
                .max(PRECEDENCE)
                .map(ServiceResult::success)
                .orElseGet(() -> ServiceResult.notFound("No active key pair found for participant '%s' with usage '%s'".formatted(participantContextId, usage.name())));
    }
}
