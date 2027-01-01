package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.workflow.RepositoryFileProposal

/** POSIX shell quoting, pure. A quoted word is one literal word to `sh` and `bash`, whatever it holds. */
object PosixShell {
    /** [text] as one single-quoted word: `'` becomes `'\''`, and a NUL (which no shell can hold) is dropped. */
    fun quote(text: String): String = "'" + text.replace("\u0000", "").replace("'", "'\\''") + "'"
}

/** What [CliRunScript.build] decided: a script to hand to the Linux runtime's `bash`, or the plain reason it will not. */
sealed interface CliRunBuild {
    /** [script] goes to `bash -s` on standard input; [promptTruncated] says the prompt was cut to fit. */
    data class Ready(val script: String, val promptTruncated: Boolean) : CliRunBuild

    data class Refused(val reason: String) : CliRunBuild
}

/** One run of a vendor CLI inside the hidden Linux runtime (docs/Local-CLI-Agents.md, "On a phone"). Every field is checked by [CliRunScript.build]. */
data class CliRunRequest(
    val spec: CliAgentSpec,
    val mode: CliRunMode,
    /** The repository the runtime's git clones, or null for a question with no repository. */
    val repositoryUrl: String?,
    /** The branch or tag to clone (depth 1), or null for the remote's default. */
    val baseRef: String?,
    /** The new branch the work is committed to: `aive/cli-...`. */
    val branch: String,
    /** Names the run's folder in the runtime's home; letters, digits and `-` only survive. */
    val runId: String,
    val prompt: String,
    /** A fresh random hex string (16 to 64 digits) the result block is fenced with; the CLI never sees it. */
    val nonce: String,
    /** Hands the CLI its vendor key variable(s), if the keeper has them set in the runtime. Off by default. */
    val passKeys: Boolean = false,
    val allowProjectConfig: Boolean = false,
    /**
     * Whether the host sets the CLI's phone sign-in variable ([CliPhoneSignIn]) on this process: the script then forwards that one
     * variable, by name, into the CLI's bare environment. The value is never in the script.
     */
    val signedIn: Boolean = false,
    /**
     * The keeper's secrets the host sets on this process for the CLI, each as [CliRunScript.SECRET_VARIABLE_PREFIX] and its name: the script
     * forwards it under its name. A value is never in the script.
     */
    val secretNames: Set<String> = emptySet(),
    /**
     * Whether the clone may use the one-shot variable `AIVE_GIT_TOKEN` (set by the host for this process only, never in a
     * command line or on disk) as an HTTP header for this https host alone. Ignored for a non-https address.
     */
    val useRepositoryToken: Boolean = false,
    val timeoutSeconds: Int = CliRunScript.DEFAULT_TIMEOUT_SECONDS,
    val commitSubject: String = "Aive CLI agent",
    /** Where the runtime sees a copy of the app's documentation, or null. A CLI with a flag for a second folder is let read it. */
    val docsPath: String? = null,
    /**
     * The app's command tool for this run, for a CLI that takes it ([CliAgentSpec.commandClient]). Its token is in the script:
     * it opens only this device's loopback, and ends with the run.
     */
    val commandTool: CliCommandEndpoint? = null,
)

/**
 * Builds the one shell script The Aive hands to the hidden Linux runtime's `bash` (on standard input). Pure: no Android
 * types, nothing is run here. Every value that is not a constant of this file reaches the script only as a single-quoted
 * word in a variable assignment or an array ([PosixShell.quote]); the script body is fixed text that never contains one. The
 * prompt travels in a quoted here-document whose end marker holds the run's secret nonce.
 *
 * What the script does, in order: refuses unless the home folder is where it expects; finds the CLI (`command -v`); clones the
 * repository with the runtime's git (hooks off, no `ext::` or file transport, no prompts); makes the branch; refuses a checkout
 * that tracks the CLI's own project settings (unless allowed) or a symlink that leaves the tree; runs the CLI from a bare
 * environment (`env -i`) under `timeout`, its prompt on stdin or as its last argument; for an editing run, refuses a change to
 * Git's control files or an escaping symlink, commits with hooks off under a fixed identity and takes the patch; prints one
 * bounded, nonce-fenced result block ([CliRunResultParser]); and deletes its folder.
 */
object CliRunScript {
    /**
     * Inside the runtime, which sees the same paths a Termux session does (the app's private Termux-derived prefix is mapped there by
     * proot, so the pinned bootstrap's hard-coded paths hold). The run folder is under home.
     */
    const val RUNTIME_PREFIX = "/data/data/com.termux/files/usr"
    const val RUNTIME_HOME = "/data/data/com.termux/files/home"
    const val RUNTIME_PATH = "$RUNTIME_PREFIX/bin"
    private const val TERMUX_VERSION = "0.118.3"

    /** APT archives live in the guest app cache, outside usr; list state stays inside usr. */
    private const val COMMAND_CONFIG_FILE = "command-tool.json"
    private const val APT_ARCHIVES = "/data/data/com.termux/cache/apt/archives"
    private const val APT_LISTS = "$RUNTIME_PREFIX/var/lib/apt/lists"

    /** The Termux packages every CLI needs, installed once when the runtime is prepared (the bootstrap itself has bash and the core tools). */
    val BASE_PACKAGES: List<String> = listOf("git", "openssh", "ripgrep", "nodejs-lts")
    const val DEFAULT_TIMEOUT_SECONDS = 30 * 60

    /** The three sections of the result block together stay far under any pipe or memory bound. */
    const val ANSWER_MAX_BYTES = 40_000
    const val STDERR_MAX_BYTES = 2_000
    const val PATCH_MAX_BYTES = 45_000

    /** The prompt is cut so the whole script stays small. */
    const val MAX_PROMPT_CHARS = 60_000
    private const val MAX_SCRIPT_BYTES = 300_000

    /** Name of the one-shot variable the host may set for the clone; see [CliRunRequest.useRepositoryToken]. */
    const val TOKEN_VARIABLE = "AIVE_GIT_TOKEN"

    /** What the host puts before a secret's name on this process, so no secret can stand for one of the script's own variables. */
    const val SECRET_VARIABLE_PREFIX = "AIVE_SECRET_"

    /** Proxy and certificate variables passed on from the runtime's own environment when set; nothing else is, apart from the spec's own. */
    val PASSED_ENVIRONMENT: List<String> = listOf(
        "HTTP_PROXY", "HTTPS_PROXY", "NO_PROXY", "ALL_PROXY", "http_proxy", "https_proxy", "no_proxy", "all_proxy",
        "SSL_CERT_FILE", "SSL_CERT_DIR", "NODE_EXTRA_CA_CERTS", "REQUESTS_CA_BUNDLE",
    )

    private val nonceShape = Regex("^[0-9a-f]{16,64}$")
    private val branchShape = Regex("^aive/cli-[A-Za-z0-9][A-Za-z0-9._-]{0,80}$")
    private val refShape = Regex("^[A-Za-z0-9][A-Za-z0-9._/-]{0,100}$")
    private val variableShape = Regex("^[A-Za-z_][A-Za-z0-9_]{0,63}$")
    private val binaryShape = Regex("^[A-Za-z0-9][A-Za-z0-9._+-]{0,63}$")
    private val npmSpecShape = Regex("^(@[a-z0-9][a-z0-9._-]*/)?[a-z0-9][a-z0-9._-]*(@[0-9]+\\.[0-9]+\\.[0-9]+(-[0-9A-Za-z.]+)?)?$")
    private val aptPackageShape = Regex("^[a-z0-9][a-z0-9+.-]*$")
    private const val PATH_CHARS = "[A-Za-z0-9._~%+/-]"
    private val httpsUrl = Regex("^https://([A-Za-z0-9][A-Za-z0-9.-]*(:[0-9]{1,5})?)/[A-Za-z0-9._~%+-]$PATH_CHARS*$")
    private val sshUrl = Regex("^ssh://[A-Za-z0-9_][A-Za-z0-9_.-]*@[A-Za-z0-9][A-Za-z0-9.-]*(:[0-9]{1,5})?/[A-Za-z0-9._~%+-]$PATH_CHARS*$")
    private val scpUrl = Regex("^[A-Za-z0-9_][A-Za-z0-9_.-]*@[A-Za-z0-9][A-Za-z0-9.-]*:[A-Za-z0-9._~%+-]$PATH_CHARS*$")

    /** Why [url] may not be cloned, or null. Only `https://host/path`, `ssh://user@host/path` and `user@host:path`; no embedded password, no `-` start, no `ext::`. */
    fun repositoryUrlProblem(url: String): String? = when {
        url.length > 400 -> "The repository address is too long."
        url.any { it.isISOControl() || it.isWhitespace() } -> "The repository address has a space or control character."
        url.startsWith("-") -> "The repository address starts with a dash."
        url.contains("..") -> "The repository address has \"..\" in it."
        httpsUrl.matches(url) || sshUrl.matches(url) || scpUrl.matches(url) -> null
        else -> "Only https://, ssh:// and user@host:path repository addresses are cloned, with no password in them."
    }

    /** The `host[:port]` of an https address that passed [repositoryUrlProblem], else null. */
    fun httpsAuthority(url: String): String? = httpsUrl.matchEntire(url)?.groupValues?.getOrNull(1)

    /** The run's folder name: letters, digits and `-`, at most 40, never empty. */
    fun safeRunId(text: String): String = text.filter { (it.isLetterOrDigit() && it.code < 128) || it == '-' }.take(40).ifBlank { "run" }

    /** Where the run lives inside the runtime. */
    fun runFolder(runId: String): String = "$RUNTIME_HOME/.aive-cli/${safeRunId(runId)}"

    /** Where what the run prints is written as it prints it; it outlives the run folder, and the host reads and removes it. */
    fun logFolder(runId: String): String = "$RUNTIME_HOME/.aive-logs/${safeRunId(runId)}"

    fun build(request: CliRunRequest): CliRunBuild {
        val spec = request.spec
        if (!nonceShape.matches(request.nonce)) return CliRunBuild.Refused("The run's nonce is not 16 to 64 hex digits.")
        if (!branchShape.matches(request.branch) || request.branch.contains("..") || request.branch.endsWith(".") || request.branch.endsWith(".lock")) {
            return CliRunBuild.Refused("The branch name \"${request.branch.take(60)}\" is not an aive/cli-... name of plain characters.")
        }
        val url = request.repositoryUrl
        if (url != null) repositoryUrlProblem(url)?.let { return CliRunBuild.Refused(it) }
        val baseRef = request.baseRef
        if (baseRef != null && (!refShape.matches(baseRef) || baseRef.contains(".."))) {
            return CliRunBuild.Refused("The base branch name has characters a branch name does not.")
        }
        if (url == null && request.mode == CliRunMode.EditFiles) return CliRunBuild.Refused("Editing needs a repository to clone; a question with no repository is read-only.")
        if (request.timeoutSeconds !in 30..7200) return CliRunBuild.Refused("The timeout must be between 30 seconds and 2 hours.")
        val binaries = spec.binaries
        if (binaries.isEmpty() || binaries.any { !binaryShape.matches(it) }) return CliRunBuild.Refused("${spec.displayName} has no usable program name.")
        val keyNames = if (request.passKeys) spec.optionalKeyEnvironment else emptyList()
        val signInNames = if (request.signedIn) listOfNotNull(CliPhoneSignIn.of(spec)?.variable) else emptyList()
        val environmentNames = (PASSED_ENVIRONMENT + spec.authEnvironment + keyNames + signInNames).distinct()
        if (environmentNames.any { !variableShape.matches(it) }) return CliRunBuild.Refused("${spec.displayName} names an environment variable that is not a plain name.")

        if (request.secretNames.any { !variableShape.matches(it) || it in environmentNames }) return CliRunBuild.Refused("A secret's name is not one ${spec.displayName} can be given.")

        val folder = runFolder(request.runId)
        val tree = "$folder/tree"
        val fixed = spec.fixedArguments(request.mode, tree) + (if (request.signedIn) CliPhoneSignIn.of(spec)?.arguments.orEmpty() else emptyList()) +
            spec.readAccess(request.docsPath)
        CliAgentSpecs.violation(fixed)?.let { return CliRunBuild.Refused("${spec.displayName} was not started: its command line contains $it, which the app never passes.") }
        val wired = request.commandTool?.let { spec.withCommandTool(fixed, it.url, it.token, "$folder/$COMMAND_CONFIG_FILE") }

        val stdin = spec.promptChannel == CliPromptChannel.Stdin
        val limit = if (stdin) MAX_PROMPT_CHARS else minOf(MAX_PROMPT_CHARS, CliAgentSpec.MAX_ARGUMENT_PROMPT_CHARS)
        val clean = request.prompt.replace("\u0000", "").replace("\r\n", "\n")
        val prompt = clean.take(limit)
        val delimiter = "AIVE_PROMPT_END_${request.nonce}"
        if (prompt.contains(delimiter)) return CliRunBuild.Refused("The prompt contains the run's private marker.")

        val tokenHost = if (request.useRepositoryToken && url != null) httpsAuthority(url).orEmpty() else ""
        val hint = if (spec.androidInstall != null) " (press Install)" else ""
        val header = StringBuilder()
        fun assign(name: String, value: String) { header.append(name).append('=').append(PosixShell.quote(value)).append('\n') }
        fun array(name: String, values: List<String>) {
            header.append(name).append("=(").append(values.joinToString(" ") { PosixShell.quote(it) }).append(")\n")
        }
        assign("NONCE", request.nonce)
        assign("HOMEEXPECT", RUNTIME_HOME)
        assign("PATHVALUE", RUNTIME_PATH)
        assign("RUN", folder)
        assign("LOGDIR", logFolder(request.runId))
        assign("REPOURL", url.orEmpty())
        assign("BASEREF", baseRef.orEmpty())
        assign("BRANCH", request.branch)
        assign("MODE", if (request.mode == CliRunMode.EditFiles) "edit" else "read")
        assign("TIMEOUT", request.timeoutSeconds.toString())
        assign("STDINPROMPT", if (stdin) "1" else "0")
        assign("ALLOWCFG", if (request.allowProjectConfig) "1" else "0")
        assign("TOKENHOST", tokenHost)
        assign("MSG", request.commitSubject.lineSequence().firstOrNull().orEmpty().filter { !it.isISOControl() }.trim().take(72).ifBlank { "Aive CLI agent" })
        assign("AUTOPAT", RepositoryFileProposal.automationPathPattern())
        assign("JSONOUT", if (spec.outputFormat == CliOutputFormat.PlainText) "0" else "1")
        assign("PROVID", spec.id)
        assign("DNAME", spec.displayName)
        assign("HINT", hint)
        array("BINS", binaries)
        array("ARGS", wired?.arguments ?: fixed)
        assign("CMDTOOL", if (wired != null) "1" else "0")
        assign("CMDCFG", wired?.configFile.orEmpty())
        array("CMDENV", wired?.environment.orEmpty().map { (name, value) -> "$name=$value" })
        array("ENVNAMES", environmentNames)
        assign("SECRETPREFIX", SECRET_VARIABLE_PREFIX)
        array("SECRETNAMES", request.secretNames.toList())
        array("CFGPATS", spec.projectConfig.map { it.lowercase().replace("\n", "") })
        header.append("IFS= read -r -d '' PROMPT <<'").append(delimiter).append("' || true\n")
        header.append(prompt).append('\n').append(delimiter).append('\n')

        val script = header.toString() + BODY.replace('§', '$')
        if (script.encodeToByteArray().size > MAX_SCRIPT_BYTES) return CliRunBuild.Refused("The prompt is too large to hand to the runtime.")
        return CliRunBuild.Ready(script, promptTruncated = clean.length > limit)
    }

    /**
     * The script that runs one allowed command in [folder], made if need be. APT is pointed at the cache and list folders
     * an install uses, so that `apt-get` works as the command writes it.
     */
    fun commandScript(folder: String, command: String, timeoutSeconds: Int): String = buildString {
        val apt = "$RUNTIME_HOME/.aive-apt.conf"
        append("export DEBIAN_FRONTEND=noninteractive\n")
        append("mkdir -p -- ").append(PosixShell.quote("$APT_ARCHIVES/partial")).append(' ').append(PosixShell.quote("$APT_LISTS/partial")).append("\n")
        append("printf '%s\\n' ").append(PosixShell.quote("Dir::Cache::archives \"$APT_ARCHIVES/\";")).append(' ')
        append(PosixShell.quote("Dir::State::lists \"$APT_LISTS/\";")).append(" > ").append(PosixShell.quote(apt)).append("\n")
        append("export APT_CONFIG=").append(PosixShell.quote(apt)).append("\n")
        append("mkdir -p -- ").append(PosixShell.quote(folder)).append(" && cd -- ").append(PosixShell.quote(folder)).append(" || exit 125\n")
        append("exec timeout -k 10 ").append(timeoutSeconds).append(" bash -c ").append(PosixShell.quote(command)).append(" </dev/null\n")
    }

    /** A script that reports, for each of [names], where the runtime finds it (`command -v`). Names are plain program names. */
    fun probeScript(nonce: String, names: List<String>): String? {
        if (!nonceShape.matches(nonce) || names.isEmpty() || names.size > 64 || names.any { !binaryShape.matches(it) }) return null
        return "NONCE=${PosixShell.quote(nonce)}\nNAMES=(${names.joinToString(" ") { PosixShell.quote(it) }})\n" + PROBE_BODY.replace('§', '$')
    }

    /**
     * A script that installs Termux packages (`apt-get install`, after `apt-get update` when [update]) and then, when [npmSpec]
     * is given, `npm install -g <name[@version]>`, and reports the exit code and the tail of the output. Null when a name is not
     * a plain package name. Every APT operation repairs its guest cache and list staging directories first, without
     * replacing the bootstrap or changing repository signature checks.
     */
    fun installScript(nonce: String, aptPackages: List<String>, npmSpec: String?, update: Boolean): String? {
        if (!nonceShape.matches(nonce) || aptPackages.size > 16 || aptPackages.any { !aptPackageShape.matches(it) }) return null
        if (npmSpec != null && !npmSpecShape.matches(npmSpec)) return null
        if (aptPackages.isEmpty() && npmSpec == null && !update) return null
        return "NONCE=${PosixShell.quote(nonce)}\nUPDATE=${if (update) "1" else "0"}\nNPMSPEC=${PosixShell.quote(npmSpec.orEmpty())}\n" +
            "APTPKGS=(${aptPackages.joinToString(" ") { PosixShell.quote(it) }})\n" +
            "APT_ARCHIVES=${PosixShell.quote(APT_ARCHIVES)}\nAPT_LISTS=${PosixShell.quote(APT_LISTS)}\n" + INSTALL_BODY.replace('§', '$')
    }

    /**
     * Run by the runtime's node on a CLI's JSON output that is too long to bring back: it keeps the lines that carry the answer and the
     * usage, with their long texts cut (and marked), so what is printed is still whole lines of JSON. No single quote may appear in it.
     */
    private const val COMPACT_JS = """
const lines = require("fs").readFileSync(process.argv[1], "utf8").split("\n");
let message = null, failure = null, result = null;
const turns = [];
for (const line of lines) {
  let o;
  try { o = JSON.parse(line); } catch (e) { continue; }
  if (!o || typeof o !== "object") continue;
  const type = o.type || (o.msg && o.msg.type);
  if (type === "result") result = { type: type, subtype: o.subtype, is_error: o.is_error, result: o.result, usage: o.usage, total_cost_usd: o.total_cost_usd };
  else if (type === "assistant" || type === "agent_message" || (type === "item.completed" && o.item && o.item.type === "agent_message")) message = o;
  else if (type === "turn.completed") turns.push({ type: type, usage: o.usage });
  else if (type === "error" || type === "turn.failed") failure = o;
}
const cut = (v, n) => typeof v === "string" ? (v.length > n ? v.slice(0, n) + "\n[Cut: the rest was too long to bring back.]" : v)
  : Array.isArray(v) ? v.map((x) => cut(x, n))
  : v && typeof v === "object" ? Object.fromEntries(Object.entries(v).map(([k, x]) => [k, cut(x, n)]))
  : v;
const fit = (o, max) => {
  let n = 19000, text = JSON.stringify(cut(o, n));
  while (Buffer.byteLength(text) > max && n > 100) { n = Math.floor(n / 2); text = JSON.stringify(cut(o, n)); }
  return text;
};
const out = [];
if (message) out.push(fit(message, 8000));
for (const turn of turns.slice(-20)) out.push(JSON.stringify(turn));
if (failure) out.push(fit(failure, 4000));
if (result) out.push(fit(result, 24000));
process.stdout.write(out.join("\n"));
"""

    // Fixed texts. `§` stands for `$` (Kotlin would read it as its own), and is replaced before the text is used.
    private const val PROBE_BODY = """
printf 'AIVE-READY %s\n' "§NONCE"
for n in "§{NAMES[@]}"; do
  p="§(command -v "§n" 2>/dev/null)"
  case "§p" in
    /*) printf 'AIVE-FOUND %s %s %s\n' "§NONCE" "§n" "§p" ;;
    *) printf 'AIVE-MISSING %s %s\n' "§NONCE" "§n" ;;
  esac
done
"""

    private const val INSTALL_BODY = """
export DEBIAN_FRONTEND=noninteractive
CODE=0
# Everything an installer prints goes to the run's output as it happens (so the app can say what is being done) and to a file kept for the end.
LOG="§{HOME:-/tmp}/.aive-install.§§.log"
: > "§LOG"
APT_DIR_OPTIONS=(-o "Dir::Cache::archives=§APT_ARCHIVES/" -o "Dir::State::lists=§APT_LISTS/")
if [ "§UPDATE" = 1 ] || [ "§{#APTPKGS[@]}" -gt 0 ]; then
  mkdir -p -- "§APT_ARCHIVES/partial" "§APT_LISTS/partial" 2>&1 | tee -a "§LOG"; CODE=§{PIPESTATUS[0]}
fi
if [ "§CODE" = 0 ] && [ "§UPDATE" = 1 ]; then
  timeout -k 10 600 apt-get "§{APT_DIR_OPTIONS[@]}" update 2>&1 | tee -a "§LOG"; CODE=§{PIPESTATUS[0]}
fi
# What is already installed is brought level first: a newer package built against a newer library otherwise cannot start (node and libcrypto).
if [ "§CODE" = 0 ] && [ "§UPDATE" = 1 ]; then
  timeout -k 10 1500 apt-get "§{APT_DIR_OPTIONS[@]}" dist-upgrade -y -o Dpkg::Options::=--force-confold 2>&1 | tee -a "§LOG"; CODE=§{PIPESTATUS[0]}
fi
if [ "§CODE" = 0 ] && [ "§{#APTPKGS[@]}" -gt 0 ]; then
  timeout -k 10 1500 apt-get "§{APT_DIR_OPTIONS[@]}" install -y -o Dpkg::Options::=--force-confold -- "§{APTPKGS[@]}" 2>&1 | tee -a "§LOG"; CODE=§{PIPESTATUS[0]}
fi
if [ "§CODE" = 0 ] && [ -n "§NPMSPEC" ]; then
  if ! command -v npm >/dev/null 2>&1; then printf 'AIVE-NONPM %s\n' "§NONCE"; rm -f "§LOG"; exit 0; fi
  timeout -k 10 900 npm install -g --no-audit --no-fund --loglevel=http -- "§NPMSPEC" 2>&1 | tee -a "§LOG"; CODE=§{PIPESTATUS[0]}
fi
printf 'AIVE-INSTALL %s %s\n' "§NONCE" "§CODE"
tail -c 2000 "§LOG"; rm -f "§LOG"
printf '\nAIVE-INSTALL-END %s\n' "§NONCE"
"""

    private const val BODY = """
set -u
umask 077
OUT="§LOGDIR/out"
ERR="§LOGDIR/err"
ANS="§OUT"
sect() { printf 'AIVE-%s-BEGIN %s\n' "§1" "§NONCE"; if [ -f "§2" ]; then "§3" -c "§4" "§2"; fi; printf '\nAIVE-%s-END %s\n' "§1" "§NONCE"; }
compact() {
  [ -f "§OUT" ] && [ "§(wc -c < "§OUT")" -gt $ANSWER_MAX_BYTES ] || return 0
  ATRUNC=1
  [ "§JSONOUT" = 1 ] && command -v node >/dev/null 2>&1 || return 0
  node -e '$COMPACT_JS' "§OUT" >"§RUN/short" 2>/dev/null && [ -s "§RUN/short" ] && ANS="§RUN/short"
}
fin() {
  R="§(printf '%s' "§{2:-}" | tr '\r\n' '  ' | cut -c1-300)"
  compact
  {
    printf 'AIVE-RESULT-BEGIN %s\n' "§NONCE"
    printf 'status=%s\n' "§1"
    printf 'exit=%s\n' "§{EXITCODE:-0}"
    printf 'branch=%s\n' "§{BRANCHOUT:-}"
    printf 'commit=%s\n' "§{COMMITOUT:-}"
    printf 'patch-truncated=%s\n' "§{PTRUNC:-0}"
    printf 'answer-truncated=%s\n' "§{ATRUNC:-0}"
    printf 'reason=%s\n' "§R"
    sect ANSWER "§ANS" tail $ANSWER_MAX_BYTES
    sect STDERR "§ERR" tail $STDERR_MAX_BYTES
    sect PATCH "§RUN/patch" head $PATCH_MAX_BYTES
    printf 'AIVE-RESULT-END %s\n' "§NONCE"
  }
  exit 0
}
badlink() {
  find "§TREE" -path "§TREE/.git" -prune -o -type l -print0 2>/dev/null | while IFS= read -r -d '' l; do
    t="§(readlink -- "§l")"
    case "§t" in /*) r="§(realpath -m -- "§t" 2>/dev/null)" ;; *) r="§(realpath -m -- "§(dirname -- "§l")/§t" 2>/dev/null)" ;; esac
    case "§r" in "§TREEREAL"|"§TREEREAL"/*) ;; *) printf '%s\n' "§{l#"§TREE"/}"; break ;; esac
  done
}
doclone() { timeout -k 5 300 "§{G[@]}" clone "§{CL[@]}" -- "§REPOURL" "§TREE" >"§LOGDIR/clone.out" 2>&1; }
[ "§HOME" = "§HOMEEXPECT" ] || fin refused "The runtime's home folder is not where The Aive expects it."
case "§RUN" in "§HOME"/.aive-cli/?*) ;; *) fin refused "The run folder is not under the runtime's home." ;; esac
mkdir -p -- "§HOME/.aive-cli" && chmod 700 "§HOME/.aive-cli" && rm -rf -- "§RUN" && mkdir -- "§RUN" && mkdir -- "§RUN/tmp" || fin failed "Could not make a work folder in the runtime."
trap 'rm -rf -- "§RUN"' EXIT
mkdir -p -- "§LOGDIR" || fin failed "Could not make a log folder in the runtime."
TREE="§RUN/tree"
BIN=""
for b in "§{BINS[@]}"; do
  p="§(command -v "§b" 2>/dev/null)"
  case "§p" in /*) BIN="§p"; break ;; esac
done
[ -n "§BIN" ] || fin refused "§DNAME is not installed in the runtime§HINT"
export GIT_TERMINAL_PROMPT=0
: "§{GIT_SSH_COMMAND:=ssh -o BatchMode=yes -o StrictHostKeyChecking=accept-new}"; export GIT_SSH_COMMAND
G=(git -c core.hooksPath=/dev/null -c core.fsmonitor=false -c core.autocrlf=false -c protocol.ext.allow=never -c protocol.file.allow=never)
if [ -n "§REPOURL" ]; then
  CL=(--depth 1 --no-tags --single-branch)
  if [ -n "§BASEREF" ]; then CL+=(--branch "§BASEREF"); fi
  if [ -n "§TOKENHOST" ] && [ -n "§{AIVE_GIT_TOKEN:-}" ]; then
    ( export GIT_CONFIG_COUNT=1 "GIT_CONFIG_KEY_0=http.https://§TOKENHOST/.extraHeader" "GIT_CONFIG_VALUE_0=Authorization: Basic §(printf 'x-access-token:%s' "§AIVE_GIT_TOKEN" | base64 -w0)"; doclone ) || fin failed "The runtime's git could not clone the repository: §(tail -c 250 "§LOGDIR/clone.out")"
  else
    doclone || fin failed "The runtime's git could not clone the repository (a private repository needs the token option): §(tail -c 250 "§LOGDIR/clone.out")"
  fi
  unset AIVE_GIT_TOKEN
  TREEREAL="§(realpath -- "§TREE")"
  BASE="§("§{G[@]}" -C "§TREE" rev-parse HEAD 2>/dev/null)" || fin failed "The clone has no commit to work from."
  "§{G[@]}" -C "§TREE" checkout -q -b "§BRANCH" || fin failed "Could not make the branch §BRANCH."
  BRANCHOUT="§BRANCH"
  if [ "§ALLOWCFG" != 1 ] && [ "§{#CFGPATS[@]}" -gt 0 ]; then
    GP=()
    for pt in "§{CFGPATS[@]}"; do GP+=(-e "/§pt"); done
    HIT="§("§{G[@]}" -C "§TREE" ls-files | tr 'A-Z' 'a-z' | sed 's|^|/|' | grep -F "§{GP[@]}" | head -n 1)"
    [ -z "§HIT" ] || fin refused "This repository tracks §DNAME project settings (§HIT), which can make it run commands, so it was not started."
  fi
  LK="§(badlink)"
  [ -z "§LK" ] || fin refused "This repository tracks a symbolic link that points outside the checkout (§LK), so §DNAME was not started."
else
  unset AIVE_GIT_TOKEN
  mkdir -- "§TREE" || fin failed "Could not make a folder to work in."
  TREEREAL="§(realpath -- "§TREE")"
fi
printf '%s' "§PROMPT" > "§RUN/prompt"
# PREFIX and TERMUX_VERSION are how a program knows it is in Termux: Gemini CLI will not start on Android without them.
E=("PATH=§PATHVALUE" "HOME=§HOME" "TMPDIR=§RUN/tmp" "LANG=C.UTF-8" "NO_COLOR=1" "TERM=dumb" "PREFIX=$RUNTIME_PREFIX" "TERMUX_VERSION=$TERMUX_VERSION")
for v in "§{ENVNAMES[@]}"; do
  if [ -n "§{!v:-}" ]; then E+=("§v=§{!v}"); fi
done
for v in "§{SECRETNAMES[@]}"; do
  w="§SECRETPREFIX§v"
  if [ -n "§{!w:-}" ]; then E+=("§v=§{!w}"); fi
done
if [ "§CMDTOOL" = 1 ]; then
  if [ -n "§CMDCFG" ]; then printf '%s' "§CMDCFG" > "§RUN/$COMMAND_CONFIG_FILE" || fin failed "Could not write the command tool's settings."; fi
  for v in "§{CMDENV[@]}"; do E+=("§v"); done
  # The tool is on this device: no proxy stands between the CLI and it.
  E+=("NO_PROXY=§{NO_PROXY:+§NO_PROXY,}127.0.0.1,localhost")
fi
ARGV=("§{ARGS[@]}")
if [ "§STDINPROMPT" = 1 ]; then INFILE="§RUN/prompt"; else INFILE=/dev/null; ARGV+=("§(cat "§RUN/prompt")"); fi
cd "§TREE" || fin failed "Could not enter the work folder."
env -i "§{E[@]}" timeout -k 10 "§TIMEOUT" "§BIN" "§{ARGV[@]}" <"§INFILE" >"§OUT" 2>"§ERR"
EXITCODE=§?
if [ "§EXITCODE" = 124 ] || [ "§EXITCODE" = 137 ]; then fin failed "§DNAME timed out and was stopped."; fi
if [ "§EXITCODE" != 0 ]; then fin failed "§DNAME failed (exit §EXITCODE)."; fi
if [ -n "§REPOURL" ] && [ "§MODE" = edit ]; then
  CH="§("§{G[@]}" -C "§TREE" status --porcelain=v1 -z --untracked-files=all | tr '\0' '\n')"
  if printf '%s\n' "§CH" | grep -qiE "§AUTOPAT"; then fin failed "§DNAME changed a CI or automation file; the change was discarded."; fi
  if printf '%s\n' "§CH" | grep -qiE '(^|[ /])\.git(attributes|modules)?(/|§)'; then fin failed "§DNAME changed a file that controls how Git behaves; the change was discarded."; fi
  LK="§(badlink)"
  [ -z "§LK" ] || fin failed "§DNAME made a symbolic link that points outside the checkout (§LK); the change was discarded."
  "§{G[@]}" -C "§TREE" add -A >/dev/null 2>&1
  if ! "§{G[@]}" -C "§TREE" diff --cached --quiet; then
    "§{G[@]}" -C "§TREE" -c user.name=Aive -c user.email=aive@localhost -c commit.gpgsign=false commit --no-verify -q -m "§MSG" -m "Aive-Provider: §PROVID" >/dev/null 2>&1 || fin failed "Could not commit §DNAME's changes."
    COMMITOUT="§("§{G[@]}" -C "§TREE" rev-parse HEAD)"
    "§{G[@]}" -C "§TREE" diff --no-ext-diff --no-textconv "§BASE" "§COMMITOUT" > "§RUN/patch" 2>/dev/null
    if [ "§(wc -c < "§RUN/patch")" -gt $PATCH_MAX_BYTES ]; then PTRUNC=1; fi
  fi
fi
fin ok ""
"""
}
