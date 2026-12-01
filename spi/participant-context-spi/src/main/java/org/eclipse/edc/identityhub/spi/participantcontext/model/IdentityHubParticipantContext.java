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
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContext;
import org.eclipse.edc.participantcontext.spi.types.ParticipantContextState;
import org.eclipse.edc.spi.entity.Entity;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.annotation.JsonPOJOBuilder;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static java.lang.String.format;
import static java.util.Optional.ofNullable;
import static org.eclipse.edc.participantcontext.spi.types.ParticipantContextState.CREATED;

/**
 * Representation of a participant in Identity Hub.
 */
@JsonDeserialize(builder = IdentityHubParticipantContext.Builder.class)
public class IdentityHubParticipantContext extends ParticipantContext {

    public static final String API_TOKEN_ALIAS = "apiTokenAlias";
    public static final String SCOPES = "scopes";

    private IdentityHubParticipantContext() {
    }

    /**
     * Returns the vault alias of the STS client secret: the value of the {@code clientSecret} property if set,
     * otherwise {@code <participantContextId>-sts-client-secret}.
     */
    public String clientSecretAlias() {
        return ofNullable(properties.get("clientSecret")).map(Object::toString).orElseGet(() -> getParticipantContextId() + "-sts-client-secret");
    }


    /**
     * Get the alias, under which the API token for this {@link IdentityHubParticipantContext} is stored in the {@link org.eclipse.edc.spi.security.Vault}.
     * Note that API tokens should <strong>never</strong> be stored in the database, much less so unencrypted.
     */
    public String getApiTokenAlias() {
        return (String) properties.get(API_TOKEN_ALIAS);
    }


    public String getDid() {
        return getIdentity();
    }

    @JsonIgnore
    @Override
    public String getIdentity() {
        return super.getIdentity();
    }

    @SuppressWarnings("unchecked")
    public List<String> getScopes() {
        return Optional.ofNullable(properties.get(SCOPES)).map(item -> (List<String>) item)
                .map(Collections::unmodifiableList)
                .orElse(Collections.emptyList());
    }

    public void setScopes(List<String> scopes) {
        properties.put(SCOPES, scopes);
    }

    /**
     * Transitions this participant context to the {@link ParticipantContextState#ACTIVATED} state.
     */
    public void activate() {
        this.state = ParticipantContextState.ACTIVATED.code();
    }

    /**
     * Transitions this participant context to the {@link ParticipantContextState#DEACTIVATED} state.
     */
    public void deactivate() {
        this.state = ParticipantContextState.DEACTIVATED.code();
    }

    @JsonPOJOBuilder(withPrefix = "")
    // TODO we currently ignore identity during deserialization to maintain backward compatibility with existing did.
    // We might think about removing the did and use only the identity
    @JsonIgnoreProperties(value = {"identity"})
    public static final class Builder extends Entity.Builder<IdentityHubParticipantContext, Builder> {

        private Builder() {
            super(new IdentityHubParticipantContext());
            entity.createdAt = Instant.now().toEpochMilli();
        }

        @JsonCreator
        public static Builder newInstance() {
            return new Builder();
        }

        public Builder createdAt(long createdAt) {
            this.entity.createdAt = createdAt;
            return this;
        }

        public Builder lastModified(long lastModified) {
            this.entity.lastModified = lastModified;
            return this;
        }

        @Override
        public Builder self() {
            return this;
        }

        @Deprecated(since = "0.18.0")
        public IdentityHubParticipantContext.Builder participantContextId(String participantContextId) {
            return id(participantContextId);
        }

        @Override
        public IdentityHubParticipantContext build() {
            super.build();
            Objects.requireNonNull(entity.id, "Participant ID cannot be null");
            Objects.requireNonNull(entity.getApiTokenAlias(), "API Token Alias cannot be null");
            Objects.requireNonNull(entity.getDid(), "DID cannot be null");

            if (entity.getLastModified() == 0L) {
                entity.lastModified = entity.getCreatedAt();
            }
            if (entity.state == 0) {
                entity.state = CREATED.code();
            }
            return entity;
        }

        public Builder state(ParticipantContextState state) {
            this.entity.state = state.code();
            return this;
        }

        public Builder state(int state) {
            Objects.requireNonNull(ParticipantContextState.from(state), format("%s not a valid state", state)); // validate state
            this.entity.state = state;
            return this;
        }


        public Builder scopes(List<String> scopes) {
            this.entity.properties.put(SCOPES, scopes);
            return this;
        }

        public Builder apiTokenAlias(String apiToken) {
            this.entity.properties.put(API_TOKEN_ALIAS, apiToken);
            return this;
        }

        public Builder property(String key, Object value) {
            entity.properties.put(key, value);
            return this;
        }

        public Builder properties(Map<String, Object> properties) {
            entity.properties.putAll(properties);
            return this;
        }

        public Builder did(String did) {
            this.entity.identity = did;
            return this;
        }
    }
}