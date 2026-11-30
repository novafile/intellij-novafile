package dev.novafile.intellij

import com.dylibso.chicory.compiler.MachineFactoryCompiler
import com.dylibso.chicory.runtime.ImportValues
import com.dylibso.chicory.runtime.Instance
import com.dylibso.chicory.runtime.Machine
import com.dylibso.chicory.wasi.WasiExitException
import com.dylibso.chicory.wasi.WasiOptions
import com.dylibso.chicory.wasi.WasiPreview1
import com.dylibso.chicory.wasm.Parser
import com.dylibso.chicory.wasm.WasmModule
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.channels.Pipe
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.function.Function

/**
 * Runs a WASI preview 1 command module (such as `nvf-lsp.wasm`) in-process on Chicory, presented as a [Process]:
 * stdin, stdout and stderr are pipes, and each of [mounts] is preopened at its own absolute path, so `file://`
 * URIs mean the same inside and outside. Mounts are writable; the module decides what it touches.
 *
 * The module is compiled to JVM bytecode once per file and JVM (the interpreter is ~20× slower). [destroy] closes
 * stdin; a server that exits on end of input, as LSP servers over stdio do, then stops on its own.
 *
 * Free of IntelliJ APIs on purpose, so it can move into a plain Java library.
 */
class WasiProcess(wasm: Path, args: List<String>, mounts: List<Path>) : Process() {
    private val stdin = Pipe.open()
    private val stdout = Pipe.open()
    private val stderr = Pipe.open()
    private val exit = CompletableFuture<Int>()

    // shortcut: NIO pipe streams close when a thread blocked on them is interrupted; a plain lock-based pipe
    // would survive that, if interrupts ever turn out to reach the IDE's LSP threads.
    private val toModule = Channels.newOutputStream(stdin.sink())
    private val fromModule = Channels.newInputStream(stdout.source())
    private val errFromModule = Channels.newInputStream(stderr.source())

    init {
        Thread({ run(wasm, args, mounts) }, "wasi: ${wasm.fileName}").apply { isDaemon = true }.start()
    }

    private fun run(wasm: Path, args: List<String>, mounts: List<Path>) {
        val input = Channels.newInputStream(stdin.source())
        val out = Channels.newOutputStream(stdout.sink())
        val err = Channels.newOutputStream(stderr.sink())
        var code = 1
        try {
            val compiled = compiled(wasm)
            val options = WasiOptions.builder()
                .withStdin(input)
                .withStdout(out)
                .withStderr(err)
                .withArguments(listOf(wasm.fileName.toString()) + args)
                .apply { mounts.forEach { withDirectory(it.toString(), it) } }
                .build()
            WasiPreview1.builder().withOptions(options).build().use { wasi ->
                Instance.builder(compiled.module)
                    .withImportValues(ImportValues.builder().addFunction(*wasi.toHostFunctions()).build())
                    .withMachineFactory(compiled.machine)
                    .build() // runs `_start`
            }
            code = 0
        } catch (e: WasiExitException) {
            code = e.exitCode()
        } catch (e: Throwable) {
            runCatching { err.write("${wasm.fileName}: $e\n".toByteArray()) }
        } finally {
            // Closing our end of stdin makes further writes from the IDE fail instead of blocking on a full pipe.
            runCatching { input.close() }
            runCatching { out.close() }
            runCatching { err.close() }
            exit.complete(code)
        }
    }

    override fun getOutputStream(): OutputStream = toModule
    override fun getInputStream(): InputStream = fromModule
    override fun getErrorStream(): InputStream = errFromModule
    override fun waitFor(): Int = exit.get()
    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = runCatching { exit.get(timeout, unit) }.isSuccess
    override fun exitValue(): Int = exit.getNow(null) ?: throw IllegalThreadStateException("still running")
    override fun isAlive(): Boolean = !exit.isDone
    override fun destroy() = toModule.close()
    override fun onExit(): CompletableFuture<Process> = exit.thenApply { this }

    private class Compiled(val module: WasmModule, val machine: Function<Instance, Machine>)

    private companion object {
        val cache = ConcurrentHashMap<Path, Lazy<Compiled>>()

        fun compiled(wasm: Path): Compiled = cache.computeIfAbsent(wasm) {
            lazy { Parser.parse(wasm).let { Compiled(it, MachineFactoryCompiler.compile(it)) } }
        }.value
    }
}
