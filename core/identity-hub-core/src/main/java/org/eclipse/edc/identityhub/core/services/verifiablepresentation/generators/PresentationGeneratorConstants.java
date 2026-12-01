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

package org.eclipse.edc.identityhub.core.services.verifiablepresentation.generators;

/**
 * Contains common constants for {@link LdpPresentationGenerator} and {@link JwtPresentationGenerator}.
 */
public interface PresentationGeneratorConstants {

    /**
     * Key of the additional data entry that holds the DID controlling the signing key. Key IDs that do not start with
     * that DID are prefixed with it, separated by {@code #}.
     */
    String CONTROLLER_ADDITIONAL_DATA = "controller";

    String VP_TYPE_PROPERTY = "type";

    String VERIFIABLE_CREDENTIAL_PROPERTY = "verifiableCredential";

}
