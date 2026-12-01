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

package org.eclipse.edc.identityhub.spi.verifiablecredentials.store;

import org.eclipse.edc.identityhub.spi.verifiablecredentials.model.CredentialOffer;
import org.eclipse.edc.spi.persistence.StateEntityStore;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.spi.result.StoreResult;

import java.util.Collection;

/**
 * Persists the {@link CredentialOffer}s a holder received from issuers.
 */
public interface CredentialOfferStore extends StateEntityStore<CredentialOffer> {
    /**
     * Finds all credential offers that match the given query.
     */
    Collection<CredentialOffer> query(QuerySpec querySpec);

    /**
     * Deletes the credential offer with the given ID.
     *
     * @return a not-found failure if no offer with that ID exists, an already-leased failure if a lease prevents the
     *         deletion
     */
    StoreResult<Void> deleteById(String id);
}
