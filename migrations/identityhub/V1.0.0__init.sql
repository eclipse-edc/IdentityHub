--
--  Copyright (c) 2026 Contributors to the Eclipse Foundation
--
--  This program and the accompanying materials are made available under the
--  terms of the Apache License, Version 2.0 which is available at
--  https://www.apache.org/licenses/LICENSE-2.0
--
--  SPDX-License-Identifier: Apache-2.0
--

-- Initial schema of the EDC IdentityHub: the consolidated schemas of all its SQL stores.
-- Statements are designed for and tested with Postgres only!
--
-- A released migration script is NEVER modified. Schema changes go into the script of the version under development.


-- ---------------------------------------------------------------------------------------------------------------------
-- participantcontext-store-sql (participant-context-schema.sql)
-- ---------------------------------------------------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS participant_context
(
    participant_context_id VARCHAR PRIMARY KEY NOT NULL, -- ID of the ParticipantContext
    identity               VARCHAR UNIQUE NOT NULL,      -- identity of the Participant
    created_date           BIGINT              NOT NULL, -- POSIX timestamp of the creation of the PC
    last_modified_date     BIGINT,                       -- POSIX timestamp of the last modified date
    state                  INTEGER             NOT NULL, -- 0 = CREATED, 1 = ACTIVE, 2 = DEACTIVATED
    properties             JSON DEFAULT '{}'             -- JSON object containing additional information, such as OAuth2 client secret aliases
);


-- ---------------------------------------------------------------------------------------------------------------------
-- participantcontext-config-store-sql (participant-context-config-schema.sql)
-- ---------------------------------------------------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS edc_participant_context_config
(
    participant_context_id VARCHAR PRIMARY KEY NOT NULL, -- ID of the ParticipantContext
    created_date           BIGINT              NOT NULL, -- POSIX creation timestamp of the PC
    last_modified_date     BIGINT,                       -- POSIX timestamp of the last modified date
    entries                JSON DEFAULT '{}',            -- JSON object containing the configuration data
    private_entries        JSON DEFAULT '{}'             -- JSON object containing sensitive configuration data
);


-- ---------------------------------------------------------------------------------------------------------------------
-- identity-hub-credentials-store-sql (credentials-schema.sql)
-- ---------------------------------------------------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS credential_resource
(
    id                     VARCHAR             NOT NULL, -- unique per participant context only
    create_timestamp       BIGINT              NOT NULL, -- POSIX timestamp of the creation of the VC
    issuer_id              VARCHAR             NOT NULL,
    holder_id              VARCHAR             NOT NULL,
    vc_state               INTEGER             NOT NULL,
    metadata               JSON DEFAULT '{}',
    issuance_policy        JSON,
    reissuance_policy      JSON,
    raw_vc                 VARCHAR,                      -- Representation of the VC exactly as it was received by the issuer. Can be JWT or JSON(-LD)
    vc_format              INTEGER             NOT NULL, -- 0 = JSON-LD, 1 = JWT
    verifiable_credential  JSON                NOT NULL, -- JSON-representation of the verifiable credential
    participant_context_id VARCHAR             NOT NULL, -- ID of the ParticipantContext that owns this credentials
    usage                  VARCHAR             NOT NULL, -- 'holder', 'statuslist' or 'issuancetracking'
    CONSTRAINT credential_resource_participant_id_pk PRIMARY KEY (participant_context_id, id)
);
COMMENT ON COLUMN credential_resource.id IS 'ID of the VC, duplicated here for indexing purposes';
COMMENT ON COLUMN credential_resource.raw_vc IS 'Representation of the VC exactly as it was received by the issuer. Can be JWT or JSON(-LD) ';
COMMENT ON COLUMN credential_resource.vc_format IS '0 = JSON-LD, 1 = JWT';
COMMENT ON COLUMN credential_resource.verifiable_credential IS 'JSON-representation of the VerifiableCredential';

CREATE INDEX IF NOT EXISTS credential_resource_participant_usage_state ON credential_resource (participant_context_id, usage, vc_state);


-- ---------------------------------------------------------------------------------------------------------------------
-- identity-hub-did-store-sql (did-schema.sql)
-- ---------------------------------------------------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS did_resources
(
    did              VARCHAR NOT NULL,
    create_timestamp BIGINT  NOT NULL,
    state_timestamp  BIGINT  NOT NULL,
    state            INT     NOT NULL,
    did_document     JSON    NOT NULL,
    participant_context_id   VARCHAR,
    PRIMARY KEY (did)
);


-- ---------------------------------------------------------------------------------------------------------------------
-- identity-hub-keypair-store-sql (keypairs-schema.sql)
-- ---------------------------------------------------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS keypair_resource
(
    id                     VARCHAR PRIMARY KEY NOT NULL,               -- primary key
    participant_context_id VARCHAR,                                    -- ID of the owning ParticipantContext. this is a loose business key, not a FK!
    timestamp              BIGINT              NOT NULL,               -- creation timestamp
    key_id                 VARCHAR             NOT NULL,               -- name/key-id of this key pair. for use in JWTs etc.
    group_name             VARCHAR,
    is_default_pair        BOOLEAN                      DEFAULT FALSE, -- whether this keypair is the default one for a participant context
    use_duration           BIGINT,                                     -- maximum time this keypair can be active before it gets rotated
    rotation_duration      BIGINT,                                     -- duration during which this keypair is in a transitional state (rotated, not yet deactivated)
    serialized_public_key  VARCHAR             NOT NULL,               -- serialized public key (PEM, JWK,...)
    private_key_alias      VARCHAR             NOT NULL,               -- alias under which the private key is stored in the HSM/Vault
    private_key_managed    BOOLEAN             NOT NULL DEFAULT FALSE, -- whether the private key was stored in the vault by IdentityHub
    state                  INT                 NOT NULL DEFAULT 100,   -- KeyPairState
    key_context            VARCHAR,                                    -- the key context, will end up in the VerificationMethod of the DID Document
    usage                  VARCHAR             NOT NULL                -- array of usages for this key pair
);

CREATE INDEX IF NOT EXISTS keypair_resource_participant_context_id ON keypair_resource (participant_context_id);
-- a participant context has at most one key pair per key ID that is in use (state CREATED or ACTIVATED). A rotated key
-- pair is not included, because a rotated Transit key keeps its key ID. A table that already holds such duplicates is
-- left as it is, with a warning, until they are rotated, revoked or deleted
DO
$$
    BEGIN
        CREATE UNIQUE INDEX IF NOT EXISTS keypair_resource_participant_key_id ON keypair_resource (participant_context_id, key_id) WHERE state IN (100, 200);
    EXCEPTION
        WHEN unique_violation THEN
            RAISE WARNING 'Index keypair_resource_participant_key_id not created: a participant context has several key pairs in use with the same key ID';
    END
$$;


-- ---------------------------------------------------------------------------------------------------------------------
-- sts-client-store-sql (sts-client-schema.sql)
-- ---------------------------------------------------------------------------------------------------------------------

-- table: edc_sts_client

CREATE TABLE IF NOT EXISTS edc_sts_client
(
    id                     VARCHAR NOT NULL PRIMARY KEY,
    client_id              VARCHAR NOT NULL,
    did                    VARCHAR NOT NULL,
    name                   VARCHAR NOT NULL,
    secret_alias           VARCHAR NOT NULL,
    created_at             BIGINT  NOT NULL,
    participant_context_id VARCHAR NOT NULL
);


CREATE UNIQUE INDEX IF NOT EXISTS sts_client_client_id_index ON edc_sts_client (client_id);


-- ---------------------------------------------------------------------------------------------------------------------
-- holder-credential-request-store-sql (holder-credential-request-schema.sql)
-- ---------------------------------------------------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS edc_holder_credentialrequest
(
    id                     VARCHAR           NOT NULL PRIMARY KEY, -- this is also the holderPid
    state                  INTEGER           NOT NULL,
    state_count            INTEGER DEFAULT 0 NOT NULL,
    state_time_stamp       BIGINT,
    created_at             BIGINT            NOT NULL,
    updated_at             BIGINT            NOT NULL,
    trace_context          JSON,
    error_detail           VARCHAR,
    pending                BOOLEAN DEFAULT FALSE,
    participant_context_id VARCHAR           NOT NULL,
    issuer_did             VARCHAR           NOT NULL,
    ids_and_formats        JSON              NOT NULL,
    issuer_pid             VARCHAR,
    leased_by              VARCHAR,
    leased_at              BIGINT,
    lease_duration         INTEGER,
    version                BIGINT  DEFAULT 0 NOT NULL
);

COMMENT ON COLUMN edc_holder_credentialrequest.leased_at IS 'posix timestamp of lease';
COMMENT ON COLUMN edc_holder_credentialrequest.lease_duration IS 'duration of lease in milliseconds';
COMMENT ON COLUMN edc_holder_credentialrequest.version IS 'version of the entity, incremented on every save, used for optimistic locking';


-- This will help to identify states that need to be transitioned without a table scan when the entries grow
CREATE INDEX IF NOT EXISTS holder_credentialrequest_state ON edc_holder_credentialrequest (state, state_time_stamp);


-- ---------------------------------------------------------------------------------------------------------------------
-- holder-credential-offer-store-sql (credential-offer-schema.sql)
-- ---------------------------------------------------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS edc_credential_offers
(
    id                     VARCHAR NOT NULL PRIMARY KEY, -- this is also the holderPid
    state                  INTEGER NOT NULL,
    state_count            INTEGER          DEFAULT 0 NOT NULL,
    state_time_stamp       BIGINT,
    created_at             BIGINT  NOT NULL,
    updated_at             BIGINT  NOT NULL,
    trace_context          JSON,
    error_detail           VARCHAR,
    participant_context_id VARCHAR NOT NULL,
    issuer_did             VARCHAR NOT NULL,
    credentials            JSON    NOT NULL DEFAULT '{}',
    leased_by              VARCHAR,
    leased_at              BIGINT,
    lease_duration         INTEGER,
    version                BIGINT  NOT NULL DEFAULT 0
);

COMMENT ON COLUMN edc_credential_offers.leased_at IS 'posix timestamp of lease';
COMMENT ON COLUMN edc_credential_offers.lease_duration IS 'duration of lease in milliseconds';
COMMENT ON COLUMN edc_credential_offers.version IS 'version of the entity, incremented on every save, used for optimistic locking';


-- This will help to identify states that need to be transitioned without a table scan when the entries grow
CREATE INDEX IF NOT EXISTS credential_offer_state ON edc_credential_offers (state, state_time_stamp);


-- ---------------------------------------------------------------------------------------------------------------------
-- jti-validation-store-sql (jti-validation-schema.sql)
-- ---------------------------------------------------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS edc_jti_validation
(
    token_id   VARCHAR NOT NULL PRIMARY KEY,
    expires_at BIGINT -- expiry time in epoch millis
);

-- Supports the periodic deletion of expired entries
CREATE INDEX IF NOT EXISTS jti_validation_expires_at_index
    ON edc_jti_validation (expires_at);
