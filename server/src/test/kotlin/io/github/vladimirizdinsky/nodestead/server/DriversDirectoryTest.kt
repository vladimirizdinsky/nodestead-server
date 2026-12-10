package io.github.vladimirizdinsky.nodestead.server

import io.github.vladimirizdinsky.nodestead.device.DeviceDriver
import io.github.vladimirizdinsky.nodestead.device.DeviceRegistry
import java.io.File
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import javax.tools.ToolProvider
import kotlin.io.path.createDirectories
import kotlin.io.path.outputStream
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Real drivers are not a build dependency: they are JARs in the `drivers` directory
 * (`/opt/nodestead/drivers` in the Docker image) that the start script puts on the classpath.
 */
class DriversDirectoryTest {
    @Test
    fun driverJarOnClasspathIsPickedUpAndTakesPrecedenceOverFakeDrivers() {
        val dir = Files.createTempDirectory("nodestead-drivers")
        try {
            val jar = buildDriverJar(dir)
            URLClassLoader(arrayOf(jar.toUri().toURL()), javaClass.classLoader).use { loader ->
                val registry = DeviceRegistry.fromClasspath(loader)

                assertEquals(listOf("test-real"), registry.activeDrivers.map { it.id })
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun withoutDriverJarsFakeDriversAreUsed() {
        val registry = DeviceRegistry.fromClasspath(javaClass.classLoader)

        assertEquals(listOf("fake"), registry.activeDrivers.map { it.id })
    }

    @Test
    fun startScriptsAddDriversDirectoryToClasspath() {
        val scripts = File(System.getProperty("nodestead.startScriptsDir"))

        val unix = scripts.resolve("nodestead-server").readLines().single { it.startsWith("CLASSPATH=") }
        assertTrue(unix.endsWith(":\$APP_HOME/drivers/*"), unix)
        val windows = scripts.resolve("nodestead-server.bat").readLines().single { it.startsWith("set CLASSPATH=") }
        assertTrue(windows.endsWith(";%APP_HOME%\\drivers\\*"), windows)
    }

    /** Compiles a minimal real (non-simulated) driver and packs it with its `ServiceLoader` entry. */
    private fun buildDriverJar(dir: Path): Path {
        val source = dir.resolve("src/test/drivers/TestRealDriver.java")
        source.parent.createDirectories()
        source.writeText(
            """
            package test.drivers;

            import io.github.vladimirizdinsky.nodestead.device.Device;
            import io.github.vladimirizdinsky.nodestead.device.DeviceDriver;
            import java.util.List;

            public final class TestRealDriver implements DeviceDriver {
                @Override public String getId() { return "test-real"; }
                @Override public boolean isSimulated() { return false; }
                @Override public List<Device> createDevices() { return List.of(); }
            }
            """.trimIndent(),
        )
        val classes = dir.resolve("classes").createDirectories()
        val deviceApi = File(DeviceDriver::class.java.protectionDomain.codeSource.location.toURI()).path
        val compiler = checkNotNull(ToolProvider.getSystemJavaCompiler()) { "Tests must run on a JDK" }
        val result = compiler.run(null, null, null, "-d", classes.toString(), "-cp", deviceApi, source.toString())
        assertEquals(0, result, "Test driver failed to compile")

        val jar = dir.resolve("test-driver.jar")
        JarOutputStream(jar.outputStream()).use { out ->
            out.putNextEntry(JarEntry("META-INF/services/${DeviceDriver::class.java.name}"))
            out.write("test.drivers.TestRealDriver\n".toByteArray())
            out.putNextEntry(JarEntry("test/drivers/TestRealDriver.class"))
            out.write(Files.readAllBytes(classes.resolve("test/drivers/TestRealDriver.class")))
        }
        return jar
    }
}
