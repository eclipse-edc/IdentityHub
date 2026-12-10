---
title: Personal Data at Rest
description: >
  Lists the database columns of Identity Hub and IssuerService that hold personal data in plaintext, and what operators
  must do to protect them.
weight: 20
---

<!-- TOC -->
    * [Overview](#overview)
    * [What is not in the database](#what-is-not-in-the-database)
    * [What is stored in plaintext](#what-is-stored-in-plaintext)
        * [Identity Hub](#identity-hub)
        * [IssuerService](#issuerservice)
    * [Operator responsibilities](#operator-responsibilities)
    * [Why the runtime does not encrypt these columns](#why-the-runtime-does-not-encrypt-these-columns)
<!-- TOC -->

## Overview

Identity Hub and IssuerService store verifiable credentials, the claims they are issued from and information about
holders in their SQL database. These contain personal data, for example names, addresses or membership details of the
credential subject. The runtimes store this data in plaintext. Protecting it at rest is the responsibility of the
database deployment: the database must be encrypted, and access to it must be restricted.

## What is not in the database

Secrets are kept in the vault, and the tables hold their aliases only:

- private keys of key pairs (`keypair_resource.private_key_alias`)
- STS client secrets (`edc_sts_client.secret_alias`)
- API tokens of participant contexts
- access tokens of holders during an issuance process

The private entries of a participant context's configuration (`edc_participant_context_config.private_entries`) are
encrypted by the runtime before they are stored, if an encryption algorithm is configured (for example
`edc.encryption.aes.key.alias`). Without one, they are stored in plaintext as well.

## What is stored in plaintext

### Identity Hub

| Table                    | Column                  | Content                                                                    |
|--------------------------|-------------------------|----------------------------------------------------------------------------|
| `credential_resource`    | `raw_vc`                | the holder's credentials, exactly as the issuer sent them (JWT or JSON-LD) |
| `credential_resource`    | `verifiable_credential` | the same credentials as JSON, including all claims of the subject         |
| `participant_context`    | `properties`            | additional properties of the participant context                           |

### IssuerService

| Table                     | Column                  | Content                                                                                                     |
|---------------------------|-------------------------|-------------------------------------------------------------------------------------------------------------|
| `credential_resource`     | `verifiable_credential` | a copy of every issued credential, unsigned, including all claims of the subject; kept for revocation       |
| `edc_issuance_process`    | `claims`                | the claims about the holder that the attestations returned during an issuance                               |
| `holders`                 | `did`, `holder_name`    | identifier and display name of each holder                                                                  |
| `holders`                 | `properties`            | additional properties of each holder                                                                        |
| `attestation_definitions` | `configuration`, `private_properties` | configuration of attestation sources, as entered by the operator                              |
| `credential_definitions`  | `private_properties`    | properties of credential definitions, as entered by the operator                                            |
| `participant_context`     | `properties`            | additional properties of the participant context                                                            |

Neither runtime deletes this data on its own: credentials are kept until they are deleted through the API, and
issuance processes are kept after they are finished. Database backups and dumps contain the same data.

## Operator responsibilities

- **Encrypt the database at rest**, including its backups, snapshots and replicas. Storage-level encryption (encrypted
  volumes or the managed encryption of a cloud database service) is sufficient.
- **Restrict access to the database.** Give the runtime its own database user with access to its own tables only, and
  keep administrative access to as few people and systems as possible. Do not share the database with other
  applications.
- **Encrypt connections to the database** (TLS), so that data does not leave the database in plaintext over the network.
- **Do not put personal data into fields that are not meant for it**, such as the properties of participant contexts or
  holders, or the configuration of attestation and credential definitions. Secrets belong in the vault.
- **Configure an encryption algorithm for participant context configurations**, so that their private entries are
  encrypted.

## Why the runtime does not encrypt these columns

Identity Hub has to read its credentials in plaintext to present them, and queries filter on their contents, for
example on the credential type, its id or its issuer. The IssuerService filters its copy of issued credentials in the
same way for revocation and status lists. Encrypting these columns in the runtime would prevent such queries, and
it would add key management to every deployment, which encryption of the database already covers.
