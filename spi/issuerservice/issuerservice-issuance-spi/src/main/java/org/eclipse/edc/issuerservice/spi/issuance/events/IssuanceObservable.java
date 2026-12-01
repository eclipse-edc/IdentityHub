/*
 *  Copyright (c) 2026 Metaform Systems, Inc.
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

package org.eclipse.edc.issuerservice.spi.issuance.events;

import org.eclipse.edc.spi.observe.Observable;

/**
 * Notifies registered {@link IssuanceEventListener}s about the progress of credential requests and issuance processes.
 */
public interface IssuanceObservable extends Observable<IssuanceEventListener> {
}
