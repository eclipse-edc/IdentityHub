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

package org.eclipse.edc.identityhub.spi.credential.request.model;

/**
 * A credential that is requested from an issuer as part of a {@link HolderCredentialRequest}.
 *
 * @param id the ID of the {@code CredentialObject} with which the issuer describes the credential. It identifies the
 *           credential in the request that is sent to the issuer.
 */
public record RequestedCredential(String id, String credentialType, String format) {
}
