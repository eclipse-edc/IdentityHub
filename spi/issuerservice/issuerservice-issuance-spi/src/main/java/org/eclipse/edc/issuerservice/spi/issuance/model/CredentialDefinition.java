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
 *       Metaform Systems Inc. - multiple DCP profiles per issuer
 *
 */

package org.eclipse.edc.issuerservice.spi.issuance.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import org.eclipse.edc.participantcontext.spi.types.AbstractParticipantResource;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.annotation.JsonPOJOBuilder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

/**
 * Defines credential type that can be issued, its schema, and requirements for issuance.
 */

@JsonDeserialize(builder = CredentialDefinition.Builder.class)
public class CredentialDefinition extends AbstractParticipantResource {

    private final List<String> attestations = new ArrayList<>();
    private final List<String> additionalContext = new ArrayList<>();
    private final List<CredentialRuleDefinition> rules = new ArrayList<>();
    private final List<MappingDefinition> mappings = new ArrayList<>();
    private final Map<String, Object> privateProperties = new HashMap<>();
    private String profile;
    private String credentialType;
    private String jsonSchema;
    private String jsonSchemaUrl;
    private long validity;

    private CredentialDefinition() {
    }

    public String getCredentialType() {
        return credentialType;
    }

    /**
     * The name of the DCP profile of this definition, which determines the format of its credentials and the kind of
     * status list that holds their status. Without one, the {@code CredentialDefinitionService} sets the only profile
     * the issuer supports.
     */
    public String getProfile() {
        return profile;
    }

    public String getJsonSchema() {
        return jsonSchema;
    }

    public String getJsonSchemaUrl() {
        return jsonSchemaUrl;
    }

    /**
     * The validity period of the credentials that are issued from this definition, in seconds.
     */
    public long getValidity() {
        return validity;
    }

    public List<String> getAttestations() {
        return attestations;
    }

    public List<String> getAdditionalContext() {
        return additionalContext;
    }

    public List<CredentialRuleDefinition> getRules() {
        return rules;
    }

    public List<MappingDefinition> getMappings() {
        return mappings;
    }

    public Map<String, Object> getPrivateProperties() {
        return privateProperties;
    }

    /**
     * Returns a builder that operates on this instance: changes are applied in place, and {@code build()} returns this
     * instance, not a copy.
     */
    public Builder toBuilder() {
        return new Builder(this);
    }


    @JsonPOJOBuilder(withPrefix = "")
    public static final class Builder extends AbstractParticipantResource.Builder<CredentialDefinition, Builder> {

        private Builder() {
            super(new CredentialDefinition());
        }

        private Builder(CredentialDefinition credentialDefinition) {
            super(credentialDefinition);
        }

        @JsonCreator
        public static Builder newInstance() {
            return new Builder();
        }

        public Builder credentialType(String credentialType) {
            this.entity.credentialType = credentialType;
            return this;
        }

        public Builder jsonSchema(String jsonSchema) {
            this.entity.jsonSchema = jsonSchema;
            return this;
        }

        public Builder jsonSchemaUrl(String jsonSchemaUrl) {
            this.entity.jsonSchemaUrl = jsonSchemaUrl;
            return this;
        }

        public Builder validity(long validity) {
            this.entity.validity = validity;
            return this;
        }

        public Builder profile(String profile) {
            this.entity.profile = profile;
            return this;
        }

        public Builder attestations(Collection<String> attestations) {
            this.entity.attestations.addAll(attestations);
            return this;
        }

        @JsonIgnore
        public Builder attestation(String attestation) {
            this.entity.attestations.add(attestation);
            return this;
        }

        public Builder additionalContext(List<String> additionalContext) {
            this.entity.additionalContext.addAll(additionalContext);
            return this;
        }

        public Builder rules(Collection<CredentialRuleDefinition> rules) {
            this.entity.rules.addAll(rules);
            return this;
        }

        @JsonIgnore
        public Builder rule(CredentialRuleDefinition rule) {
            this.entity.rules.add(rule);
            return this;
        }

        public Builder mappings(Collection<MappingDefinition> rules) {
            this.entity.mappings.addAll(rules);
            return this;
        }

        @JsonIgnore
        public Builder mapping(MappingDefinition mapping) {
            this.entity.mappings.add(mapping);
            return this;
        }

        public Builder privateProperties(Map<String, Object> privateProperties) {
            this.entity.privateProperties.putAll(privateProperties);
            return this;
        }

        @JsonIgnore
        public Builder privateProperty(String key, Object value) {
            this.entity.privateProperties.put(key, value);
            return this;
        }

        @Override
        public Builder self() {
            return this;
        }

        @Override
        public CredentialDefinition build() {
            super.build();
            if (entity.id == null) {
                entity.id = UUID.randomUUID().toString();
            }
            requireNonNull(entity.credentialType, "credentialType");

            if (entity.jsonSchema == null && entity.jsonSchemaUrl == null) {
                throw new IllegalStateException("Either jsonSchema or jsonSchemaUrl must be non-null");
            }
            Objects.requireNonNull(entity.participantContextId, "Must have an participantContextId");
            return entity;
        }

    }

}
