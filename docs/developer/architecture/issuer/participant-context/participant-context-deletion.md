# Deleting the participant context of an issuer

An issuer is a participant context in the IssuerService. Over time, it accumulates data:

- holders
- attestation definitions
- credential definitions
- issuance processes, including the claims of the holders
- records of the credentials it issued (credential resources with usage `IssuanceTracking`)
- status list credentials (credential resources with usage `StatusList`)

This document describes what happens to that data when the participant context of the issuer is deleted.

## Related data is not deleted automatically

Deleting a participant context deletes the participant context, its DID document and its STS account, and revokes its
key pairs. **It does not delete the data of the issuer listed above.** This is a design decision, and it follows the way EDC handles
the resources of a participant context:

- Removing the data of an issuer is the job of the client that manages the issuer, for example an orchestration such as
  the Connector Fabric Manager (CFM). Only the client knows which data must be kept, and for how long: issuance
  processes and the records of issued credentials may be subject to retention or audit requirements even though the
  issuer is gone.
- Deleting everything implicitly would make the deletion of a participant context a far-reaching and irreversible
  operation, the extent of which the caller could neither see nor control.

A client that wants to remove an issuer completely therefore deletes its resources through the Issuer Admin API
**before** it deletes the participant context. The Issuer Admin API authenticates requests against the participant
context, so the resources of a participant context cannot be reached anymore once the participant context is deleted.

| Resource                              | Endpoint                                                                         |
|---------------------------------------|----------------------------------------------------------------------------------|
| Holder                                | `DELETE /v1/participants/{participantContextId}/holders/{holderId}`              |
| Attestation definition                | `DELETE /v1/participants/{participantContextId}/attestations/{attestationDefinitionId}` |
| Credential definition                 | `DELETE /v1/participants/{participantContextId}/credentialdefinitions/{credentialDefinitionId}` |
| Status list credential                | `DELETE /v1/participants/{participantContextId}/credentials/{credentialId}`      |
| Issued credential (issuer's record)   | cannot be deleted                                                                |
| Issuance process                      | cannot be deleted                                                                |

Issuance processes and the issuer's records of the credentials it issued cannot be deleted through the API. They are
the issuer's record of what was issued to whom. The credentials endpoint only deletes status list credentials, and
answers `400 Bad Request` for any other credential.

Note that deleting a status list credential means that the credentials that have an entry on it cannot be verified
anymore.

## What the IssuerService enforces

Although it does not delete the data, the IssuerService makes sure that deleting an issuer does not go wrong unnoticed:

- **Ongoing issuance processes block the deletion.** A participant context cannot be deleted while it has issuance
  processes in the states `SUBMITTED`, `APPROVED`, `DELIVERING` or `REJECTING`. The request is answered with
  `409 Conflict` and nothing is changed. The client retries once the processes have reached a terminal state
  (`DELIVERED`, `ERRORED`).
- **Status list credentials are taken offline.** When a participant context is deleted, its status list credentials are
  marked as not published and withdrawn through the `StatusListCredentialPublisher`, so they cannot be resolved at their
  public URL anymore. The key pairs of the issuer are revoked and its DID document is deleted as well, so its status list
  credentials could not be verified anyway. The status list credentials stay in the database, unless the client deleted
  them before. As a consequence, the credentials that were issued by a deleted issuer cannot be verified anymore.
- **IDs of deleted issuers cannot be reused while their data exists.** Creating a participant context is rejected with
  `409 Conflict` if issuance processes, holders, attestation definitions, credential definitions, records of issued
  credentials or status list credentials exist for its ID. That data was created before the participant context,
  or left behind by a participant context with the same ID that was deleted, and a new participant context must not
  inherit it. As issuance processes and records of
  issued credentials cannot be deleted, the ID of an issuer that ever received a credential request cannot be used again.

## The holder side

Deleting the participant context of a _holder_ in an IdentityHub has no effect on any issuer: the issuer keeps its
holder entry, its issuance processes and its records of the credentials it issued to that holder. Whoever deletes the
participant context of the holder is responsible for requesting the revocation of its credentials and the removal of its
data from the issuers, if that is desired.

## Extending the behavior

The checks are implemented as a `ParticipantContextGuard`, which is registered with the
`ParticipantContextGuardRegistry`. The `IdentityHubParticipantContextService` asks all guards before it creates or
deletes a participant context, i.e. before any data is changed, key material is created or a DID document is
unpublished. Extensions can register their own guards to veto the creation or the deletion of a participant context.
