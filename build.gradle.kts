import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.PrepareSandboxTask
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "dev.novafile"
// publishLocalRepo builds <version>.<yyyyMMdd>.<HHmmss>, so every local build counts as an update for the IDE.
val publishingLocally = gradle.startParameter.taskNames.any { it.substringAfterLast(':') == "publishLocalRepo" }
version = providers.gradleProperty("pluginVersion").getOrElse("0.3.0").let { base ->
    if (publishingLocally) base + "." + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd.HHmmss")) else base
}

val pluginSinceBuild = "262"
val platformVersion = providers.gradleProperty("platformVersion").get()
val localIde = providers.gradleProperty("localIde").orNull

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        if (localIde != null) local(localIde) else intellijIdea(platformVersion)
        bundledPlugin("org.jetbrains.plugins.textmate")
        bundledModule("intellij.platform.lsp")
        pluginVerifier()
        testFramework(TestFrameworkType.Platform)
    }
    // Runs the bundled nvf-lsp.wasm in-process when no native server is installed.
    implementation(platform("com.dylibso.chicory:bom:1.7.5"))
    implementation("com.dylibso.chicory:runtime")
    implementation("com.dylibso.chicory:wasi")
    implementation("com.dylibso.chicory:compiler")
    testImplementation("junit:junit:4.13.2")
}

intellijPlatform {
    pluginConfiguration {
        version = project.version.toString()
        changeNotes = providers.fileContents(layout.projectDirectory.file("CHANGELOG.md")).asText.map { md ->
            // The latest release's section, as simple HTML.
            md.substringAfter("\n## ").substringAfter("\n").substringBefore("\n## ").trim().lines()
                .joinToString("\n", "<ul>\n", "\n</ul>") { "<li>" + it.removePrefix("- ").trim().replace(Regex("`([^`]+)`"), "<code>$1</code>") + "</li>" }
        }
        ideaVersion {
            sinceBuild = pluginSinceBuild
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        ides {
            if (localIde != null) {
                local(file(localIde))
            } else {
                create(IntelliJPlatformType.IntellijIdea, platformVersion)
                create(IntelliJPlatformType.RustRover, platformVersion)
            }
        }
        // With a local IDE, its bundled plugins are all we need; don't ask the Marketplace.
        if (localIde != null) freeArgs = listOf("-offline")
        failureLevel = listOf(VerifyPluginTask.FailureLevel.COMPATIBILITY_PROBLEMS, VerifyPluginTask.FailureLevel.INVALID_PLUGIN)
    }
    // Signing and Marketplace publishing read their secrets from the environment (see .github/workflows/release.yml).
    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }
    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
        // Pre-releases like 0.3.0-beta.1 go to the "beta" channel.
        channels = provider { listOf(project.version.toString().substringAfter('-', "").substringBefore('.').ifEmpty { "default" }) }
    }
    buildSearchableOptions = false
    instrumentCode = false
}

tasks {
    // TextMate loads bundles from a real directory, so the bundle ships as loose files
    // next to the plugin jars rather than inside one.
    withType<PrepareSandboxTask> {
        from(layout.projectDirectory.dir("bundle")) { into(pluginName.map { "$it/bundle" }) }
        // The WASI build of nvf-lsp, fetched and verified by scripts/fetch-server.sh (task server:wasm).
        val wasm = layout.projectDirectory.file("server/nvf-lsp.wasm")
        from(wasm) { into(pluginName.map { "$it/server" }) }
        doFirst { check(wasm.asFile.isFile) { "server/nvf-lsp.wasm is missing; run: task server:wasm" } }
    }

    // Tests use the bundled server even where a native one is installed, as on CI.
    test { systemProperty("novafile.lsp.wasm", "true") }

    // Refresh the vendored grammars from a sibling checkout of vscode-novafile.
    register<Copy>("syncBundle") {
        description = "Copies the TextMate grammars and language configuration from ../vscode-novafile."
        val source = layout.projectDirectory.dir("../vscode-novafile")
        from(source.file("language-configuration.json"))
        from(source.dir("syntaxes")) { into("syntaxes") }
        into(layout.projectDirectory.dir("bundle"))
    }
}

// A plugin repository on disk for your own IDE: Settings → Plugins → ⚙ → Manage Plugin Repositories →
// file:///…/plugin-repo/updatePlugins.xml. Then each `./gradlew publishLocalRepo` shows up as a plugin update.
val localPluginRepo = providers.gradleProperty("localPluginRepo")
    .getOrElse(System.getProperty("user.home") + "/.local/share/intellij-novafile/plugin-repo")

tasks.register("publishLocalRepo") {
    group = "intellij platform"
    description = "Builds the plugin and publishes it to a local plugin repository (file://) for your own IDE"
    val zip = tasks.named<Zip>("buildPlugin").flatMap { it.archiveFile }
    val pluginVersion = project.version.toString()
    val sinceBuild = pluginSinceBuild
    inputs.file(zip)
    doLast {
        val repo = file(localPluginRepo).apply { mkdirs() }
        // Keep a few older zips: the IDE caches updatePlugins.xml and may still offer the previous version.
        repo.listFiles { f -> f.name.endsWith(".zip") }?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach { it.delete() }
        val target = zip.get().asFile.copyTo(repo.resolve(zip.get().asFile.name), overwrite = true)
        repo.resolve("updatePlugins.xml").writeText(
            """
            |<?xml version="1.0" encoding="UTF-8"?>
            |<plugins>
            |  <plugin id="dev.novafile.nova" url="file://${target.absolutePath}" version="$pluginVersion">
            |    <idea-version since-build="$sinceBuild"/>
            |  </plugin>
            |</plugins>
            |""".trimMargin(),
        )
        logger.lifecycle("Published $pluginVersion to file://${repo.resolve("updatePlugins.xml").absolutePath}")
    }
}
