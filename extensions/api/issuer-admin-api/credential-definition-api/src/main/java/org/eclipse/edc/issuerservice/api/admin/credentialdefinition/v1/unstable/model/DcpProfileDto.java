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

package org.eclipse.edc.issuerservice.api.admin.credentialdefinition.v1.unstable.model;

/**
 * A DCP profile of the runtime.
 *
 * @param name           the name of the profile, e.g. {@code vc20-bssl/jwt}
 * @param format         the format of the credentials issued under the profile, e.g. {@code VC2_0_JOSE}
 * @param statusListType the type of the status list entries of those credentials, e.g. {@code BitstringStatusListEntry}
 * @param enabled        whether the issuer supports the profile, i.e. credential definitions can use it
 */
public record DcpProfileDto(String name, String format, String statusListType, boolean enabled) {
}
