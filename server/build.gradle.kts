plugins {
    alias(libs.plugins.nodestead.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

application {
    mainClass.set("io.github.vladimirizdinsky.nodestead.server.ApplicationKt")
    applicationName = "nodestead-server"
}

// The server version lives in version.txt (changed only by release-please) and is baked into the jar.
val versionFile = rootProject.layout.projectDirectory.file("version.txt")
val serverVersion = providers.fileContents(versionFile).asText.map { it.trim() }

tasks.processResources {
    val versionValue = serverVersion
    inputs.property("version", versionValue)
    filesMatching("nodestead-version.properties") {
        expand("version" to versionValue.get())
    }
}

tasks.test {
    systemProperty("nodestead.versionFile", rootProject.file("version.txt").absolutePath)
}

// Real drivers (private) are dropped as JARs into `<app home>/drivers` – `/opt/nodestead/drivers` in the
// Docker image. The JVM expands the `*` wildcard to all JARs there; an empty or missing directory is ignored.
tasks.startScripts {
    doLast {
        val scripts = this as CreateStartScripts
        mapOf(
            scripts.unixScript to (Regex("(?m)^CLASSPATH=.*$") to ":\$APP_HOME/drivers/*"),
            scripts.windowsScript to (Regex("(?m)^set CLASSPATH=.*$") to ";%APP_HOME%\\drivers\\*"),
        ).forEach { (script, change) ->
            val (line, entry) = change
            val text = script.readText()
            val match = checkNotNull(line.find(text)) { "No classpath line in start script ${script.name}" }
            script.writeText(text.replaceRange(match.range, match.value + entry))
        }
    }
}

// `nodestead-admin` (bin/ of the distribution): admin CLI talking to the running server over loopback.
// A small heap keeps it next to the server within the container's memory limit; -Xmx wins over JAVA_OPTS'
// MaxRAMPercentage.
val adminStartScripts by tasks.registering(CreateStartScripts::class) {
    mainClass.set("io.github.vladimirizdinsky.nodestead.server.admin.AdminCliKt")
    applicationName = "nodestead-admin"
    outputDir = layout.buildDirectory.dir("adminScripts").get().asFile
    classpath = files(tasks.jar, configurations.runtimeClasspath)
    defaultJvmOpts = listOf("-Xmx32m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1")
}

distributions.main {
    contents {
        from(adminStartScripts) { into("bin") }
    }
}

dependencies {
    implementation(projects.deviceApi)
    // Fake devices are always on the classpath; real drivers (private) take precedence when present.
    runtimeOnly(projects.fakeDrivers)

    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.server.call.logging)
    implementation(libs.ktor.server.config.yaml)
    implementation(libs.ktor.server.html.builder)
    implementation(libs.ktor.server.auth)
    implementation(libs.ktor.server.rate.limit)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.logback.classic)
    implementation(libs.qrcodegen)

    testImplementation(projects.fakeDrivers)
    testImplementation(projects.apiContract)
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.content.negotiation)
    testImplementation(libs.snakeyaml)
}

tasks.test {
    // DriversDirectoryTest checks the generated start scripts.
    inputs.files(tasks.startScripts).withPropertyName("startScripts")
    systemProperty("nodestead.startScriptsDir", layout.buildDirectory.dir("scripts").get().asFile.absolutePath)
}
