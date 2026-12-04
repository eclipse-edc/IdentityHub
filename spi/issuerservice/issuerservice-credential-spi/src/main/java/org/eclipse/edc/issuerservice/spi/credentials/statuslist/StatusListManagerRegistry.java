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

package org.eclipse.edc.issuerservice.spi.credentials.statuslist;

import org.jetbrains.annotations.Nullable;

/**
 * Holds the {@link StatusListManager}s by status list type, i.e. the {@code credentialStatus.type} of the holder
 * credentials they add entries for, e.g. {@code BitstringStatusListEntry}. Several DCP profiles with the same status
 * list type share one manager.
 */
public interface StatusListManagerRegistry {

    /**
     * Registers the manager for a status list type. A manager registered for the same type is replaced.
     */
    void register(String statusListType, StatusListManager manager);

    /**
     * Returns the manager for the status list type, or {@code null} if there is none.
     */
    @Nullable
    StatusListManager getManager(String statusListType);
}
