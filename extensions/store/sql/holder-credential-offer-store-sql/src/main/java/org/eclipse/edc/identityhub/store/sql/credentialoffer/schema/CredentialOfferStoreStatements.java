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

package org.eclipse.edc.identityhub.store.sql.credentialoffer.schema;

import org.eclipse.edc.identityhub.spi.credential.request.model.HolderCredentialRequest;
import org.eclipse.edc.spi.query.QuerySpec;
import org.eclipse.edc.sql.lease.StatefulEntityStatements;
import org.eclipse.edc.sql.statement.SqlStatements;
import org.eclipse.edc.sql.translation.SqlQueryStatement;

/**
 * Defines SQL-statements and column names for use with a SQL-based {@link HolderCredentialRequest}
 */
public interface CredentialOfferStoreStatements extends StatefulEntityStatements, SqlStatements {

    default String getCredentialOffersTable() {
        return "edc_credential_offers";
    }

    @Override
    default String getIdColumn() {
        return "id";
    }

    default String getCredentialsColumn() {
        return "credentials";
    }

    default String getParticipantContextIdColumn() {
        return "participant_context_id";
    }

    default String getIssuerColumn() {
        return "issuer_did";
    }

    /**
     * Inserts a new offer with its version. The offer is not inserted if one with the same ID exists.
     */
    String getInsertTemplate();

    /**
     * Updates an offer by its ID, if its version is still the one it was read with and its lease is owned by the caller
     * or free. The parameters are the columns to update, the ID, the version, the lease holder and the current time.
     */
    String getUpdateTemplate();

    String getDeleteByIdTemplate();

    String getFindByIdTemplate();


    SqlQueryStatement createQuery(QuerySpec query);

    /**
     * Creates a query for the offers that match the given spec and are not leased, or whose lease is expired. The
     * selected rows are locked with {@code FOR UPDATE SKIP LOCKED}.
     */
    SqlQueryStatement createNextNotLeaseQuery(QuerySpec querySpec);

    String getSelectStatement();
}
