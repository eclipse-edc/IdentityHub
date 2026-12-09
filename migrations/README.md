# Database migrations

SQL migration scripts for IdentityHub and IssuerService, one folder per component:

| Folder                             | Component     | Content                                                                            |
|------------------------------------|---------------|------------------------------------------------------------------------------------|
| [`identityhub`](./identityhub)     | IdentityHub   | all SQL stores of IdentityHub, including the ones it uses from the Connector       |
| [`issuerservice`](./issuerservice) | IssuerService | all SQL stores of the IssuerService, including the ones it uses from the Connector |

The scripts are plain SQL for PostgreSQL and are applied with [Flyway](https://github.com/flyway/flyway) by the
migration container, outside the runtime. See the decision record about
[database migrations](https://github.com/eclipse-edc/Connector/tree/main/docs/developer/decision-records/2026-12-07-database-migrations) for the details.

The migration container of a component is the image `ghcr.io/eclipse-edc/<component>-migrations`, e.g.
`ghcr.io/eclipse-edc/identityhub-migrations`. It is built from this folder with every snapshot build and every
release, see the [Docker images](../launcher/README.md).

With every release, the scripts of a component are attached to the
[GitHub release](https://github.com/eclipse-edc/IdentityHub/releases) as `<component>-migrations-<version>.tar.gz`,
e.g. `identityhub-migrations-1.0.0.tar.gz`. The archive contains all scripts up to that version at its root.

## Rules

- scripts are named `V<version>__<description>.sql`, where the version is the EDC release the script belongs to, e.g.
  `V1.0.0__init.sql`, `V1.0.1__<description>.sql`;
- a release that changes the schema of a component has exactly one script, a release that does not has none;
- a pull request that changes the schema adds its statements to the script of the version under development;
- released scripts are never changed, and no script is added before or between them;
- plain SQL only: no Flyway placeholders, repeatable migrations or callbacks, and no test or seed data.

IdentityHub and IssuerService have tables in common (e.g. `participant_context`, `credential_resource`). The table of
the database attestation source (`issuerservice-database-attestations`) is deployment-specific and not part of the
scripts.
