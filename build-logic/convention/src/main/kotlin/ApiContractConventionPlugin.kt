import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.register

/**
 * Adds `checkApiContract`: validates `src/main/resources/openapi.yaml` and, with
 * `-PapiBaseSpec=<path>` (the spec from the target branch), fails on a breaking change without a major bump.
 */
class ApiContractConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) {
        with(target) { configure() }
    }

    private fun Project.configure() {
        pluginManager.apply("java-library")

        val checkApiContract = tasks.register<ApiContractCheckTask>("checkApiContract") {
            group = "verification"
            description = "Validates the OpenAPI contract and checks compatibility with -PapiBaseSpec."
            spec.set(layout.projectDirectory.file("src/main/resources/openapi.yaml"))
            providers.gradleProperty("apiBaseSpec").orNull?.let { baseSpec.set(file(it)) }
            report.set(layout.buildDirectory.file("reports/api-contract/report.md"))
        }
        tasks.named("check") { dependsOn(checkApiContract) }
    }
}
