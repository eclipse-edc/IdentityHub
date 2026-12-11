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
 *       Metaform Systems, Inc. - use the rest-assured bundle
 *
 */

plugins {
    java
}

dependencies {
    testImplementation(libs.edc.junit)
    testImplementation(libs.bundles.restAssured)
    testImplementation(libs.awaitility)

    // for the all-in-one BOMs with all features enabled. No module that contains extensions: a class that is on the
    // classpath of the test is not loaded by the classloader of the runtime
    testImplementation(project(":spi:keypair-spi"))
    testImplementation(libs.edc.lib.core)
    testImplementation(testFixtures(libs.edc.sql.test.fixtures))
    testImplementation(libs.nats)
    testImplementation(libs.testcontainers.junit)
    testImplementation(libs.testcontainers.postgres)
    testImplementation(libs.testcontainers.vault)
}

edcBuild {
    publish.set(false)
}
