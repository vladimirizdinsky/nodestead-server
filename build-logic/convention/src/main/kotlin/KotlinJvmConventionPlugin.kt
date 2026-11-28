import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

/** Kotlin/JVM module targeting the Raspberry Pi JVM (Java 21). */
class KotlinJvmConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.jvm")

        val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
        val jvmTarget = libs.findVersion("jvm-target").get().requiredVersion

        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.toVersion(jvmTarget)
            targetCompatibility = JavaVersion.toVersion(jvmTarget)
        }
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions {
                this.jvmTarget.set(JvmTarget.fromTarget(jvmTarget))
            }
        }
        dependencies.add("testImplementation", libs.findLibrary("kotlin-test").get())
        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
        }
    }
}
