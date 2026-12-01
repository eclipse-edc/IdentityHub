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

package org.eclipse.edc.issuerservice.credentials.statuslist.bitstring;

/**
 * Literals of status list credentials: the base credential type and the revocation status purpose.
 */
public interface BitstringConstants {
    String VERIFIABLE_CREDENTIAL = "VerifiableCredential";
    String REVOCATION = "revocation";
}
