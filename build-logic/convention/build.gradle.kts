plugins {
    `kotlin-dsl`
}

dependencies {
    compileOnly(libs.kotlin.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("kotlinJvm") {
            id = "nodestead.kotlin.jvm"
            implementationClass = "KotlinJvmConventionPlugin"
        }
    }
}
