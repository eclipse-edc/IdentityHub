/*
 *  Copyright (c) 2024 Bayerische Motoren Werke Aktiengesellschaft (BMW AG)
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Bayerische Motoren Werke Aktiengesellschaft (BMW AG) - initial API and implementation
 *       Metaform Systems, Inc. - apply the migration scripts with Flyway
 *
 */

package org.eclipse.edc.test.bom;


import io.nats.client.Options;
import org.eclipse.edc.identityhub.spi.keypair.KeyPairService;
import org.eclipse.edc.junit.annotations.EndToEndTest;
import org.eclipse.edc.junit.extensions.EmbeddedRuntime;
import org.eclipse.edc.junit.extensions.RuntimeExtension;
import org.eclipse.edc.junit.extensions.RuntimePerMethodExtension;
import org.eclipse.edc.spi.EdcException;
import org.eclipse.edc.spi.security.SignatureService;
import org.eclipse.edc.spi.system.ExecutorInstrumentation;
import org.eclipse.edc.spi.system.configuration.ConfigFactory;
import org.eclipse.edc.sql.QueryExecutor;
import org.eclipse.edc.sql.testfixtures.PostgresqlEndToEndExtension;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.HashMap;
import java.util.Map;

import static io.restassured.RestAssured.given;
import static java.lang.String.valueOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.eclipse.edc.util.io.Ports.getFreePort;
import static org.hamcrest.Matchers.equalTo;


public class BomSmokeTests {
    abstract static class SmokeTest {
        public static final String DEFAULT_PORT = "8080";
        public static final String DEFAULT_PATH = "/api";

        @Test
        void assertRuntimeReady() {
            await().untilAsserted(() -> given()
                    .baseUri("http://localhost:" + DEFAULT_PORT + DEFAULT_PATH + "/check/startup")
                    .get()
                    .then()
                    .statusCode(200)
                    .log().ifValidationFails()
                    .body("isSystemHealthy", equalTo(true)));

        }
    }

    @Nested
    @EndToEndTest
    class IdentityHub extends SmokeTest {

        @RegisterExtension
        protected RuntimeExtension runtime =
                new RuntimePerMethodExtension(new EmbeddedRuntime("identityhub-bom", ":dist:bom:identityhub-bom")
                        .configurationProvider(() -> ConfigFactory.fromMap(new HashMap<>() {
                            {
                                put("web.http.port", DEFAULT_PORT);
                                put("web.http.path", DEFAULT_PATH);
                                put("edc.ih.iam.publickey.path", "/some/path/to/key.pem");
                                put("web.http.credentials.port", valueOf(getFreePort()));
                                put("web.http.credentials.path", "/api/credentials");
                                put("web.http.identity.port", valueOf(getFreePort()));
                                put("web.http.identity.path", "/api/identity");
                                put("web.http.accounts.port", valueOf(getFreePort()));
                                put("web.http.accounts.path", "/api/accounts");
                                put("web.http.version.port", valueOf(getFreePort()));
                                put("web.http.version.path", "/api/version");
                                put("web.http.sts.port", valueOf(getFreePort()));
                                put("web.http.sts.path", "/api/sts");
                                put("web.http.did.port", valueOf(getFreePort()));
                                put("web.http.did.path", "/api/did");
                                // interaction with embedded STS
                                put("edc.iam.sts.publickey.id", "test-public-key");
                                put("edc.iam.sts.privatekey.alias", "test-private-key");

                            }
                        })));
    }

    @Nested
    @EndToEndTest
    class IdentityHubWithTransit extends SmokeTest {

        @RegisterExtension
        protected RuntimeExtension runtime =
                new RuntimePerMethodExtension(new EmbeddedRuntime("identityhub-bom", ":dist:bom:identityhub-bom", ":core:identity-hub-keypairs-transit")
                        .configurationProvider(() -> ConfigFactory.fromMap(new HashMap<>() {
                            {
                                put("web.http.port", DEFAULT_PORT);
                                put("web.http.path", DEFAULT_PATH);
                                put("edc.ih.iam.publickey.path", "/some/path/to/key.pem");
                                put("web.http.credentials.port", valueOf(getFreePort()));
                                put("web.http.credentials.path", "/api/credentials");
                                put("web.http.identity.port", valueOf(getFreePort()));
                                put("web.http.identity.path", "/api/identity");
                                put("web.http.accounts.port", valueOf(getFreePort()));
                                put("web.http.accounts.path", "/api/accounts");
                                put("web.http.version.port", valueOf(getFreePort()));
                                put("web.http.version.path", "/api/version");
                                put("web.http.sts.port", valueOf(getFreePort()));
                                put("web.http.sts.path", "/api/sts");
                                put("web.http.did.port", valueOf(getFreePort()));
                                put("web.http.did.path", "/api/did");
                                // interaction with embedded STS
                                put("edc.iam.sts.publickey.id", "test-public-key");
                                put("edc.iam.sts.privatekey.alias", "test-private-key");

                                // the transit extensions are only loaded if their feature is selected
                                put("edc.feature.keypairs", "transit");
                                // vault config: the transit extension needs the HashiCorp Vault extensions, which are only
                                // loaded if the feature is selected
                                put("edc.feature.vault", "hashicorp");
                                put("edc.vault.hashicorp.url", "http://example.com/vault");
                                put("edc.vault.hashicorp.token", "test token");
                                put("edc.vault.hashicorp.health.check.enabled", "false"); // not needed here
                            }
                        })));
    }

    /**
     * The transit extensions are on the classpath, but "edc.feature.keypairs" is not configured: they are not loaded, and
     * the runtime starts with the default key pair service and without a HashiCorp Vault.
     */
    @Nested
    @EndToEndTest
    class IdentityHubWithTransitNotSelected extends SmokeTest {

        @RegisterExtension
        protected RuntimeExtension runtime =
                new RuntimePerMethodExtension(new EmbeddedRuntime("identityhub-bom", ":dist:bom:identityhub-bom", ":core:identity-hub-keypairs-transit")
                        .configurationProvider(() -> ConfigFactory.fromMap(new HashMap<>() {
                            {
                                put("web.http.port", DEFAULT_PORT);
                                put("web.http.path", DEFAULT_PATH);
                                put("edc.ih.iam.publickey.path", "/some/path/to/key.pem");
                                put("web.http.credentials.port", valueOf(getFreePort()));
                                put("web.http.credentials.path", "/api/credentials");
                                put("web.http.identity.port", valueOf(getFreePort()));
                                put("web.http.identity.path", "/api/identity");
                                put("web.http.accounts.port", valueOf(getFreePort()));
                                put("web.http.accounts.path", "/api/accounts");
                                put("web.http.version.port", valueOf(getFreePort()));
                                put("web.http.version.path", "/api/version");
                                put("web.http.sts.port", valueOf(getFreePort()));
                                put("web.http.sts.path", "/api/sts");
                                put("web.http.did.port", valueOf(getFreePort()));
                                put("web.http.did.path", "/api/did");
                                // interaction with embedded STS
                                put("edc.iam.sts.publickey.id", "test-public-key");
                                put("edc.iam.sts.privatekey.alias", "test-private-key");
                            }
                        })));
    }

    @Nested
    @EndToEndTest
    class IdentityHubOauth2 extends SmokeTest {

        @RegisterExtension
        protected RuntimeExtension runtime =
                new RuntimePerMethodExtension(new EmbeddedRuntime("identityhub-oauth2-bom", ":dist:bom:identityhub-oauth2-bom")
                        .configurationProvider(() -> ConfigFactory.fromMap(new HashMap<>() {
                            {
                                put("web.http.port", DEFAULT_PORT);
                                put("web.http.path", DEFAULT_PATH);
                                put("edc.ih.iam.publickey.path", "/some/path/to/key.pem");
                                put("web.http.credentials.port", valueOf(getFreePort()));
                                put("web.http.credentials.path", "/api/credentials");
                                put("web.http.identity.port", valueOf(getFreePort()));
                                put("web.http.identity.path", "/api/identity");
                                put("web.http.accounts.port", valueOf(getFreePort()));
                                put("web.http.accounts.path", "/api/accounts");
                                put("web.http.version.port", valueOf(getFreePort()));
                                put("web.http.version.path", "/api/version");
                                put("web.http.sts.port", valueOf(getFreePort()));
                                put("web.http.sts.path", "/api/sts");
                                put("web.http.did.port", valueOf(getFreePort()));
                                put("web.http.did.path", "/api/did");
                                // interaction with embedded STS
                                put("edc.iam.sts.publickey.id", "test-public-key");
                                put("edc.iam.sts.privatekey.alias", "test-private-key");

                                //this is specific to the oauth2-bom
                                put("edc.iam.oauth2.issuer", "your-expected-issuer");
                                put("edc.iam.oauth2.jwks.url", "https://example.com/jwks.json");
                            }
                        })));
    }

    @Nested
    @EndToEndTest
    class IssuerService extends SmokeTest {
        @RegisterExtension
        protected RuntimeExtension runtime =
                new RuntimePerMethodExtension(new EmbeddedRuntime("issuer-service-bom", ":dist:bom:issuerservice-bom")
                        .configurationProvider(() -> ConfigFactory.fromMap(new HashMap<>() {
                            {
                                put("web.http.port", DEFAULT_PORT);
                                put("web.http.path", DEFAULT_PATH);
                                put("web.http.version.port", valueOf(getFreePort()));
                                put("web.http.version.path", "/api/version");
                                put("web.http.did.port", valueOf(getFreePort()));
                                put("web.http.did.path", "/api/did");
                                put("web.http.issuance.port", valueOf(getFreePort()));
                                put("edc.sts.account.api.url", "https://sts.com/accounts");
                                put("edc.sts.accounts.api.auth.header.value", "password");
                                // interaction with embedded STS
                                put("edc.iam.sts.publickey.id", "test-public-key");
                                put("edc.iam.sts.privatekey.alias", "test-private-key");
                            }
                        })));
    }

    /**
     * The SQL stores are on the classpath, but "edc.feature.persistence" is not configured: none of the SQL extensions is
     * loaded, and the runtime starts with the in-memory stores and without a database.
     */
    @Nested
    @EndToEndTest
    class IdentityHubWithSqlNotSelected extends SmokeTest {

        @RegisterExtension
        protected RuntimeExtension runtime =
                new RuntimePerMethodExtension(new EmbeddedRuntime("identityhub-sql-bom", ":dist:bom:identityhub-bom", ":dist:bom:identityhub-feature-sql-bom")
                        .configurationProvider(() -> ConfigFactory.fromMap(new HashMap<>() {
                            {
                                put("web.http.port", DEFAULT_PORT);
                                put("web.http.path", DEFAULT_PATH);
                                put("edc.ih.iam.publickey.path", "/some/path/to/key.pem");
                                put("web.http.credentials.port", valueOf(getFreePort()));
                                put("web.http.credentials.path", "/api/credentials");
                                put("web.http.identity.port", valueOf(getFreePort()));
                                put("web.http.identity.path", "/api/identity");
                                put("web.http.accounts.port", valueOf(getFreePort()));
                                put("web.http.accounts.path", "/api/accounts");
                                put("web.http.version.port", valueOf(getFreePort()));
                                put("web.http.version.path", "/api/version");
                                put("web.http.sts.port", valueOf(getFreePort()));
                                put("web.http.sts.path", "/api/sts");
                                put("web.http.did.port", valueOf(getFreePort()));
                                put("web.http.did.path", "/api/did");
                                // interaction with embedded STS
                                put("edc.iam.sts.publickey.id", "test-public-key");
                                put("edc.iam.sts.privatekey.alias", "test-private-key");
                            }
                        })));
    }

    /**
     * The SQL stores and the database attestations are on the classpath, but "edc.feature.persistence" is not configured:
     * none of the SQL extensions is loaded, and the runtime starts with the in-memory stores and without a database.
     */
    @Nested
    @EndToEndTest
    class IssuerServiceWithSqlNotSelected extends SmokeTest {
        @RegisterExtension
        protected RuntimeExtension runtime =
                new RuntimePerMethodExtension(new EmbeddedRuntime("issuer-service-sql-bom", ":dist:bom:issuerservice-bom", ":dist:bom:issuerservice-feature-sql-bom")
                        .configurationProvider(() -> ConfigFactory.fromMap(new HashMap<>() {
                            {
                                put("web.http.port", DEFAULT_PORT);
                                put("web.http.path", DEFAULT_PATH);
                                put("web.http.version.port", valueOf(getFreePort()));
                                put("web.http.version.path", "/api/version");
                                put("web.http.did.port", valueOf(getFreePort()));
                                put("web.http.did.path", "/api/did");
                                put("web.http.issuance.port", valueOf(getFreePort()));
                                put("edc.sts.account.api.url", "https://sts.com/accounts");
                                put("edc.sts.accounts.api.auth.header.value", "password");
                                // interaction with embedded STS
                                put("edc.iam.sts.publickey.id", "test-public-key");
                                put("edc.iam.sts.privatekey.alias", "test-private-key");
                            }
                        })));
    }

    /**
     * The IdentityHub all-in-one BOM with every feature enabled: SQL persistence, the HashiCorp Vault, the transit key
     * pairs, NATS event publishing, NKey authentication of the NATS connection and metrics.
     */
    @Nested
    @EndToEndTest
    class IdentityHubAllInOne extends SmokeTest {

        @RegisterExtension
        static final PostgresqlEndToEndExtension POSTGRES = new PostgresqlEndToEndExtension().withMigrations("identityhub");

        @RegisterExtension
        static final FeatureInfrastructure INFRASTRUCTURE = new FeatureInfrastructure();

        @RegisterExtension
        protected RuntimeExtension runtime =
                new RuntimePerMethodExtension(new EmbeddedRuntime("identityhub-all-in-one", ":dist:bom:identityhub-all-in-one")
                        // selects edc.feature.persistence=postgres
                        .configurationProvider(POSTGRES::config)
                        .configurationProvider(() -> ConfigFactory.fromMap(INFRASTRUCTURE.config()))
                        .configurationProvider(() -> ConfigFactory.fromMap(identityHubAllInOneConfig())));

        @Test
        @Override
        void assertRuntimeReady() {
            super.assertRuntimeReady();
            assertAllFeaturesLoaded(runtime, INFRASTRUCTURE);
        }
    }

    /**
     * The IdentityHub all-in-one BOM without any "edc.feature.*" key: it must start without additional infrastructure,
     * using the in-memory stores, the in-memory vault and the default key pair service.
     */
    @Nested
    @EndToEndTest
    class IdentityHubAllInOneDefaults extends SmokeTest {

        @RegisterExtension
        protected RuntimeExtension runtime =
                new RuntimePerMethodExtension(new EmbeddedRuntime("identityhub-all-in-one-defaults", ":dist:bom:identityhub-all-in-one")
                        .configurationProvider(() -> ConfigFactory.fromMap(identityHubAllInOneConfig())));

        @Test
        @Override
        void assertRuntimeReady() {
            super.assertRuntimeReady();
            assertNoFeatureLoaded(runtime);
        }
    }

    /**
     * The IssuerService all-in-one BOM with every feature enabled: SQL persistence, the HashiCorp Vault, the transit key
     * pairs, NATS event publishing, NKey authentication of the NATS connection and metrics.
     */
    @Nested
    @EndToEndTest
    class IssuerServiceAllInOne extends SmokeTest {

        @RegisterExtension
        static final PostgresqlEndToEndExtension POSTGRES = new PostgresqlEndToEndExtension().withMigrations("issuerservice");

        @RegisterExtension
        static final FeatureInfrastructure INFRASTRUCTURE = new FeatureInfrastructure();

        @RegisterExtension
        protected RuntimeExtension runtime =
                new RuntimePerMethodExtension(new EmbeddedRuntime("issuerservice-all-in-one", ":dist:bom:issuerservice-all-in-one")
                        // selects edc.feature.persistence=postgres
                        .configurationProvider(POSTGRES::config)
                        .configurationProvider(() -> ConfigFactory.fromMap(INFRASTRUCTURE.config()))
                        .configurationProvider(() -> ConfigFactory.fromMap(issuerServiceAllInOneConfig())));

        @Test
        @Override
        void assertRuntimeReady() {
            super.assertRuntimeReady();
            assertAllFeaturesLoaded(runtime, INFRASTRUCTURE);
        }
    }

    /**
     * The IssuerService all-in-one BOM without any "edc.feature.*" key: it must start without additional infrastructure,
     * using the in-memory stores, the in-memory vault and the default key pair service.
     */
    @Nested
    @EndToEndTest
    class IssuerServiceAllInOneDefaults extends SmokeTest {

        @RegisterExtension
        protected RuntimeExtension runtime =
                new RuntimePerMethodExtension(new EmbeddedRuntime("issuerservice-all-in-one-defaults", ":dist:bom:issuerservice-all-in-one")
                        .configurationProvider(() -> ConfigFactory.fromMap(issuerServiceAllInOneConfig())));

        @Test
        @Override
        void assertRuntimeReady() {
            super.assertRuntimeReady();
            assertNoFeatureLoaded(runtime);
        }
    }

    private static Map<String, String> identityHubAllInOneConfig() {
        return new HashMap<>() {
            {
                put("web.http.port", SmokeTest.DEFAULT_PORT);
                put("web.http.path", SmokeTest.DEFAULT_PATH);
                put("edc.ih.iam.publickey.path", "/some/path/to/key.pem");
                put("web.http.credentials.port", valueOf(getFreePort()));
                put("web.http.credentials.path", "/api/credentials");
                put("web.http.identity.port", valueOf(getFreePort()));
                put("web.http.identity.path", "/api/identity");
                put("web.http.accounts.port", valueOf(getFreePort()));
                put("web.http.accounts.path", "/api/accounts");
                put("web.http.version.port", valueOf(getFreePort()));
                put("web.http.version.path", "/api/version");
                put("web.http.sts.port", valueOf(getFreePort()));
                put("web.http.sts.path", "/api/sts");
                put("web.http.did.port", valueOf(getFreePort()));
                put("web.http.did.path", "/api/did");
                // interaction with embedded STS
                put("edc.iam.sts.publickey.id", "test-public-key");
                put("edc.iam.sts.privatekey.alias", "test-private-key");
                // the all-in-one BOM secures the APIs with OAuth2
                put("edc.iam.oauth2.issuer", "your-expected-issuer");
                put("edc.iam.oauth2.jwks.url", "https://example.com/jwks.json");
            }
        };
    }

    private static Map<String, String> issuerServiceAllInOneConfig() {
        return new HashMap<>() {
            {
                put("web.http.port", SmokeTest.DEFAULT_PORT);
                put("web.http.path", SmokeTest.DEFAULT_PATH);
                put("web.http.version.port", valueOf(getFreePort()));
                put("web.http.version.path", "/api/version");
                put("web.http.did.port", valueOf(getFreePort()));
                put("web.http.did.path", "/api/did");
                put("web.http.issuance.port", valueOf(getFreePort()));
                put("edc.sts.account.api.url", "https://sts.com/accounts");
                put("edc.sts.accounts.api.auth.header.value", "password");
                // interaction with embedded STS
                put("edc.iam.sts.publickey.id", "test-public-key");
                put("edc.iam.sts.privatekey.alias", "test-private-key");
                // the all-in-one BOM secures the APIs with OAuth2
                put("edc.iam.oauth2.issuer", "your-expected-issuer");
                put("edc.iam.oauth2.jwks.url", "https://example.com/jwks.json");
            }
        };
    }

    /**
     * Every assertion fails if the extensions of its feature are not loaded.
     */
    private static void assertAllFeaturesLoaded(RuntimeExtension runtime, FeatureInfrastructure infrastructure) {
        // persistence
        assertThat(runtime.getService(QueryExecutor.class)).isNotNull();
        // vault: the HashiCorp Vault extension is the only provider of the signature service
        assertThat(runtime.getService(SignatureService.class)).isNotNull();
        // key pairs: the transit extension replaces the default key pair service
        assertThat(runtime.getService(KeyPairService.class).getClass().getSimpleName()).isEqualTo("TransitKeyPairService");
        // NATS authentication: the NKey extension contributes the connection options
        assertThat(runtime.getService(Options.class)).isNotNull();
        // event publishing created its stream, on a server that only accepts NKey-authenticated connections
        assertThat(infrastructure.natsStreams()).contains(FeatureInfrastructure.EVENTS_STREAM);
        // observability: the Micrometer extension replaces the default executor instrumentation. Micrometer itself must
        // not be on the classpath of this test, otherwise its classes are not loaded by the runtime's classloader
        assertThat(runtime.getService(ExecutorInstrumentation.class).getClass().getSimpleName()).contains("Micrometer");
    }

    private static void assertNoFeatureLoaded(RuntimeExtension runtime) {
        // neither SQL persistence, nor the HashiCorp Vault, nor the NKey authentication
        assertThatThrownBy(() -> runtime.getService(QueryExecutor.class)).isInstanceOf(EdcException.class);
        assertThatThrownBy(() -> runtime.getService(SignatureService.class)).isInstanceOf(EdcException.class);
        assertThatThrownBy(() -> runtime.getService(Options.class)).isInstanceOf(EdcException.class);
        // the default key pair service
        assertThat(runtime.getService(KeyPairService.class).getClass().getSimpleName()).isNotEqualTo("TransitKeyPairService");
        // no metrics
        assertThat(runtime.getService(ExecutorInstrumentation.class).getClass().getSimpleName()).doesNotContain("Micrometer");
    }
}
