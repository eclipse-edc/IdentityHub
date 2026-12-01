/*
 *  Copyright (c) 2025 Cofinity-X
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Cofinity-X - initial API and implementation
 *
 */

package org.eclipse.edc.identityhub.spi.verifiablecredentials.generator;

import org.jetbrains.annotations.NotNull;

/**
 * A credential delivered by an issuer, to be stored by the {@link CredentialWriter}.
 *
 * @param credentialFormat a DCP profile or the name of a {@code CredentialFormat}, as resolved by
 *                         {@code CredentialProfile#formatForProfile}
 */
public record CredentialWriteRequest(@NotNull String rawCredential,
                                     @NotNull String credentialFormat) {
}
