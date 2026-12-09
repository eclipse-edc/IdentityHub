plugins {
    `java-library`
    `maven-publish`
    id("io.swagger.core.v3.swagger-gradle-plugin")
}

dependencies {
    api(project(":spi:verifiable-credential-spi"))
    implementation(project(":extensions:api:identity-api:identity-api-configuration"))
    implementation(project(":extensions:api:identity-api:validators:verifiable-credential-validators"))
    implementation(libs.edc.spi.core)
    implementation(project(":core:lib:common-lib")) // QueryPages
    implementation(libs.edc.lib.core) // StringUtils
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