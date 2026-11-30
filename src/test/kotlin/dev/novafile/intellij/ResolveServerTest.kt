package dev.novafile.intellij

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.nio.file.Files
import java.nio.file.Path

class ResolveServerTest : BasePlatformTestCase() {
    private val plugin: Path by lazy {
        Files.createTempDirectory("plugin").also {
            Files.createDirectories(it.resolve("server"))
            Files.copy(Path.of("server/nvf-lsp.wasm"), it.resolve("server/nvf-lsp.wasm"))
        }
    }

    private fun options(choice: NovaSettings.ServerChoice, path: String? = null) =
        NovaSettings.Options().apply { server = choice; nativePath = path }

    fun testBundledUsesThePluginsWasm() {
        assertEquals(Server.Wasm(plugin.resolve("server/nvf-lsp.wasm")), resolveServer(options(NovaSettings.ServerChoice.BUNDLED), plugin))
    }

    fun testWithoutABundledServerNothingRuns() {
        assertInstanceOf(resolveServer(options(NovaSettings.ServerChoice.BUNDLED), null), Server.Missing::class.java)
    }

    fun testAutomaticPrefersANativeServer() {
        val expected = detectNativeServer()?.let { Server.Native(it) } ?: Server.Wasm(plugin.resolve("server/nvf-lsp.wasm"))
        assertEquals(expected, resolveServer(options(NovaSettings.ServerChoice.AUTO), plugin))
    }

    fun testNativeUsesAConfiguredExecutable() {
        val binary = Files.createTempFile("nvf-lsp", "").toFile().apply { setExecutable(true) }
        assertEquals(Server.Native(binary), resolveServer(options(NovaSettings.ServerChoice.NATIVE, binary.path), plugin))
    }

    fun testNativeExpandsTheHomeDirectory() {
        val binary = Files.createTempFile(Path.of(System.getProperty("user.home")), ".nvf-lsp-test", "").toFile().apply { setExecutable(true); deleteOnExit() }
        assertEquals(Server.Native(binary), resolveServer(options(NovaSettings.ServerChoice.NATIVE, "~/" + binary.name), plugin))
    }

    fun testNativeNeverFallsBackToTheBundledServer() {
        for (path in listOf("relative/nvf-lsp", "/does/not/exist/nvf-lsp", Files.createTempFile("not-executable", "").toString())) {
            assertInstanceOf(path, resolveServer(options(NovaSettings.ServerChoice.NATIVE, path), plugin), Server.Missing::class.java)
        }
    }

    private fun assertInstanceOf(message: String, actual: Any, type: Class<*>) = assertTrue("$message: $actual", type.isInstance(actual))
}
