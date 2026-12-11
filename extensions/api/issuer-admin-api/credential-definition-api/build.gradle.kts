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
 *       Metaform Systems Inc. - multiple DCP profiles per issuer
 *       Metaform Systems, Inc. - use the rest-assured bundle
 *
 */

plugins {
    `java-library`
    `maven-publish`
    id("io.swagger.core.v3.swagger-gradle-plugin")
}

dependencies {
    api(project(":spi:issuerservice:issuerservice-issuance-spi"))
    api(project(":spi:verifiable-credential-spi"))
    implementation(project(":protocols:dcp:dcp-issuer:dcp-issuer-spi"))
    implementation(project(":extensions:api:issuer-admin-api:issuer-admin-api-configuration"))
    implementation(libs.edc.spi.core)
    implementation(libs.jakarta.rsApi)
    implementation(libs.jakarta.annotation)


    testImplementation(libs.edc.junit)
    testImplementation(testFixtures(libs.edc.core.jersey))
    testImplementation(libs.bundles.restAssured)
}

edcBuild {
    swagger {
        apiGroup("issuer-admin-api")
    }
}
