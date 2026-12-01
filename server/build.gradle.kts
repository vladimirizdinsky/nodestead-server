plugins {
    alias(libs.plugins.nodestead.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

application {
    mainClass.set("io.github.vladimirizdinsky.nodestead.server.ApplicationKt")
    applicationName = "nodestead-server"
}

dependencies {
    implementation(projects.deviceApi)
    // Fake devices are always on the classpath; real drivers (private) take precedence when present.
    runtimeOnly(projects.fakeDrivers)

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.config.yaml)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.logback.classic)

    testImplementation(projects.fakeDrivers)
    testImplementation(projects.apiContract)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.snakeyaml)
}
