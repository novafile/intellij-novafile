package dev.novafile.intellij

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.ui.dsl.builder.bind
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.selected

/**
 * Which language server to run. Application-level and never roamed: the path is machine-specific, and a project
 * (for example a cloned repository) must not be able to choose the program the IDE runs.
 */
@Service(Service.Level.APP)
@State(name = "NovaSettings", storages = [Storage("novafile.xml", roamingType = RoamingType.DISABLED)])
class NovaSettings : SimplePersistentStateComponent<NovaSettings.Options>(Options()) {
    enum class ServerChoice { AUTO, BUNDLED, NATIVE }

    class Options : BaseState() {
        var server by enum(ServerChoice.AUTO)

        /** For [ServerChoice.NATIVE]: an absolute path or `~/…`; empty detects `nvf-lsp` like [ServerChoice.AUTO]. */
        var nativePath by string()
    }

    companion object {
        fun getInstance(): NovaSettings = service()
    }
}

/** Settings → Languages & Frameworks → NOVA. */
class NovaConfigurable : BoundConfigurable("NOVA") {
    override fun createPanel() = panel {
        val options = NovaSettings.getInstance().state
        val detected = detectNativeServer()
        buttonsGroup("Language server:") {
            row {
                radioButton("Automatic: a native nvf-lsp when found, otherwise the bundled one", NovaSettings.ServerChoice.AUTO)
                    .comment(detected?.let { "Found <code>${it.path}</code>" } ?: "No <code>nvf-lsp</code> on PATH or in <code>~/.cargo/bin</code>, so the bundled server runs")
            }
            row { radioButton("Bundled: the WebAssembly build shipped with the plugin, run inside the IDE", NovaSettings.ServerChoice.BUNDLED) }
            lateinit var native: com.intellij.ui.dsl.builder.Cell<javax.swing.JRadioButton>
            row { native = radioButton("Native nvf-lsp", NovaSettings.ServerChoice.NATIVE) }
            indent {
                row("Path:") {
                    textFieldWithBrowseButton(FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor().withTitle("Select nvf-lsp"))
                        .bindText({ options.nativePath.orEmpty() }, { options.nativePath = it.trim().ifEmpty { null } })
                        .resizableColumn()
                        .align(com.intellij.ui.dsl.builder.AlignX.FILL)
                        .comment("Absolute or <code>~/…</code>. Leave empty to use <code>nvf-lsp</code> from PATH or <code>~/.cargo/bin</code>. Install with <code>cargo install novafile-lsp</code>.")
                }.enabledIf(native.selected)
            }
        }.bind(options::server)
    }

    override fun apply() {
        super.apply()
        problemReported.set(false)
        for (project in ProjectManager.getInstance().openProjects) {
            LspClientManager.getInstance(project).stopAndRestartClientsIfNeeded(NovaLspIntegrationProvider::class.java)
        }
    }
}
