package dev.novafile.intellij

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.process.BaseOSProcessHandler
import com.intellij.execution.process.BaseProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.extensions.PluginAware
import com.intellij.openapi.extensions.PluginDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspIntegrationProvider
import com.intellij.platform.lsp.api.ProjectWideLspClientDescriptor
import com.intellij.util.io.BaseOutputReader
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.text.Charsets.UTF_8

/** File extensions served by `nvf-lsp`, mapped to the language ids the VS Code extension uses. */
private val LANGUAGE_IDS = mapOf(
    "nova" to "nova",
    "nova-patch" to "nova-patch",
    "novapatch" to "nova-patch",
    "novs" to "nova-schema",
)

private const val INSTALL_HINT = "Install a native server with <code>cargo install novafile-lsp</code> and reopen the file."

private val problemReported = AtomicBoolean()

/** Where the language server comes from: a native binary, or the WebAssembly build shipped with the plugin. */
private sealed interface Server {
    data class Native(val binary: File) : Server
    data class Wasm(val module: Path) : Server
}

class NovaLspIntegrationProvider : LspIntegrationProvider, PluginAware {
    private var plugin: PluginDescriptor? = null

    override fun setPluginDescriptor(pluginDescriptor: PluginDescriptor) {
        plugin = pluginDescriptor
    }

    override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
        if (file.extension !in LANGUAGE_IDS) return
        val server = findServer(plugin?.pluginPath)
        if (server == null) {
            reportProblem(project, "NOVA language server not found", "<code>nvf-lsp</code> was not found on PATH or in <code>~/.cargo/bin</code>, and this build of the plugin has no bundled server. $INSTALL_HINT")
            return
        }
        clientStarter.ensureClientStarted(NovaLspClientDescriptor(project, server))
    }
}

private class NovaLspClientDescriptor(project: Project, private val server: Server) :
    ProjectWideLspClientDescriptor(project, "NOVA") {
    override fun isSupportedFile(file: VirtualFile) = file.extension in LANGUAGE_IDS

    override fun getLanguageId(file: VirtualFile) = LANGUAGE_IDS[file.extension] ?: super.getLanguageId(file)

    override fun createCommandLine() = GeneralCommandLine((server as Server.Native).binary.path)

    override fun startServerProcess(): BaseProcessHandler<*> = when (server) {
        is Server.Native -> super.startServerProcess()
        is Server.Wasm -> {
            // The server reads `.novs` files below the roots it is initialized with, so exactly those are mounted.
            val mounts = roots.mapNotNull { it.fileSystem.getNioPath(it) }
            wasmServerHandler(server.module, mounts).apply {
                addProcessListener(object : ProcessListener {
                    override fun processTerminated(event: ProcessEvent) {
                        if (event.exitCode != 0) {
                            reportProblem(project, "Bundled NOVA language server stopped", "The bundled <code>nvf-lsp.wasm</code> exited with code ${event.exitCode}; see the log for details. $INSTALL_HINT")
                        }
                    }
                })
            }
        }
    }
}

/** Wraps the in-process WebAssembly server like the platform wraps a native one (same reader options, UTF-8). */
internal fun wasmServerHandler(module: Path, mounts: List<Path>): BaseOSProcessHandler =
    object : BaseOSProcessHandler(WasiProcess(module, emptyList(), mounts), "nvf-lsp.wasm (in-process)", UTF_8) {
        override fun readerOptions() = object : BaseOutputReader.Options() {
            override fun policy() = forMostlySilentProcess().policy()
            override fun splitToLines() = false
        }
    }

/**
 * A native `nvf-lsp` on PATH, else in `~/.cargo/bin` (IDEs launched from a desktop launcher often lack the shell
 * PATH that `cargo install` relies on), else the WebAssembly build in the plugin's `server` directory.
 * `-Dnovafile.lsp.wasm=true` skips the native lookup, as on machines without one.
 */
private fun findServer(pluginPath: Path?): Server? {
    if (!java.lang.Boolean.getBoolean("novafile.lsp.wasm")) {
        val name = if (SystemInfo.isWindows) "nvf-lsp.exe" else "nvf-lsp"
        val native = PathEnvironmentVariableUtil.findInPath(name)
            ?: File(System.getProperty("user.home"), ".cargo/bin/$name").takeIf { it.canExecute() }
        if (native != null) return Server.Native(native)
    }
    return pluginPath?.resolve("server/nvf-lsp.wasm")?.takeIf { Files.isRegularFile(it) }?.let { Server.Wasm(it) }
}

/** Warns once per IDE session; highlighting works regardless. */
private fun reportProblem(project: Project, title: String, content: String) {
    if (!problemReported.compareAndSet(false, true)) return
    Notification("NOVA", title, content, NotificationType.WARNING).notify(project)
}
