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
 *       Bayerische Motoren Werke Aktiengesellschaft (BMW AG) - initial API and implementation
 *
 */

package org.eclipse.edc.identityhub.spi.verification;

/**
 * Rule contexts of the {@code TokenValidationRulesRegistry} and claim names for verifying self-issued ID tokens.
 */
public interface SelfIssuedTokenConstants {
    /**
     * Context of the rules for the self-issued ID token of a presentation query.
     */
    String DCP_PRESENTATION_SELF_ISSUED_TOKEN_CONTEXT = "dcp-si";
    /**
     * Context of the rules for the access token that the self-issued ID token of a presentation query carries.
     */
    String DCP_PRESENTATION_ACCESS_TOKEN_CONTEXT = "dcp-access-token";
    String DCP_ISSUANCE_SELF_ISSUED_TOKEN_CONTEXT = "dcp-issuance-si";
    /**
     * Claim of a self-issued ID token that holds the access token.
     */
    String TOKEN_CLAIM = "token";
    /**
     * Claim of the access token that holds the granted scopes.
     */
    String ACCESS_TOKEN_SCOPE_CLAIM = "scope";
}
