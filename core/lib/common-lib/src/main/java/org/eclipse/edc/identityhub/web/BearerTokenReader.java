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

package org.eclipse.edc.identityhub.web;

import org.eclipse.edc.web.spi.exception.AuthenticationFailedException;
import org.jetbrains.annotations.Nullable;

/**
 * Reads the token from an {@code Authorization} header that uses the {@code Bearer} scheme.
 */
public class BearerTokenReader {

    private static final String BEARER_PREFIX = "Bearer ";

    /**
     * Returns the text after the {@code "Bearer "} prefix, unchanged.
     *
     * @throws AuthenticationFailedException if the header is missing or does not start with {@code "Bearer "}
     */
    public String read(@Nullable String authorizationHeader) {
        if (authorizationHeader == null) {
            throw new AuthenticationFailedException("Authorization header missing");
        }
        if (!authorizationHeader.startsWith(BEARER_PREFIX)) {
            throw new AuthenticationFailedException("Invalid authorization header, must start with 'Bearer '");
        }
        return authorizationHeader.substring(BEARER_PREFIX.length());
    }
}
