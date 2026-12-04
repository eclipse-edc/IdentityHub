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
 *       Metaform Systems Inc. - status list managers per status list type
 *
 */


plugins {
    `java-library`
}

dependencies {
    api(project(":spi:identity-hub-spi"))
    api(project(":spi:verifiable-credential-spi"))
    api(project(":spi:issuerservice:issuerservice-holder-spi"))
    api(project(":spi:issuerservice:issuerservice-issuance-spi"))
    api(project(":spi:issuerservice:issuerservice-credential-spi"))
    api(project(":protocols:dcp:dcp-spi"))
    api(project(":protocols:dcp:dcp-issuer:dcp-issuer-spi"))
    api(libs.edc.spi.core)
    implementation(libs.edc.vc.jwt)
    implementation(project(":core:lib:common-lib"))
    implementation(libs.edc.lib.core)
    implementation(libs.nimbus.jwt)
    implementation(libs.opentelemetry.instrumentation.annotations)
    implementation(libs.opentelemetry.api)
    testImplementation(libs.edc.junit)
    testImplementation(testFixtures(project(":spi:verifiable-credential-spi")))
}

