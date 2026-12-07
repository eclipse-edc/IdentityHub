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
 *       Metaform Systems, Inc. - remove the schema bootstrapper
 *
 */

plugins {
    `java-library`
}

dependencies {
    api(project(":spi:holder-credential-request-spi"))
    implementation(project(":core:lib:common-lib"))
    implementation(libs.edc.lib.core)
    implementation(libs.edc.sql.lease)
    implementation(libs.edc.spi.core)

    testImplementation(testFixtures(project(":spi:holder-credential-request-spi")))
    testImplementation(testFixtures(libs.edc.sql.test.fixtures))
    testImplementation(libs.edc.junit)
    testImplementation(libs.awaitility)
    // needed by the lease tests: the standard test fixture auto-commits every statement, so a lease is never held by an
    // open transaction
    testImplementation(libs.edc.transaction.local)
}
