plugins {
    `kotlin-dsl`
}

dependencies {
    compileOnly(libs.kotlin.gradlePlugin)
    implementation(libs.openapi.diff.core)
}

gradlePlugin {
    plugins {
        register("kotlinJvm") {
            id = "nodestead.kotlin.jvm"
            implementationClass = "KotlinJvmConventionPlugin"
        }
        register("apiContract") {
            id = "nodestead.api.contract"
            implementationClass = "ApiContractConventionPlugin"
        }
    }
}
