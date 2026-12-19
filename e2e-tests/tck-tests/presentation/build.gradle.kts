/*
 *  Copyright (c) 2025 Metaform Systems Inc.
 *
 *  This program and the accompanying materials are made available under the
 *  terms of the Apache License, Version 2.0 which is available at
 *  https://www.apache.org/licenses/LICENSE-2.0
 *
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Contributors:
 *       Metaform Systems Inc. - initial API and implementation
 *       Sopra Steria SE - run the DCP TCK 1.3.0
 *
 */

plugins {
    java
}

dependencies {
    // DCP TCK 1.3.0 declares Titanium JSON-LD 2.0.0 but does not use it; 2.0.0 would replace the version the EDC
    // runtime under test needs (com.apicatalog.jsonld.JsonLdError is gone in 2.0)
    testRuntimeOnly(libs.dcp.testcases) {
        exclude(group = "com.apicatalog", module = "titanium-json-ld")
    }
    testImplementation(libs.bundles.restAssured)
    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.edc.lib.controlplane)

    testImplementation(libs.tck.runtime)
    testImplementation(libs.dcp.system) {
        exclude(group = "com.apicatalog", module = "titanium-json-ld")
    }
    testImplementation(libs.tck.core)
    testImplementation(testFixtures(project(":e2e-tests:identityhub-test-fixtures")))
    testImplementation(libs.junit.platform.launcher)

}

edcBuild {
    publish.set(false)
}
