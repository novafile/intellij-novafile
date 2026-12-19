package dev.novafile.intellij

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.BaseOSProcessHandler
import com.intellij.execution.process.BaseProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType
import com.intellij.openapi.options.ShowSettingsUtil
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
internal val LANGUAGE_IDS = mapOf(
    "nova" to "nova",
    "nova-patch" to "nova-patch",
    "novapatch" to "nova-patch",
    "novs" to "nova-schema",
)

private const val INSTALL_HINT = "Install a native server with <code>cargo install novafile-lsp</code>, or pick another server in the settings."

/** Set once a problem was shown, so it is shown once per IDE session; cleared when the settings change. */
internal val problemReported = AtomicBoolean()

/** Where the language server comes from: a native binary, the WebAssembly build shipped with the plugin, or nowhere. */
internal sealed interface Server {
    data class Native(val binary: File) : Server
    data class Wasm(val module: Path) : Server
    data class Missing(val title: String, val reason: String) : Server
}

class NovaLspIntegrationProvider : LspIntegrationProvider, PluginAware {
    private var plugin: PluginDescriptor? = null

    override fun setPluginDescriptor(pluginDescriptor: PluginDescriptor) {
        plugin = pluginDescriptor
    }

    override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
        if (file.extension !in LANGUAGE_IDS) return
        when (val server = resolveServer(NovaSettings.getInstance().state, plugin?.pluginPath)) {
            is Server.Missing -> reportProblem(project, server.title, server.reason)
            else -> clientStarter.ensureClientStarted(NovaLspClientDescriptor(project, server))
        }
    }
}

private class NovaLspClientDescriptor(project: Project, private val server: Server) :
    ProjectWideLspClientDescriptor(project, "NOVA") {
    override fun isSupportedFile(file: VirtualFile) = file.extension in LANGUAGE_IDS

    override fun getLanguageId(file: VirtualFile) = LANGUAGE_IDS[file.extension] ?: super.getLanguageId(file)

    // The sealing requests (nova/seal, …) that the NOVA actions send.
    override val lsp4jServerClass: Class<out org.eclipse.lsp4j.services.LanguageServer> = NovaLanguageServer::class.java

    override fun createCommandLine() = GeneralCommandLine((server as Server.Native).binary.path)

    override fun startServerProcess(): BaseProcessHandler<*> = when (server) {
        is Server.Native, is Server.Missing -> super.startServerProcess()
        is Server.Wasm -> {
            // The server reads `.novs` files below the roots it is initialized with, so exactly those are mounted.
            val mounts = roots.mapNotNull { it.fileSystem.getNioPath(it) }
            wasmServerHandler(server.module, mounts).apply {
                addProcessListener(object : ProcessListener {
                    override fun processTerminated(event: ProcessEvent) {
                        if (event.exitCode != 0) {
                            reportProblem(project, "Bundled NOVA language server stopped", "The bundled <code>nvf-lsp.wasm</code> exited with code ${event.exitCode}; see the log for details. Install a native server with <code>cargo install novafile-lsp</code> and select it in the settings.")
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

/** The server [options] ask for. [pluginPath] holds the bundled `server/nvf-lsp.wasm` (absent in development builds). */
internal fun resolveServer(options: NovaSettings.Options, pluginPath: Path?): Server {
    val bundled = pluginPath?.resolve("server/nvf-lsp.wasm")?.takeIf { Files.isRegularFile(it) }?.let { Server.Wasm(it) }
    val noBundled = Server.Missing("NOVA language server not found", "This build of the plugin has no bundled server. $INSTALL_HINT")
    return when (options.server) {
        NovaSettings.ServerChoice.AUTO -> detectNativeServer()?.let { Server.Native(it) } ?: bundled ?: noBundled
        NovaSettings.ServerChoice.BUNDLED -> bundled ?: noBundled
        NovaSettings.ServerChoice.NATIVE -> {
            val configured = options.nativePath?.let {
                if (it == "~" || it.startsWith("~/")) File(System.getProperty("user.home") + it.substring(1)) else File(it)
            }
            when {
                configured == null -> detectNativeServer()?.let { Server.Native(it) }
                    ?: Server.Missing("NOVA language server not found", "<code>nvf-lsp</code> was not found on PATH or in <code>~/.cargo/bin</code>. $INSTALL_HINT")
                // A relative path would resolve against the IDE's working directory, which is arbitrary.
                !configured.isAbsolute -> Server.Missing("Invalid NOVA language server path", "<code>${options.nativePath}</code> must be absolute or start with <code>~/</code>.")
                !configured.isFile || !configured.canExecute() -> Server.Missing("NOVA language server not found", "<code>${configured.path}</code> is not an executable file.")
                else -> Server.Native(configured)
            }
        }
    }
}

/**
 * `nvf-lsp` on PATH, else in `~/.cargo/bin`: IDEs launched from a desktop launcher often lack the shell PATH that
 * `cargo install` relies on.
 */
internal fun detectNativeServer(): File? {
    val name = if (SystemInfo.isWindows) "nvf-lsp.exe" else "nvf-lsp"
    // Relative PATH entries are skipped: they would resolve against the IDE's working directory.
    val onPath = System.getenv("PATH").orEmpty().split(File.pathSeparator).asSequence()
        .map(::File).filter { it.isAbsolute }.map { File(it, name) }.firstOrNull { it.isFile && it.canExecute() }
    return onPath ?: File(System.getProperty("user.home"), ".cargo/bin/$name").takeIf { it.canExecute() }
}

/** Warns once per IDE session (or settings change), with a link to the settings; highlighting works regardless. */
private fun reportProblem(project: Project, title: String, content: String) {
    if (!problemReported.compareAndSet(false, true)) return
    Notification("NOVA", title, content, NotificationType.WARNING)
        .addAction(NotificationAction.createSimpleExpiring("Language server settings…") {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, NovaConfigurable::class.java)
        })
        .notify(project)
}
