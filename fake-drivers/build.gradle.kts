plugins {
    alias(libs.plugins.nodestead.kotlin.jvm)
}

dependencies {
    api(projects.deviceApi)
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.kotlinx.coroutines.test)
}
