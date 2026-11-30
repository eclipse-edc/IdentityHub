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

plugins {
    `java-library`
}

dependencies {
    // IssuerService with all major features on the classpath. Which of them are loaded is selected through the
    // "edc.feature.*" configuration, see the "conditional dependency resolution" decision record of the Connector. Without
    // any feature key, the runtime uses the in-memory stores, the in-memory vault and the default key pair service.
    // The APIs are secured with OAuth2.
    api(project(":dist:bom:issuerservice-oauth2-bom"))

    // edc.feature.persistence=postgres, also selects the database attestations
    api(project(":dist:bom:issuerservice-feature-sql-bom"))

    // edc.feature.vault=hashicorp
    runtimeOnly(libs.edc.vault.hashicorp)

    // edc.feature.keypairs=transit, requires edc.feature.vault=hashicorp
    api(project(":core:identity-hub-keypairs-transit"))

    // edc.feature.events=nats
    runtimeOnly(libs.edc.events.nats)

    // edc.feature.nats.auth=nkey
    runtimeOnly(libs.edc.nats.auth.nkey)

    // edc.feature.observability=true selects the Micrometer metrics
    runtimeOnly(libs.edc.micrometer.core)
    runtimeOnly(libs.edc.micrometer.jetty)
    runtimeOnly(libs.edc.micrometer.jersey)

    // the monitors are not bound to a feature. The OpenTelemetry monitor does not emit anything unless an OpenTelemetry
    // SDK or the OpenTelemetry Java agent is present
    runtimeOnly(libs.edc.monitor.console)
    runtimeOnly(libs.edc.monitor.otel)
}

edcBuild {

}
