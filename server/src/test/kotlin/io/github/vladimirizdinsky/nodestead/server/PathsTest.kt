package io.github.vladimirizdinsky.nodestead.server

import org.yaml.snakeyaml.Yaml
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals

class PathsTest {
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
        val apiConstants = Paths::class.java.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && Modifier.isPublic(it.modifiers) }
            .filter { it.type == String::class.java }
            .map { it.get(null) as String }
            .filter { it.startsWith("/api/") }

        assertEquals(apiConstants.sorted(), Paths.API.sorted())
    }

    @Test
    fun inviteLinkEncodesCode() {
        assertEquals("/invite/abc", Paths.invite("abc"))
        assertEquals("/invite/a%2Fb%20c", Paths.invite("a/b c"))
    }
}
