/*
 *  Copyright (c) 2023 Bayerische Motoren Werke Aktiengesellschaft (BMW AG)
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

package org.eclipse.edc.identityhub.spi.model;


import org.eclipse.edc.iam.verifiablecredentials.spi.VcConstants;

/**
 * Constants of IdentityHub. Declares none of its own, it only exposes those of {@link VcConstants}.
 */
public interface IdentityHubConstants extends VcConstants {
}
