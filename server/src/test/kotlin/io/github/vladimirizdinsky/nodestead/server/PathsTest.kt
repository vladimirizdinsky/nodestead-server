package io.github.vladimirizdinsky.nodestead.server

import org.yaml.snakeyaml.Yaml
import java.io.File
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PathsTest {
    private val pathConstants: List<String> = Paths::class.java.declaredFields
        .filter { Modifier.isStatic(it.modifiers) && Modifier.isPublic(it.modifiers) }
        .filter { it.type == String::class.java }
        .map { it.get(null) as String }
        .filter { it.startsWith("/") }

    @Test
    fun apiPathsMatchOpenApiPaths() {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("openapi.yaml"))
        val spec: Map<String, Any> = stream.use { Yaml().load(it) }

        @Suppress("UNCHECKED_CAST")
        val specPaths = (checkNotNull(spec["paths"]) { "missing key 'paths'" } as Map<String, Any>).keys

        assertEquals(specPaths.sorted(), Paths.API.sorted())
    }

    @Test
    fun everyApiConstantIsListedInApi() {
        assertEquals(pathConstants.filter { it.startsWith("/api/") }.sorted(), Paths.API.sorted())
    }

    @Test
    fun everyPathWithCodeIsMaskedInLog() {
        assertEquals(
            pathConstants.filter { Paths.CODE_SEGMENT in it }.sorted(),
            Paths.WITH_SECRET_CODE.sorted(),
        )
    }

    @Test
    fun inviteLinkEncodesCode() {
        assertEquals("/invite/abc", Paths.invite("abc"))
        assertEquals("/invite/a%2Fb%20c", Paths.invite("a/b c"))
    }

    @Test
    fun inviteLinkJoinsServerUrl() {
        assertEquals("https://h:8080/invite/c", Paths.inviteLink("https://h:8080", "c"))
        assertEquals("https://h/invite/c", Paths.inviteLink("https://h/", "c"))
    }

    /** Strings and regexes in main sources contain no server paths; comments may mention them. */
    @Test
    fun noPathStringsOutsidePaths() {
        val sources = File("src/main/kotlin")
        assertTrue(sources.isDirectory, "Run from the server module: ${sources.absolutePath}")
        val pathText = Regex("""(?<![/\w])/(api|invite|downloads)\b""")
        val comment = Regex("""^\s*(//|/\*|\*)""")

        val offending = sources.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "Paths.kt" }
            .flatMap { file ->
                file.readLines().withIndex()
                    .filter { (_, line) -> !comment.containsMatchIn(line) && pathText.containsMatchIn(line) }
                    .map { (index, line) -> "${file.path}:${index + 1}: ${line.trim()}" }
            }
            .toList()

        assertTrue(offending.isEmpty(), offending.joinToString("\n"))
    }
}
