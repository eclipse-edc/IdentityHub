/*
 *  Copyright (c) 2025 Metaform Systems Inc.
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

package org.eclipse.edc.identityhub.spi.verifiablecredentials.offer;

import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialOffer;
import org.eclipse.edc.spi.result.ServiceResult;

/**
 * Service to manage holder-side credential offers that were received from an issuer.
 */
public interface CredentialOfferService {
    /**
     * Stores a credential offer received from an issuer, then notifies the registered {@code CredentialOfferListener}s.
     *
     * @return a failure if the offer could not be stored, e.g. a conflict if an offer with the same ID exists
     */
    ServiceResult<Void> create(CredentialOffer credentialOffer);
}
