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

package org.eclipse.edc.identityhub.api.keypair.validation;

import org.eclipse.edc.identityhub.keypairs.PublicKeyJwk;
import org.eclipse.edc.identityhub.spi.participantcontext.model.KeyDescriptor;
import org.eclipse.edc.util.string.StringUtils;
import org.eclipse.edc.validator.spi.ValidationResult;
import org.eclipse.edc.validator.spi.Validator;

import static org.eclipse.edc.validator.spi.ValidationResult.failure;
import static org.eclipse.edc.validator.spi.ValidationResult.success;
import static org.eclipse.edc.validator.spi.Violation.violation;

/**
 * Validates the {@link KeyDescriptor} of the key pair that is added when another one is rotated or revoked. Unlike with the
 * {@link KeyDescriptorValidator}, everything may be missing, except for the {@code privateKeyAlias} of an imported key. No
 * key pair is added if neither its public key, nor the parameters to generate it, are specified.
 */
public class ReplacementKeyDescriptorValidator implements Validator<KeyDescriptor> {

    @Override
    public ValidationResult validate(KeyDescriptor input) {
        if (input.getKeyId() != null && StringUtils.isNullOrBlank(input.getKeyId())) {
            return failure(violation("keyId cannot be blank.", "keyId"));
        }
        if (input.getPrivateKeyAlias() != null && StringUtils.isNullOrBlank(input.getPrivateKeyAlias())) {
            return failure(violation("privateKeyAlias cannot be blank.", "privateKeyAlias"));
        }
        if (input.getPublicKeyJwk() != null && input.getPublicKeyPem() != null) {
            return failure(violation("The public key must either be provided in PEM or in JWK format, not both.", "publicKeyPem, publicKeyJwk"));
        }
        if (input.getPublicKeyJwk() != null || input.getPublicKeyPem() != null) {
            if (input.getKeyGeneratorParams() != null) {
                return failure(violation("Either the public key is specified (PEM or JWK), or the generator params are provided, not both.", "keyGeneratorParams"));
            }
            if (input.getPrivateKeyAlias() == null) {
                return failure(violation("privateKeyAlias must be specified if a public key is given.", "privateKeyAlias"));
            }
        }
        if (input.getPublicKeyJwk() != null) {
            var publicJwk = PublicKeyJwk.parse(input.getPublicKeyJwk());
            if (publicJwk.failed()) {
                return failure(violation(publicJwk.getFailureDetail(), "publicKeyJwk"));
            }
        }
        if (input.getUsage() == null || input.getUsage().isEmpty()) {
            return failure(violation("usage cannot be empty.", "usage"));
        }
        return success();
    }
}
