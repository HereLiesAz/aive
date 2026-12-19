package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.mcpbridge.BridgeConfig
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.system.exitProcess

private val usage = """
aive-memory: the memory layers as a local MCP server and hook command (docs/Memory-Plugin.md)

  aive-memory serve                        MCP server on stdio (what a host launches)
  aive-memory hook <event> --host <claude|codex|gemini>
                                           hook handler: the host's JSON on stdin, its reply on stdout; always exits 0
  aive-memory status                       banks, counts, switches
  aive-memory switch <on|off> <all|auto-recall|auto-save|app-bank|host NAME|bank ID>
  aive-memory export [--bank ID]           memories as JSON lines, newest first (a page at a time)
  aive-memory forget --id ID | --tag WORD [--bank ID] [--yes]
  aive-memory wipe (--bank ID | --all) --yes   delete bank files
  aive-memory doctor                       checks the folder, the banks and the switches

Home: ${'$'}AIVE_MEMORY_HOME or ~/.aive-memory. Environment overrides: AIVE_MEMORY=off, AIVE_MEMORY_HOST_<NAME>=off, AIVE_MEMORY_BANK_<ID>=off,
AIVE_MEMORY_AUTO_RECALL=off, AIVE_MEMORY_AUTO_SAVE=off, AIVE_MEMORY_APP_BANK=on.
""".trimIndent()

internal fun newService(config: MemoryConfig): MemoryService {
    val app = lazy { runCatching { AppBank(BridgeConfig.load()) }.getOrNull() }
    lateinit var service: MemoryService
    service = MemoryService(config, appBank = { if (service.config.appBank) app.value else null })
    return service
}

fun main(args: Array<String>) {
    // The engine prints progress lines with println; standard output must carry only protocol or hook JSON, so it is taken first
    // and everything else is sent to standard error.
    val protocolOut = System.out
    System.setOut(System.err)
    val code = try {
        run(args.toList(), System.getenv(), System.`in`, protocolOut, System.err)
    } catch (e: Throwable) {
        if (args.firstOrNull() == "hook") 0 else { System.err.println("aive-memory: ${e.message ?: e::class.simpleName}"); 1 }
    }
    protocolOut.flush()
    exitProcess(code)
}

/** The command line, separated from the process so a test can drive it. Returns the exit code. */
internal fun run(args: List<String>, env: Map<String, String>, stdin: java.io.InputStream, out: java.io.PrintStream, err: java.io.PrintStream, service: MemoryService? = null): Int {
    val config = service?.config ?: MemoryConfig.load(env)
    val svc = service ?: newService(config)
    fun opt(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    return when (args.firstOrNull()) {
        "serve" -> {
            val server = MemoryMcpServer(svc)
            stdin.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                if (line.isNotBlank()) server.handle(line)?.let { reply -> synchronized(out) { out.write((reply + "\n").toByteArray(Charsets.UTF_8)); out.flush() } }
            }
            0
        }
        "hook" -> {
            // Fail open: whatever happens, the host gets a reply and exit code 0.
            val event = args.getOrNull(1).orEmpty()
            val host = opt("--host") ?: "claude"
            val input = runCatching { stdin.readNBytes(256 * 1024).toString(Charsets.UTF_8) }.getOrDefault("")
            val reply = runCatching { runBlocking { HookHandler(svc).handle(host, event, input) } }.getOrDefault(HookHandler.NOOP)
            out.println(reply)
            0
        }
        "status" -> runBlocking {
            config.describe().forEach(out::println)
            out.println("home=${config.home}")
            svc.status().forEach { out.println("bank ${it.id}: ${if (it.on) "on" else "off"}, ${it.memories} memories, ${it.waiting} waiting, ${it.bytes} bytes") }
            svc.appReach()?.let { out.println("app bank: $it") }
            0
        }
        "switch" -> {
            val on = args.getOrNull(1)?.takeIf { it == "on" || it == "off" } ?: run { err.println("usage: aive-memory switch <on|off> <target>"); return 2 }
            val value = on
            val updated = when (args.getOrNull(2)) {
                "all" -> config.set("enabled", value)
                "auto-recall" -> config.set("auto.recall", value)
                "auto-save" -> config.set("auto.save", value)
                "app-bank" -> config.set("app.bank", value)
                "host" -> {
                    val h = args.getOrNull(3)?.lowercase()
                    if (h == null || h !in MemoryConfig.HOSTS) { err.println("host must be one of ${MemoryConfig.HOSTS.sorted().joinToString()}"); return 2 }
                    config.set("host.$h", value)
                }
                "bank" -> {
                    val b = args.getOrNull(3)
                    if (b == null || !MemoryConfig.validBankId(b)) { err.println("not a bank id"); return 2 }
                    config.set("bank.$b", value)
                }
                else -> { err.println("target must be all, auto-recall, auto-save, app-bank, host NAME or bank ID"); return 2 }
            }
            updated.describe().forEach(out::println)
            0
        }
        "export" -> runBlocking {
            val ids = opt("--bank")?.let(::listOf) ?: svc.banks.known()
            for (id in ids) {
                var offset = 0
                while (true) {
                    val page = svc.exportPage(id, 50, offset)
                    page.forEach {
                        out.println(buildJsonObject { put("bank", it.bank); put("id", it.id); put("text", it.text); put("origin", it.origin); put("recordedAt", it.at); put("truncated", false) }.toString())
                    }
                    if (page.size < 50) break
                    offset += 50
                }
            }
            0
        }
        "forget" -> runBlocking {
            val id = opt("--id"); val tag = opt("--tag")
            val bank = opt("--bank") ?: svc.writeBank(System.getProperty("user.dir"))
            val r = svc.forget(id, tag, bank, "--yes" in args)
            out.println(r.message)
            r.matched.forEach { out.println("  ${it.id}: ${MemoryScrub.clip(it.text, 120)}") }
            if (r.applied || r.matched.isEmpty()) 0 else 3
        }
        "wipe" -> runBlocking {
            if ("--yes" !in args) { err.println("wipe deletes bank files. Run again with --yes."); return@runBlocking 3 }
            val ids = if ("--all" in args) svc.banks.known() else listOfNotNull(opt("--bank"))
            if (ids.isEmpty()) { err.println("give --bank ID or --all"); return@runBlocking 2 }
            ids.forEach { out.println("bank $it: " + if (svc.banks.wipe(it)) "deleted" else "nothing to delete") }
            0
        }
        "doctor" -> runBlocking {
            var bad = 0
            fun check(ok: Boolean, text: String) { out.println((if (ok) "ok   " else "FAIL ") + text); if (!ok) bad++ }
            check(runCatching { config.home.mkdirs(); config.home.canWrite() }.getOrDefault(false), "home ${config.home} is writable")
            check(config.enabled, "memory is switched on (enabled)")
            svc.status().forEach { check(it.memories >= 0, "bank ${it.id} opens (${it.memories} memories, ${it.waiting} waiting)") }
            check(File(config.home, "config.properties").let { !it.exists() || MemoryConfig.parse(it.readText()).keys.all(MemoryConfig::writable) }, "config.properties holds only known settings")
            out.println("info embeddings: built-in (no model; nothing is downloaded)")
            out.println("info hook timeout ${config.hookTimeoutMs} ms, context cap ${config.hookMaxContextChars} chars")
            if (config.appBank) out.println("info app bank: " + svc.appReach())
            if (bad == 0) 0 else 1
        }
        null, "help", "--help", "-h" -> { out.println(usage); 0 }
        else -> { err.println(usage); 2 }
    }
}
