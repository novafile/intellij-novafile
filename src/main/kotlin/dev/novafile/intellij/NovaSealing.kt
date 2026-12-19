package dev.novafile.intellij

// Sealed values (NOVA proposal 0012): seal, set and reveal secrets stored encrypted in .nova files.
//
// The language server does the cryptography and finds the document's schema; the plugin reads the user's age
// identity and passes it with each request, as the VS Code extension does. Clear values exist only in memory: in a
// password field or a dialog. The plugin remembers each document's data key (its public id) and asks before sealing
// under another one: whoever can write the file could swap in a key they hold and read what is sealed next.

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.ThrowableComputable
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspClientManager
import com.intellij.platform.lsp.api.LspServerState
import org.eclipse.lsp4j.jsonrpc.services.JsonRequest
import org.eclipse.lsp4j.services.LanguageServer
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture

/** The language server's sealing requests (proposal 0012.7.1). */
interface NovaLanguageServer : LanguageServer {
    @JsonRequest("nova/seal")
    fun seal(params: JsonObject): CompletableFuture<JsonElement>

    @JsonRequest("nova/unseal")
    fun unseal(params: JsonObject): CompletableFuture<JsonElement>

    @JsonRequest("nova/setSecret")
    fun setSecret(params: JsonObject): CompletableFuture<JsonElement>

    @JsonRequest("nova/reveal")
    fun reveal(params: JsonObject): CompletableFuture<JsonElement>

    @JsonRequest("nova/classified")
    fun classified(params: JsonObject): CompletableFuture<JsonElement>
}

/** Starts the language server's error for a write under a key other than the one the client knows. */
private const val KEY_CHANGED = "the data key of this document is not the one you last used"

private const val KEYGEN_HINT = "Create one with <code>nvf keygen</code>, or set NOVA_IDENTITY before starting the IDE."

/** A failure to show the user; its message never holds a key or a clear value. */
internal class SealingException(message: String) : Exception(message)

/**
 * The data key id the user last used for each sealed file, by file URL. Application-level and never roamed: it
 * records which keys this machine's user trusted.
 */
@Service(Service.Level.APP)
@State(name = "NovaKnownKeys", storages = [Storage("novafile-keys.xml", roamingType = RoamingType.DISABLED)])
class NovaKnownKeys : SimplePersistentStateComponent<NovaKnownKeys.Keys>(Keys()) {
    class Keys : BaseState() {
        var byFile by map<String, String>()
    }

    fun get(file: VirtualFile): String? = state.byFile[file.url]

    fun remember(file: VirtualFile, keyId: String?) {
        if (keyId == null || state.byFile[file.url] == keyId) return
        // A new map, so that the state sees the change.
        state.byFile = state.byFile.toMutableMap().apply { put(file.url, keyId) }
    }

    companion object {
        fun getInstance(): NovaKnownKeys = service()
    }
}

/**
 * The user's age identity, found as `nvf` finds it: `NOVA_IDENTITY` (a key, or the path of an identity file), else
 * `nova/identities` in the configuration directory. Null if there is none.
 */
internal fun readIdentity(env: Map<String, String> = System.getenv()): String? {
    // Never repeat the value in a message: it may be the key itself.
    val value = env["NOVA_IDENTITY"]?.trim()?.takeIf { it.isNotEmpty() }
    if (value != null && ("AGE-SECRET-KEY-" in value || '\n' in value)) return value
    if (value != null && value.startsWith("age1")) {
        throw SealingException("NOVA_IDENTITY holds a public key (a recipient); it needs the secret key (AGE-SECRET-KEY-PQ-1… or AGE-SECRET-KEY-1…) or the path of an identity file")
    }
    val file = value?.let(::home) ?: File(configDir(env), "nova/identities")
    return try {
        file.readText()
    } catch (e: IOException) {
        if (value != null) throw SealingException("NOVA_IDENTITY: cannot read the identity file it names (${e.javaClass.simpleName})")
        null
    }
}

/** The user's recipients file: the file `NOVA_RECIPIENTS` names, else `nova/recipients` in the configuration directory. */
internal fun readRecipients(env: Map<String, String> = System.getenv()): String? {
    val value = env["NOVA_RECIPIENTS"]?.trim()?.takeIf { it.isNotEmpty() }
    val file = value?.let(::home) ?: File(configDir(env), "nova/recipients")
    return try {
        file.readText()
    } catch (e: IOException) {
        if (value != null || file.exists()) throw SealingException("${value?.let { "NOVA_RECIPIENTS" } ?: file.path}: cannot read the recipients file (${e.javaClass.simpleName})")
        null
    }
}

private fun home(path: String) = if (path == "~" || path.startsWith("~/")) File(System.getProperty("user.home") + path.substring(1)) else File(path)

/** The user configuration directory, as `nvf` and the language server use it. */
private fun configDir(env: Map<String, String>): File = when {
    SystemInfo.isWindows -> File(env["APPDATA"] ?: (System.getProperty("user.home") + "/AppData/Roaming"))
    else -> env["XDG_CONFIG_HOME"]?.takeIf { it.isNotEmpty() }?.let(::File) ?: File(System.getProperty("user.home"), ".config")
}

/**
 * Sealing requests about one `.nova` file, sent to the running NOVA language server. [text] is the document's text when
 * the action started (read on the UI thread); the action's dialogs are modal, so it does not change meanwhile.
 */
internal class Sealing(private val project: Project, private val file: VirtualFile, private val text: String) {
    private val keys = NovaKnownKeys.getInstance()

    private fun client(): LspClient {
        val client = LspClientManager.getInstance(project).getClients(NovaLspIntegrationProvider::class.java)
            .firstOrNull { it.state == LspServerState.Running }
            ?: throw SealingException("the NOVA language server is not running; open the file again, or check the language server settings")
        val experimental = client.initializeResult?.capabilities?.experimental as? JsonObject
        if (experimental?.has("novaSeal") != true) {
            throw SealingException("this nvf-lsp has no sealing support. Install 0.8.4 or later (<code>cargo install novafile-lsp</code>), or pick the bundled server")
        }
        return client
    }

    /** Sends [method] with the document's text, the identity and, for writes, the recipients file. */
    fun request(method: String, params: JsonObject = JsonObject(), withIdentity: Boolean = true): JsonElement {
        val client = client()
        params.addProperty("uri", client.getDocumentIdentifier(file).uri)
        params.addProperty("text", text)
        if (withIdentity) {
            params.addProperty("identity", readIdentity() ?: throw SealingException("no age identity in NOVA_IDENTITY or ~/.config/nova/identities. $KEYGEN_HINT"))
            // Writes wrap data keys for these too, such as a break-glass key, as `nvf seal` does.
            if (method in WRITES) readRecipients()?.let { params.addProperty("recipients", it) }
        }
        return try {
            client.sendRequestSync(TIMEOUT_MS) { server ->
                val s = server as NovaLanguageServer
                when (method) {
                    "nova/seal" -> s.seal(params)
                    "nova/unseal" -> s.unseal(params)
                    "nova/setSecret" -> s.setSecret(params)
                    "nova/reveal" -> s.reveal(params)
                    else -> s.classified(params)
                }
            } ?: throw SealingException("the language server did not answer")
        } catch (e: SealingException) {
            throw e
        } catch (e: Exception) {
            throw SealingException(generateSequence<Throwable>(e) { it.cause }.mapNotNull { it.message }.lastOrNull() ?: e.javaClass.simpleName)
        }
    }

    /** A request that reads clear values: remembers the key, and says so if it changed. */
    fun read(method: String, params: JsonObject = JsonObject()): JsonObject {
        val result = request(method, params).asJsonObject
        val keyId = result["keyId"]?.asString
        val known = keys.get(file)
        if (known != null && keyId != null && known != keyId) {
            Notification("NOVA", "Data key changed", "The data key of ${file.name} changed since you last used it. Sealing new values will ask first.", NotificationType.WARNING).notify(project)
        } else {
            keys.remember(file, keyId)
        }
        return result
    }

    /**
     * A request that seals under the document's key: only the key the user knows, unless they trust the new one after
     * a teammate rotated it. [trust] asks them, on the UI thread.
     */
    fun write(method: String, params: JsonObject, trust: () -> Boolean): JsonObject {
        val sent = params.deepCopy().apply { keys.get(file)?.let { addProperty("keyId", it) } }
        try {
            return request(method, sent).asJsonObject.also { keys.remember(file, it["keyId"]?.asString) }
        } catch (e: SealingException) {
            if (e.message?.contains(KEY_CHANGED) != true) throw e
        }
        if (!trust()) throw SealingException("not sealed: the data key was not trusted")
        keys.remember(file, request("nova/unseal").asJsonObject["keyId"]?.asString)
        return write(method, params) { false }
    }

    private companion object {
        val WRITES = setOf("nova/seal", "nova/setSecret")
        const val TIMEOUT_MS = 30_000
    }
}

/** Base of the sealing actions: enabled in `.nova` files. */
abstract class SealingAction : AnAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null && e.getData(CommonDataKeys.VIRTUAL_FILE)?.extension == "nova"
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        val document = FileDocumentManager.getInstance().getDocument(file) ?: return
        try {
            run(project, file, document, Sealing(project, file, document.text), e)
        } catch (x: SealingException) {
            Notification("NOVA", "NOVA", x.message ?: "failed", NotificationType.ERROR).notify(project)
        }
    }

    internal abstract fun run(project: Project, file: VirtualFile, document: Document, sealing: Sealing, e: AnActionEvent)

    /** Runs [f] off the UI thread with a modal progress, as language server requests block. */
    protected fun <T> background(project: Project, title: String, f: () -> T): T =
        ProgressManager.getInstance().runProcessWithProgressSynchronously(ThrowableComputable<T, SealingException> { f() }, title, true, project)

    /** Asks whether to trust a document's new data key. */
    protected fun trust(project: Project, file: VirtualFile): () -> Boolean = {
        var answer = false
        // Asked from the request's background thread, while its modal progress shows.
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeAndWait({
            answer = Messages.showYesNoDialog(
                project,
                "The data key of ${file.name} is not the one you last used. A teammate may have rotated it. Or someone who can write the file " +
                    "replaced it with a key they hold, to read what you seal next. Check the history of its @seal lines before you trust it.",
                "NOVA: Data Key Changed",
                "Trust the New Key",
                "Cancel",
                Messages.getWarningIcon(),
            ) == Messages.YES
        }, com.intellij.openapi.application.ModalityState.any())
        answer
    }

    /** Replaces the document's text and saves it, so the file on disk matches. */
    protected fun replace(project: Project, document: Document, text: String) {
        if (text == document.text) return
        WriteCommandAction.runWriteCommandAction(project, "NOVA: Seal", null, { document.setText(text) })
        FileDocumentManager.getInstance().saveDocument(document)
    }
}

/** Seals every secret of the document that is in clear. */
class SealSecretsAction : SealingAction() {
    internal override fun run(project: Project, file: VirtualFile, document: Document, sealing: Sealing, e: AnActionEvent) {
        val result = background(project, "Sealing secrets") { sealing.write("nova/seal", JsonObject(), trust(project, file)) }
        replace(project, document, result["text"].asString)
        val count = result["sealed"]?.asInt ?: 0
        val message = if (count == 0) {
            "Nothing to seal; every secret is sealed already."
        } else {
            "Sealed $count value${if (count == 1) "" else "s"}. Their clear values remain in version control history and backups: rotate those secrets."
        }
        Notification("NOVA", "NOVA", message, NotificationType.INFORMATION).notify(project)
    }
}

/** Sets one classified value, typed into a password field and sealed straight into the file. */
class SetSecretAction : SealingAction() {
    internal override fun run(project: Project, file: VirtualFile, document: Document, sealing: Sealing, e: AnActionEvent) {
        val places = background(project, "Finding classified values") { sealing.request("nova/classified", withIdentity = false) as JsonArray }
        val paths = places.map { it.asJsonObject["path"].asString }
        val path = Messages.showEditableChooseDialog(
            "The value to set (absent optional fields: type the path)",
            "NOVA: Set Secret",
            null,
            paths.toTypedArray(),
            paths.firstOrNull().orEmpty(),
            null,
        )?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val value = Messages.showPasswordDialog(
            project,
            "Sealed straight into the file; it is not shown or stored in clear. Strings as typed, other types as NOVA values (4711, true).",
            "New Value for $path",
            null,
        ) ?: return
        val params = JsonObject().apply {
            addProperty("path", path)
            addProperty("value", value)
        }
        val result = background(project, "Sealing $path") { sealing.write("nova/setSecret", params, trust(project, file)) }
        replace(project, document, result["text"].asString)
    }
}

/** Shows the clear value of the sealed value at the caret, once, in a dialog. */
class RevealSealedAction : SealingAction() {
    internal override fun run(project: Project, file: VirtualFile, document: Document, sealing: Sealing, e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR) ?: throw SealingException("place the caret on a sealed value first")
        // LSP positions count UTF-16 units in the line, as document offsets do; logical columns expand tabs.
        val offset = editor.caretModel.offset
        val line = document.getLineNumber(offset)
        val params = JsonObject().apply {
            add("position", JsonObject().apply {
                addProperty("line", line)
                addProperty("character", offset - document.getLineStartOffset(line))
            })
        }
        val result = background(project, "Revealing") { sealing.read("nova/reveal", params) }
        Messages.showInfoMessage(project, result["value"].asString, result["path"].asString)
    }
}
