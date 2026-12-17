package io.github.vladimirizdinsky.nodestead.server

import org.yaml.snakeyaml.Yaml
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PathsTest {
    /** Every path constant of [Paths] (read by reflection, so a new constant can never be missed). */
    private val allPaths: Set<String> = Paths::class.java.declaredFields
        .filter { Modifier.isStatic(it.modifiers) && Modifier.isPublic(it.modifiers) && it.type == String::class.java }
        .map { it.get(null) as String }
        .filter { it.startsWith("/") && it != Paths.API_PREFIX }
        .toSet()

    @Test
    fun apiPathsMatchOpenApiContract() {
        val apiPaths = allPaths.filter { it.startsWith(Paths.API_PREFIX) }.toSet()

        assertEquals(loadSpecPaths(), apiPaths)
    }

    @Test
    fun pagePathsAreNotApiPaths() {
        assertTrue(Paths.INVITE_PAGE in allPaths)
        assertTrue(Paths.APP_DOWNLOAD_PAGE in allPaths)
        assertTrue(allPaths.filterNot { it.startsWith(Paths.API_PREFIX) }.none { it in loadSpecPaths() })
    }

    @Test
    fun inviteEncodesCode() {
        assertEquals("/invite/AbC-123_x", Paths.invite("AbC-123_x"))
        assertEquals("/invite/a%20b", Paths.invite("a b"))
    }

    @Test
    fun inviteLinkJoinsServerUrl() {
        assertEquals("https://h:8080/invite/c", Paths.inviteLink("https://h:8080", "c"))
        assertEquals("https://h/invite/c", Paths.inviteLink("https://h/", "c"))
    }

    @Test
    fun secretCodePrefixesEndBeforeCode() {
        assertEquals(listOf("/api/invitations/", "/invite/"), Paths.secretCodePrefixes)
    }

    private fun loadSpecPaths(): Set<String> {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream("openapi.yaml"))
        val spec: Map<String, Any> = stream.use { Yaml().load(it) }
        @Suppress("UNCHECKED_CAST")
        return (checkNotNull(spec["paths"]) { "missing key 'paths'" } as Map<String, Any>).keys
    }
}
