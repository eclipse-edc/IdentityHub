/*
 *  Copyright (c) 2026 Metaform Systems, Inc.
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

package org.eclipse.edc.test.bom;

import io.nats.client.NKey;
import io.nats.client.Nats;
import io.nats.client.Options;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.vault.VaultContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.List;
import java.util.Map;

/**
 * Starts the infrastructure that the feature-bound extensions of an all-in-one runtime need, apart from the database: a
 * HashiCorp Vault with the transit secrets engine and a NATS server that only accepts connections which authenticate with
 * an NKey. {@link #config()} selects the features and points them to that infrastructure.
 */
public class FeatureInfrastructure implements BeforeAllCallback, AfterAllCallback {

    public static final String EVENTS_STREAM = "events";
    private static final String VAULT_TOKEN = "root";

    private VaultContainer<?> vault;
    private GenericContainer<?> nats;
    private NKey nkey;
    private Path nkeySeedFile;

    @Override
    public void beforeAll(ExtensionContext context) throws Exception {
        vault = new VaultContainer<>("hashicorp/vault:1.18.3")
                .withVaultToken(VAULT_TOKEN)
                .withEnv("SKIP_SETCAP", "true");
        vault.start();
        vault.execInContainer("vault", "secrets", "enable", "transit");

        nkey = NKey.createUser(new SecureRandom());
        nkeySeedFile = Files.createTempFile("nats", ".nk");
        Files.writeString(nkeySeedFile, new String(nkey.getSeed()));
        var natsConf = """
                port: 4222
                jetstream {}
                authorization {
                  users [
                    { nkey: "%s" }
                  ]
                }
                """.formatted(new String(nkey.getPublicKey()));
        nats = new GenericContainer<>("nats:2.9.22")
                .withCopyToContainer(Transferable.of(natsConf), "/etc/nats/nats.conf")
                .withCommand("-c", "/etc/nats/nats.conf")
                .withExposedPorts(4222)
                .waitingFor(Wait.forListeningPort());
        nats.start();
    }

    @Override
    public void afterAll(ExtensionContext context) throws Exception {
        nats.stop();
        vault.stop();
        Files.deleteIfExists(nkeySeedFile);
    }

    /**
     * The configuration that selects the HashiCorp Vault, the transit key pairs, the NATS event publishing, the NKey
     * authentication and the metrics.
     */
    public Map<String, String> config() {
        return Map.ofEntries(
                Map.entry("edc.feature.vault", "hashicorp"),
                Map.entry("edc.vault.hashicorp.url", "http://%s:%d".formatted(vault.getHost(), vault.getMappedPort(8200))),
                Map.entry("edc.vault.hashicorp.token", VAULT_TOKEN),

                Map.entry("edc.feature.keypairs", "transit"),

                Map.entry("edc.feature.events", "nats"),
                Map.entry("edc.events.nats.url", natsUrl()),
                Map.entry("edc.events.nats.stream", EVENTS_STREAM),

                Map.entry("edc.feature.nats.auth", "nkey"),
                Map.entry("edc.nats.auth.nkey.seed.path", nkeySeedFile.toString()),

                Map.entry("edc.feature.observability", "true"));
    }

    /**
     * The names of the streams on the NATS server, read over a connection that authenticates with the NKey.
     */
    public List<String> natsStreams() {
        var options = new Options.Builder()
                .server(natsUrl())
                .authHandler(Nats.staticCredentials(null, nkey.getSeed()))
                .build();
        try (var connection = Nats.connect(options)) {
            return connection.jetStreamManagement().getStreamNames();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private String natsUrl() {
        return "nats://%s:%d".formatted(nats.getHost(), nats.getMappedPort(4222));
    }
}
