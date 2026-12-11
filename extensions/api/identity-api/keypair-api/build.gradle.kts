plugins {
    `java-library`
    `maven-publish`
    id("io.swagger.core.v3.swagger-gradle-plugin")
}

dependencies {
    api(libs.edc.spi.core)
    api(project(":spi:identity-hub-spi"))
    api(project(":spi:keypair-spi"))
    implementation(project(":extensions:api:identity-api:identity-api-configuration"))
    implementation(project(":extensions:api:identity-api:validators:keypair-validators"))
    implementation(project(":core:lib:common-lib")) // QueryPages
    implementation(libs.edc.lib.core)
    implementation(libs.jakarta.rsApi)
    implementation(libs.jakarta.annotation)

    testImplementation(libs.edc.junit)
    testImplementation(libs.bundles.restAssured)
    testImplementation(testFixtures(libs.edc.core.jersey))
}

edcBuild {
    swagger {
        apiGroup("identity-api")
    }
}