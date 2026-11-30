package dev.novafile.intellij

import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.openapi.util.Key
import com.intellij.testFramework.UsefulTestCase
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Speaks LSP to the bundled `nvf-lsp.wasm` through the same process handler the plugin hands to the platform. */
class WasmServerTest : UsefulTestCase() {
    fun testInitializeEditFormatAndStop() {
        val uri = root.toUri().toString().trimEnd('/')
        val handler = wasmServerHandler(Path.of("server/nvf-lsp.wasm").toAbsolutePath(), listOf(root))
        val messages = LspReader()
        handler.addProcessListener(object : ProcessListener {
            override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) = messages.feed(event.text)
        })
        handler.startNotify()
        fun send(json: String) = handler.processInput.run {
            val body = json.toByteArray()
            write("Content-Length: ${body.size}\r\n\r\n".toByteArray() + body)
            flush()
        }

        send("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"processId":null,"rootUri":"$uri","capabilities":{}}}""")
        assertTrue(messages.next().contains("\"documentFormattingProvider\""))
        send("""{"jsonrpc":"2.0","method":"initialized","params":{}}""")

        // Non-ASCII text crosses the pipes as UTF-8 and comes back intact.
        send("""{"jsonrpc":"2.0","method":"textDocument/didOpen","params":{"textDocument":{"uri":"$uri/a.nova","languageId":"nova","version":1,"text":"greeting:    \"Grüße 👋\"\n"}}}""")
        assertTrue(messages.next().contains("publishDiagnostics"))
        send("""{"jsonrpc":"2.0","id":2,"method":"textDocument/formatting","params":{"textDocument":{"uri":"$uri/a.nova"},"options":{"tabSize":2,"insertSpaces":true}}}""")
        assertTrue(messages.next(), messages.last.contains("Grüße 👋"))

        // The schema is read from the mounted root through WASI, at the same path as on the host.
        val document = "@schema infrastructure@1.0.0\n" + resource("duplicate-set.nova")
        send("""{"jsonrpc":"2.0","method":"textDocument/didOpen","params":{"textDocument":{"uri":"$uri/doc.nova","languageId":"nova","version":1,"text":${json(document)}}}}""")
        val diagnostics = messages.next()
        assertTrue(diagnostics, diagnostics.contains("duplicate set element"))
        assertFalse(diagnostics, diagnostics.contains("no schema in the workspace"))

        handler.destroyProcess()
        assertTrue("server still running after stdin closed", handler.waitFor(10_000))
        assertEquals(0, handler.exitCode)
    }

    override fun setUp() {
        super.setUp()
        root = Files.createTempDirectory("nova")
        Files.writeString(root.resolve("schema.novs"), resource("schema.novs"))
    }

    private lateinit var root: Path

    private fun resource(name: String) = javaClass.getResource("/schema/$name")!!.readText()

    private fun json(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    /** Splits the server's stdout, delivered as text chunks, into LSP message bodies. */
    private class LspReader {
        private val buffer = StringBuilder()
        private val bodies = LinkedBlockingQueue<String>()
        var last = ""

        fun feed(text: String) = synchronized(buffer) {
            buffer.append(text)
            while (true) {
                val headerEnd = buffer.indexOf("\r\n\r\n").takeIf { it >= 0 } ?: break
                val length = Regex("Content-Length: (\\d+)").find(buffer.substring(0, headerEnd))!!.groupValues[1].toInt()
                // Content-Length counts UTF-8 bytes; take characters until that many bytes are covered.
                var end = headerEnd + 4
                var bytes = 0
                while (bytes < length && end < buffer.length) {
                    val codePoint = buffer.codePointAt(end)
                    bytes += String(Character.toChars(codePoint)).toByteArray().size
                    end += Character.charCount(codePoint)
                }
                if (bytes < length) break
                bodies.add(buffer.substring(headerEnd + 4, end))
                buffer.delete(0, end)
            }
        }

        fun next(): String = (bodies.poll(60, TimeUnit.SECONDS) ?: error("no message from the server")).also { last = it }
    }
}
