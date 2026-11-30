package dev.novafile.intellij

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspIntegrationProvider
import com.intellij.platform.lsp.api.ProjectWideLspClientDescriptor
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** File extensions served by `nvf-lsp`, mapped to the language ids the VS Code extension uses. */
private val LANGUAGE_IDS = mapOf(
    "nova" to "nova",
    "nova-patch" to "nova-patch",
    "novapatch" to "nova-patch",
    "novs" to "nova-schema",
)

private val missingReported = AtomicBoolean()

class NovaLspIntegrationProvider : LspIntegrationProvider {
    override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
        if (file.extension !in LANGUAGE_IDS) return
        val server = findServer()
        if (server == null) {
            reportMissing(project)
            return
        }
        clientStarter.ensureClientStarted(NovaLspClientDescriptor(project, server))
    }
}

private class NovaLspClientDescriptor(project: Project, private val server: File) :
    ProjectWideLspClientDescriptor(project, "NOVA") {
    override fun isSupportedFile(file: VirtualFile) = file.extension in LANGUAGE_IDS

    override fun getLanguageId(file: VirtualFile) = LANGUAGE_IDS[file.extension] ?: super.getLanguageId(file)

    override fun createCommandLine() = GeneralCommandLine(server.path)
}

/**
 * `nvf-lsp` on PATH, else in `~/.cargo/bin`: IDEs launched from a desktop launcher often
 * lack the shell PATH that `cargo install` relies on.
 */
private fun findServer(): File? {
    val name = if (SystemInfo.isWindows) "nvf-lsp.exe" else "nvf-lsp"
    return PathEnvironmentVariableUtil.findInPath(name)
        ?: File(System.getProperty("user.home"), ".cargo/bin/$name").takeIf { it.canExecute() }
}

/** Warns once per IDE session that the server is missing; highlighting still works. */
private fun reportMissing(project: Project) {
    if (!missingReported.compareAndSet(false, true)) return
    Notification(
        "NOVA",
        "NOVA language server not found",
        "<code>nvf-lsp</code> was not found on PATH or in <code>~/.cargo/bin</code>. " +
            "Install it with <code>cargo install novafile-lsp</code> and reopen the file.",
        NotificationType.WARNING,
    ).notify(project)
}
