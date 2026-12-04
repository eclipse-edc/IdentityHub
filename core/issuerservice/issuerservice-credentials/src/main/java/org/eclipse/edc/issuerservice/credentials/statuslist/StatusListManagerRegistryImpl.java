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

package org.eclipse.edc.issuerservice.credentials.statuslist;

import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListManager;
import org.eclipse.edc.issuerservice.spi.credentials.statuslist.StatusListManagerRegistry;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Map-backed {@link StatusListManagerRegistry}.
 */
public class StatusListManagerRegistryImpl implements StatusListManagerRegistry {
    private final Map<String, StatusListManager> managers = new ConcurrentHashMap<>();

    @Override
    public void register(String statusListType, StatusListManager manager) {
        managers.put(statusListType, manager);
    }

    @Override
    public @Nullable StatusListManager getManager(String statusListType) {
        return managers.get(statusListType);
    }
}
