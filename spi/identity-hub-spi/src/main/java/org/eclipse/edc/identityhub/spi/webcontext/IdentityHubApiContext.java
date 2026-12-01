/*
 *  Copyright (c) 2024 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.spi.webcontext;

/**
 * Names of the web contexts of IdentityHub and IssuerService. Controllers are registered under these names, and the
 * {@code web.http.<name>.*} settings configure the port and path of each context.
 */
public interface IdentityHubApiContext {
    String IDENTITY = "identity";
    /**
     * Context that serves {@code did:web} documents.
     */
    String IH_DID = "did";
    /**
     * Context of the issuer-side DCP APIs: credential request, credential request status and issuer metadata.
     */
    String ISSUANCE_API = "issuance";
    /**
     * Context of the holder-side DCP APIs: presentation, storage and credential offer.
     */
    String CREDENTIALS = "credentials";
    String ISSUERADMIN = "issueradmin";
    String STS = "sts";
}
