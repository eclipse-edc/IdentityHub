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

package org.eclipse.edc.identityhub.keypairs;

import org.eclipse.edc.spi.result.Result;

import java.util.regex.Pattern;

/**
 * Checks the key ID of a key pair. It becomes the {@code id} of a verification method in the DID document of the
 * participant and the {@code kid} of the tokens signed with the key, so it must be a DID URL of the participant's DID
 * with a fragment: {@code <did>#<fragment>}.
 */
public class KeyIdValidator {
    /**
     * Fragment as per <a href="https://www.rfc-editor.org/rfc/rfc3986#section-3.5">RFC 3986</a>
     */
    private static final Pattern FRAGMENT = Pattern.compile("(?:[A-Za-z0-9._~!$&'()*+,;=:@/?-]|%[0-9A-Fa-f]{2})+");
    private final String did;

    /**
     * Creates a validator for the key IDs of one participant.
     *
     * @param did the DID of the participant the key pair belongs to. It is compared literally.
     */
    public KeyIdValidator(String did) {
        this.did = did;
    }

    public Result<Void> validate(String keyId) {
        var prefix = did + "#";
        if (keyId == null || !keyId.startsWith(prefix) || !FRAGMENT.matcher(keyId.substring(prefix.length())).matches()) {
            return Result.failure("The key ID '%s' must be a DID URL of the participant's DID with a fragment: '%s<fragment>'.".formatted(keyId, prefix));
        }
        return Result.success();
    }
}
