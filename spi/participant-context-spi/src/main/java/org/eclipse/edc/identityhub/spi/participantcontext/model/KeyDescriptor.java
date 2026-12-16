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

package org.eclipse.edc.identityhub.spi.participantcontext.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import org.eclipse.edc.iam.did.spi.document.DidConstants;
import org.eclipse.edc.spi.security.Vault;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.annotation.JsonPOJOBuilder;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Container object to describe, what security keys should be used when creating a {@link IdentityHubParticipantContext}.
 * There are two basic options:
 * <ol>
 *     <li>Keys already exist - the public key can be specified using PEM or JWK format. The private key is expected to exist in the {@link Vault} under the alias {@link KeyDescriptor#getPrivateKeyAlias()}</li>
 *     <li>Keys don't exist - keys are to be generated, in which case the the {@link KeyDescriptor#getKeyGeneratorParams()} have to be specified.</li>
 * </ol>
 * Specifying both options - or neither - is an error.
 */
@JsonDeserialize(builder = KeyDescriptor.Builder.class)
public class KeyDescriptor {
    private String resourceId = UUID.randomUUID().toString();
    private String keyId;
    private String type;
    private String privateKeyAlias;
    private Map<String, Object> publicKeyJwk;
    private String publicKeyPem;
    private Map<String, Object> keyGeneratorParams;
    private boolean isActive = true;
    // todo: this is done for backwards compatibility ONLY and will eventually go away
    private Set<KeyPairUsage> usage = Set.of(KeyPairUsage.values());
    private boolean typeSpecified;
    private boolean usageSpecified;

    private KeyDescriptor() {
    }

    /**
     * The ID of the key: a DID URL made of the participant's DID and a fragment, e.g. {@code did:web:example.com#key-1}.
     * It is the ID of the verification method in the DID document and the "kid" header of signed JSON Web Tokens.
     */
    public String getKeyId() {
        return keyId;
    }

    /**
     * The type of the verification method associated with this key.
     * It specifies in which cryptographic context the key will be used.
     */
    public String getType() {
        return type;
    }

    /**
     * Alias under which the private key is stored in the vault. If keys are to be generated, the new private key will get stored
     * under the that alias.
     */
    public String getPrivateKeyAlias() {
        return privateKeyAlias;
    }

    /**
     * Public key in JWK format (JSON string). If this is specified, {@link KeyDescriptor#getPublicKeyPem()} and {@link KeyDescriptor#getKeyGeneratorParams()} MUST be null.
     */
    public Map<String, Object> getPublicKeyJwk() {
        return publicKeyJwk;
    }

    /**
     * Public key in PEM format. If this is specified, {@link KeyDescriptor#getPublicKeyJwk()} ()} and {@link KeyDescriptor#getKeyGeneratorParams()} MUST be null.
     */
    public String getPublicKeyPem() {
        return publicKeyPem;
    }

    /**
     * Specify only if keys are to be generated. Must contain an "algorithm -> [EC | RSA | EdDSA]" entry, possibly a "curve" parameter. If specified, {@link KeyDescriptor#getPublicKeyPem()} and {@link KeyDescriptor#getPublicKeyJwk()}
     * MUST be null.
     */
    public Map<String, Object> getKeyGeneratorParams() {
        return keyGeneratorParams;
    }

    /**
     * Determines whether the new key should be set to {@code KeyPairState.ACTIVE}.
     * If this is set to {@code false}, the key pair will be created in the {@code KeyPairState.CREATED} state.
     * Defaults to {@code true}.
     */
    public boolean isActive() {
        return isActive;
    }

    public String getResourceId() {
        return resourceId;
    }

    /**
     * Determines the usage(s) of the key.
     *
     * @return the usage(s) of the key
     */
    public Set<KeyPairUsage> getUsage() {
        return usage;
    }

    /**
     * Whether the type was specified, as opposed to being the default.
     */
    @JsonIgnore
    public boolean isTypeSpecified() {
        return typeSpecified;
    }

    /**
     * Whether the usage was specified, as opposed to being the default.
     */
    @JsonIgnore
    public boolean isUsageSpecified() {
        return usageSpecified;
    }

    @JsonPOJOBuilder(withPrefix = "")
    public static final class Builder {
        private final KeyDescriptor keyDescriptor;

        private Builder() {
            keyDescriptor = new KeyDescriptor();
        }

        @JsonCreator
        public static Builder newInstance() {
            return new Builder();
        }

        public Builder keyId(String keyId) {
            keyDescriptor.keyId = keyId;
            return this;
        }

        public Builder type(String type) {
            keyDescriptor.type = type;
            keyDescriptor.typeSpecified = type != null;
            return this;
        }

        public Builder privateKeyAlias(String privateKeyAlias) {
            keyDescriptor.privateKeyAlias = privateKeyAlias;
            return this;
        }

        public Builder publicKeyJwk(Map<String, Object> publicKeyJwk) {
            keyDescriptor.publicKeyJwk = publicKeyJwk;
            return this;
        }

        public Builder publicKeyPem(String publicKeyPem) {
            keyDescriptor.publicKeyPem = publicKeyPem;
            return this;
        }

        public Builder keyGeneratorParams(Map<String, Object> keyGeneratorParams) {
            keyDescriptor.keyGeneratorParams = keyGeneratorParams;
            return this;
        }

        public Builder active(boolean isActive) {
            keyDescriptor.isActive = isActive;
            return this;
        }

        public Builder resourceId(String resourceId) {
            keyDescriptor.resourceId = resourceId;
            return this;
        }

        @JsonFormat(with = JsonFormat.Feature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
        public Builder usage(Set<KeyPairUsage> usages) {
            keyDescriptor.usage = usages;
            keyDescriptor.usageSpecified = true;
            return this;
        }

        public KeyDescriptor build() {
            if (keyDescriptor.type == null) {
                keyDescriptor.type = DidConstants.JSON_WEB_KEY_2020;
            }
            return keyDescriptor;
        }
    }
}
