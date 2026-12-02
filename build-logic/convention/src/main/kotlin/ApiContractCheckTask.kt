import io.swagger.v3.parser.OpenAPIV3Parser
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.openapitools.openapidiff.core.OpenApiCompare
import org.openapitools.openapidiff.core.output.MarkdownRender
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter

/**
 * Validates the OpenAPI contract and, when a base spec is given, checks API compatibility:
 * a breaking change requires a major bump of `info.version` (the API version).
 */
abstract class ApiContractCheckTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val spec: RegularFileProperty

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val baseSpec: RegularFileProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val specFile = spec.get().asFile
        val current = validate(specFile.absolutePath)
        val reportText = StringBuilder("# API contract check\n\nAPI version: `$current`\n")

        if (baseSpec.isPresent) {
            val baseFile = baseSpec.get().asFile
            val base = validate(baseFile.absolutePath)
            val diff = OpenApiCompare.fromLocations(baseFile.absolutePath, specFile.absolutePath)
            val changes = ByteArrayOutputStream().also { out ->
                OutputStreamWriter(out).use { MarkdownRender().render(diff, it) }
            }.toString()
            reportText.append("Base API version: `$base`\n\n").append(changes.ifBlank { "No changes.\n" })

            when {
                diff.isIncompatible && major(current) <= major(base) -> fail(
                    reportText,
                    "Breaking API change requires a major version bump: $base -> $current",
                )
                diff.isIncompatible -> logger.lifecycle("Breaking API change with major bump: $base -> $current")
                diff.isCompatible && diff.isDifferent -> logger.lifecycle("Compatible API change ($base -> $current)")
                else -> logger.lifecycle("No API change")
            }
        }
        report.get().asFile.writeText(reportText.toString())
    }

    private fun validate(location: String): String {
        val result = OpenAPIV3Parser().readLocation(location, null, null)
        val errors = result.messages.orEmpty()
        val openApi = result.openAPI
        if (openApi == null || errors.isNotEmpty()) {
            throw GradleException("Invalid OpenAPI spec $location:\n" + errors.joinToString("\n"))
        }
        return openApi.info?.version ?: throw GradleException("Missing info.version in $location")
    }

    private fun major(version: String): Int =
        version.substringBefore('.').toIntOrNull() ?: throw GradleException("Invalid API version: $version")

    private fun fail(report: StringBuilder, message: String): Nothing {
        report.append("\n**FAILED:** $message\n")
        this.report.get().asFile.writeText(report.toString())
        throw GradleException(message)
    }
}
