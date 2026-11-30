/*
 *  Copyright (c) 2026 Metaform Systems, Inc.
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

package org.eclipse.edc.identityhub.spi.keypair;

/**
 * The feature that selects how key pairs are managed. The extensions that keep the private keys in the transit secrets
 * engine of HashiCorp Vault are bound to {@link #TRANSIT}, they are only loaded if {@link #FEATURE_KEY} is set to that
 * value. If it is not configured, the default {@link KeyPairService} is used, which stores the private keys in the vault.
 * <p>
 * This feature is independent of the feature that selects the vault: the transit extensions use the HashiCorp Vault
 * extensions to authenticate, so the HashiCorp Vault has to be selected as well, but selecting the HashiCorp Vault does not
 * select the transit secrets engine.
 */
public final class KeyPairFeature {

    public static final String FEATURE_KEY = "edc.feature.keypairs";
    public static final String TRANSIT = "transit";

    private KeyPairFeature() {
    }
}
