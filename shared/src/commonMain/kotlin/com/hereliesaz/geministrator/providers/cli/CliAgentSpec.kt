package com.hereliesaz.geministrator.providers.cli

import com.hereliesaz.geministrator.ModelChoice
import com.hereliesaz.geministrator.ModelChoices
import com.hereliesaz.geministrator.domain.AgentCapability

/** How much a CLI agent may do in its checkout. */
enum class CliRunMode {
    /** Reads and answers; edits nothing. Used by the Test button and for read-only roles. */
    ReadOnly,

    /** Edits files in its own isolated worktree. */
    EditFiles,
}

/** Where a CLI reads its prompt from. */
enum class CliPromptChannel {
    /** Piped to its standard input: no argv size limit, and not visible in the process list. */
    Stdin,

    /** Given as an argument (bounded to [CliAgentSpec.MAX_ARGUMENT_PROMPT_CHARS]). */
    Argument,
}

/** The shape of a CLI's output, which decides how its lines are read. */
enum class CliOutputFormat { ClaudeStreamJson, CodexJsonl, PlainText }

/**
 * How to put a CLI into the phone's hidden, app-private Termux-derived runtime (docs/Local-CLI-Agents.md, "On a phone"). The desktop
 * ignores it (it uses [CliAgentSpec.npmPackage] and the programs the keeper installed). Recipes follow the design reference HG2Gui's
 * catalogue of install routes (facts only: package names and version pins), and none has been run on a device by this project.
 */
data class AndroidCliInstall(
    val source: Source,
    /** The Termux package name ([Source.TermuxPackage]) or the npm package name ([Source.Npm]). */
    val packageName: String,
    /** The exact npm version to install, or null for the latest. Ignored for a Termux package. */
    val version: String? = null,
    /** Termux packages installed first (the Node runtime for an npm CLI). */
    val runtimePackages: List<String> = emptyList(),
    /** What the keeper should know before pressing Install, in plain words. */
    val note: String = "",
) {
    enum class Source { TermuxPackage, Npm }

    /** The `npm install -g` argument (`name@version`), or null for a Termux package. */
    val npmSpec: String? get() = if (source == Source.Npm) packageName + (version?.let { "@$it" } ?: "") else null

    /** The Termux packages `apt-get install` is given for this CLI: its runtime, and the CLI itself when it is a Termux package. */
    val aptPackages: List<String> get() = runtimePackages + if (source == Source.TermuxPackage) listOf(packageName) else emptyList()
}

/**
 * A vendor's own install script, for a CLI that npm does not carry: fetched from the vendor over HTTPS and run by the shell, which is the
 * vendor's documented way to install it. Run only when the keeper presses Install.
 */
data class CliInstallScript(
    val unixUrl: String,
    /** The PowerShell script, or null where the vendor has none. */
    val windowsUrl: String? = null,
    /** `NAME=value` given to the Unix script, to keep it from asking questions nothing can answer. */
    val unixSetting: String = "",
) {
    /** The one command for this operating system, or null where there is no script for it. */
    fun command(windows: Boolean): List<String>? = if (windows) {
        windowsUrl?.let { listOf("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", "irm '$it' | iex") }
    } else {
        listOf("bash", "-c", "set -o pipefail; curl -fsSL '$unixUrl' | ${if (unixSetting.isEmpty()) "" else "$unixSetting "}bash")
    }
}

/**
 * One LLM CLI the app can drive headless (docs/Local-CLI-Agents.md). The app runs the vendor's own CLI
 * under the login the keeper already has on this computer, so it needs and keeps no API key for it.
 *
 * A spec is data: the command line it builds is pure, and **never asks the CLI to skip its own
 * permission checks** (`CliAgentSpecs.FORBIDDEN_FLAGS`; the tests build every spec in every mode and refuse a
 * command that contains one). The flags are written from the CLIs' documentation and have not been run by the
 * app's authors against every version; the Test button in Evolve › Local agents runs the installed CLI read-only and
 * says what it did, and a flag that is wrong for a version is fixed here.
 */
data class CliAgentSpec(
    /** The provider id: `cli-<name>`. */
    val id: String,
    val displayName: String,
    /** Executable names to look for, in order. */
    val binaries: List<String>,
    val versionArgs: List<String> = listOf("--version"),
    val promptChannel: CliPromptChannel,
    val outputFormat: CliOutputFormat,
    val capabilities: Set<AgentCapability>,
    /** Variables the CLI needs beyond the basics to find its own login (never an API key). */
    val authEnvironment: List<String> = emptyList(),
    /** API-key variables the keeper may choose to pass; none is passed unless they do. */
    val optionalKeyEnvironment: List<String> = emptyList(),
    /** What the CLI's own sandbox does, in words, for the keeper and the docs. */
    val sandboxNote: String,
    /**
     * Paths in a repository that this CLI reads as its own project settings (hooks, MCP servers, tool permissions), so a
     * checkout that tracks one can make it run commands. A path ending in `/` is a folder; any other entry matches a path
     * that starts with it. Matched at any depth and without regard to case.
     */
    val projectConfig: List<String> = emptyList(),
    /** The flag that lets this CLI read a folder outside where it works, or null when it has none the app knows. */
    val readDirectoryFlag: String? = null,
    /**
     * The npm package that installs this CLI (`npm install -g`), or null when the vendor installs it another way. The keeper
     * switching the CLI on, with it missing, runs exactly that command and nothing else; see DesktopCliAgents.install.
     */
    val npmPackage: String? = null,
    /** How to install it in the phone's hidden runtime, or null when there is no known route (it is then not offered on a phone). */
    val androidInstall: AndroidCliInstall? = null,
    /** The vendor's install script, used on a computer where [npmPackage] is null. */
    val installScript: CliInstallScript? = null,
    /** How it is told which model to use and how much to think. */
    val models: CliModelOptions = CliModelOptions(),
    /** How this CLI is given the app's command tool ([withCommandTool]); null for one that is not given it. */
    val commandClient: CliCommandClient? = null,
    private val build: (CliAgentSpec, CliRunMode, String) -> List<String>,
) {
    /**
     * The arguments (after the program) for [mode], without the prompt; [workingDirectory] is where it runs. The keeper's [choice] of model
     * goes first, after the subcommand where there is one: the last argument may be the flag the prompt follows.
     */
    fun fixedArguments(mode: CliRunMode, workingDirectory: String, choice: ModelChoice = ModelChoices.of(id)): List<String> {
        val fixed = build(this, mode, workingDirectory)
        val head = if (fixed.firstOrNull()?.startsWith("-") == false) 1 else 0
        return fixed.take(head) + models.arguments(choice) + fixed.drop(head)
    }

    /** The arguments (after the program) for [mode]; [workingDirectory] is where it runs. */
    fun arguments(mode: CliRunMode, workingDirectory: String, prompt: String, choice: ModelChoice = ModelChoices.of(id)): List<String> =
        fixedArguments(mode, workingDirectory, choice) + if (promptChannel == CliPromptChannel.Argument) listOf(prompt.take(MAX_ARGUMENT_PROMPT_CHARS)) else emptyList()

    /** The arguments that let this CLI read [directory] too; none for no folder or no known flag. */
    fun readAccess(directory: String?): List<String> =
        if (directory == null || readDirectoryFlag == null) emptyList() else listOf(readDirectoryFlag, directory)

    /** Whether [path] (relative to a checkout, `/`-separated) is one of this CLI's project settings ([projectConfig]). */
    fun isProjectConfig(path: String): Boolean {
        val where = "/" + path.lowercase().trimStart('/')
        return projectConfig.any { entry -> where.contains("/" + entry.lowercase()) }
    }

    companion object {
        /** An argument prompt shares the process list and the operating system's command-line limit (about 32 K on Windows). */
        const val MAX_ARGUMENT_PROMPT_CHARS = 24_000
        const val MAX_STDIN_PROMPT_CHARS = 400_000
    }
}

object CliAgentSpecs {
    /**
     * Flags that make a CLI stop asking before it acts, or lift its sandbox. The app never passes them: the
     * only approval the keeper gives is the plan gate, and the CLI's own checks stay on.
     */
    val FORBIDDEN_FLAGS: List<String> = listOf(
        "--dangerously-skip-permissions", "--yolo", "--yes-always", "--dangerously-bypass-approvals-and-sandbox",
        "danger-full-access", "--allow-all", "--always-approve", "--force", "bypassPermissions", "--approval-mode=yolo",
    )

    /** Options whose value lifts a check, in either spelling (`--approval-mode=yolo` and `--approval-mode yolo`). */
    val FORBIDDEN_OPTION_VALUES: Map<String, Set<String>> = mapOf(
        "--approval-mode" to setOf("yolo"),
        "--permission-mode" to setOf("bypassPermissions"),
        "--sandbox" to setOf("danger-full-access"),
        "-s" to setOf("danger-full-access"),
    )

    /**
     * The first thing in [arguments] (a fixed command line, not a prompt) that skips a CLI's own checks, or null: a
     * forbidden flag anywhere in an argument, or a forbidden value for an option written as `--option=value` or as
     * `--option value`. Structural, so a spec cannot slip one past by changing how it spells the option.
     */
    fun violation(arguments: List<String>): String? {
        arguments.forEachIndexed { index, argument ->
            FORBIDDEN_FLAGS.firstOrNull { argument.contains(it, ignoreCase = true) }?.let { return it }
            val joined = argument.contains('=')
            val option = argument.substringBefore('=').lowercase()
            val forbidden = FORBIDDEN_OPTION_VALUES[option] ?: return@forEachIndexed
            val value = if (joined) argument.substringAfter('=') else arguments.getOrNull(index + 1).orEmpty()
            if (forbidden.any { it.equals(value, ignoreCase = true) }) return "$option $value"
        }
        return null
    }

    /** What `-p` carries when the real task arrives on standard input. */
    const val STDIN_TASK_SENTENCE = "Carry out the task given on standard input."

    private val claudeEdit = "Read,Glob,Grep,Edit,Write"
    private val claudeRead = "Read,Glob,Grep"

    /** Claude Code. `claude -p` reads its prompt from stdin; no shell or web tool of its own is allowed: commands go through the app. */
    val Claude = CliAgentSpec(
        npmPackage = "@anthropic-ai/claude-code",
        androidInstall = AndroidCliInstall(
            AndroidCliInstall.Source.Npm, "@anthropic-ai/claude-code", version = "2.1.112", runtimePackages = listOf("nodejs-lts"),
            note = "Pinned to 2.1.112, the last release that is JavaScript: newer ones ship a native program with no Android build. Older than the current release.",
        ),
        id = "cli-claude", displayName = "Claude Code", binaries = listOf("claude"), readDirectoryFlag = "--add-dir",
        commandClient = CliCommandClient.Claude,
        promptChannel = CliPromptChannel.Stdin, outputFormat = CliOutputFormat.ClaudeStreamJson,
        capabilities = setOf(
            AgentCapability.RepositoryRead, AgentCapability.RepositoryWrite, AgentCapability.PlanGeneration,
            AgentCapability.PlanApproval, AgentCapability.TestAuthoring,
        ),
        authEnvironment = listOf("CLAUDE_CONFIG_DIR"),
        optionalKeyEnvironment = listOf("ANTHROPIC_API_KEY"),
        sandboxNote = "The app passes only Read, Glob, Grep and, when it may edit, Edit and Write as allowed tools, and disallows its shell and web tools on the command line. " +
            "A command it wants run goes through the app and waits for your yes. " +
            "Settings in the repository could change that, so a repository that tracks Claude Code settings is refused unless you allow project settings.",
        projectConfig = listOf(".claude/settings", ".mcp.json"),
        models = CliModelOptions(thinkingFlag = "--effort", thinkingWords = CliModelOptions.LOW_TO_MAX),
        build = { _, mode, _ ->
            listOf(
                "-p", "--output-format", "stream-json", "--verbose",
                "--permission-mode", if (mode == CliRunMode.EditFiles) "acceptEdits" else "plan",
                "--allowedTools", if (mode == CliRunMode.EditFiles) claudeEdit else claudeRead,
                "--disallowedTools", "Bash,WebFetch,WebSearch",
            )
        },
    )

    /**
     * Codex CLI. `codex exec -` reads stdin. Its own shell is off, so every command, one that only reads a file included,
     * goes through the app and waits for a yes. Its OS sandbox still confines its file edits to the workspace.
     */
    val Codex = CliAgentSpec(
        npmPackage = "@openai/codex",
        androidInstall = AndroidCliInstall(AndroidCliInstall.Source.TermuxPackage, "codex", note = "Installed from the Termux package repository."),
        id = "cli-codex", displayName = "Codex", binaries = listOf("codex"),
        commandClient = CliCommandClient.Codex,
        promptChannel = CliPromptChannel.Stdin, outputFormat = CliOutputFormat.CodexJsonl,
        capabilities = setOf(
            AgentCapability.RepositoryRead, AgentCapability.RepositoryWrite, AgentCapability.PlanGeneration,
            AgentCapability.PlanApproval, AgentCapability.TestAuthoring, AgentCapability.ShellExecution, AgentCapability.Testing,
        ),
        authEnvironment = listOf("CODEX_HOME"),
        optionalKeyEnvironment = listOf("CODEX_API_KEY", "OPENAI_API_KEY"),
        sandboxNote = "The app turns its own shell off: every command it wants run, reading a file included, goes through the app and waits for your yes. " +
            "Its own sandbox still keeps its file edits inside the worktree.",
        projectConfig = listOf(".codex/"),
        models = CliModelOptions(thinkingFlag = "--effort", thinkingWords = CliModelOptions.LOW_TO_MAX + listOf("ultra", "persistent"), list = CliModelList(listOf("debug", "models"), CliModelListFormat.CodexJson)),
        build = { _, mode, dir ->
            listOf(
                "exec", "--disable", "shell_tool", "--json", "--color", "never", "--skip-git-repo-check", "--sandbox", if (mode == CliRunMode.EditFiles) "workspace-write" else "read-only",
                "-C", dir, "-",
            )
        },
    )

    /**
     * Gemini CLI. The task goes to standard input and `-p` carries only a fixed sentence (Gemini appends stdin to the `-p` text),
     * so the task is neither in the process list nor limited by the command-line size. `auto_edit` approves file edits only,
     * and shell commands stay unapproved (denied headless).
     */
    val Gemini = CliAgentSpec(
        npmPackage = "@google/gemini-cli",
        androidInstall = AndroidCliInstall(
            AndroidCliInstall.Source.Npm, "@google/gemini-cli", runtimePackages = listOf("nodejs-lts"), note = "A JavaScript bundle.",
        ),
        id = "cli-gemini", displayName = "Gemini CLI", binaries = listOf("gemini"), readDirectoryFlag = "--include-directories",
        promptChannel = CliPromptChannel.Stdin, outputFormat = CliOutputFormat.PlainText,
        capabilities = setOf(
            AgentCapability.RepositoryRead, AgentCapability.RepositoryWrite, AgentCapability.PlanGeneration,
            AgentCapability.PlanApproval, AgentCapability.TestAuthoring,
        ),
        authEnvironment = listOf("GEMINI_CONFIG_DIR"),
        optionalKeyEnvironment = listOf("GEMINI_API_KEY", "GOOGLE_API_KEY"),
        sandboxNote = "File edits are approved automatically; shell commands are not, so headless it cannot run them. " +
            "A repository that tracks Gemini settings is refused unless you allow project settings.",
        projectConfig = listOf(".gemini/"),
        models = CliModelOptions(list = CliModelList(listOf("--list-models"))),
        build = { _, mode, _ ->
            // A fresh clone is a folder Gemini has never been told to trust, and headless it stops there.
            listOf("--skip-trust", "--approval-mode", if (mode == CliRunMode.EditFiles) "auto_edit" else "default", "-p", STDIN_TASK_SENTENCE)
        },
    )

    /** Qwen Code, a fork of Gemini CLI with the same headless flags. */
    val Qwen = CliAgentSpec(
        npmPackage = "@qwen-code/qwen-code",
        androidInstall = AndroidCliInstall(
            AndroidCliInstall.Source.Npm, "@qwen-code/qwen-code", runtimePackages = listOf("nodejs-lts"), note = "Not checked on Android: it is a fork of Gemini CLI.",
        ),
        id = "cli-qwen", displayName = "Qwen Code", binaries = listOf("qwen"),
        promptChannel = CliPromptChannel.Stdin, outputFormat = CliOutputFormat.PlainText,
        capabilities = Gemini.capabilities,
        optionalKeyEnvironment = listOf("OPENAI_API_KEY"),
        sandboxNote = "File edits are approved automatically; shell commands are not, so headless it cannot run them. " +
            "A repository that tracks Qwen settings is refused unless you allow project settings.",
        projectConfig = listOf(".qwen/"),
        build = { _, mode, _ -> listOf("--approval-mode", if (mode == CliRunMode.EditFiles) "auto_edit" else "default", "-p", STDIN_TASK_SENTENCE) },
    )

    /**
     * Google Antigravity CLI (`agy`). `agy -p <prompt>` runs once and prints the answer; the prompt is an argument (its documented
     * form; a stdin prompt is only for `--input-format stream-json`). In headless mode a tool that needs approval is soft-denied, so
     * with no rule in the keeper's own Antigravity settings it reads and answers and cannot edit or run commands: it is declared
     * for read-only work, and the app never passes `--dangerously-skip-permissions`. Some versions reported no output when stdout is a
     * pipe; the Test button shows it.
     */
    val Antigravity = CliAgentSpec(
        installScript = CliInstallScript("https://antigravity.google/cli/install.sh", "https://antigravity.google/cli/install.ps1"),
        id = "cli-antigravity", displayName = "Antigravity", binaries = listOf("agy"),
        androidInstall = AndroidCliInstall(
            AndroidCliInstall.Source.Npm, "@bash0816/agy-termux", version = "1.4.12", runtimePackages = listOf("nodejs-lts"),
            note = "A community build for Termux, not by Google: it downloads and patches Google's release and can update itself.",
        ),
        promptChannel = CliPromptChannel.Argument, outputFormat = CliOutputFormat.PlainText,
        capabilities = setOf(AgentCapability.RepositoryRead, AgentCapability.PlanGeneration, AgentCapability.PlanApproval),
        sandboxNote = "Headless, a tool that needs approval is denied and the run goes on, so it can read and answer but not edit or run commands " +
            "unless your own Antigravity settings already allow them. The app never skips its permission checks. " +
            "A repository that tracks Antigravity settings is refused unless you allow project settings.",
        projectConfig = listOf(".antigravity/", ".gemini/"),
        models = CliModelOptions(thinkingFlag = "--effort", thinkingWords = CliModelOptions.LOW_TO_MAX, list = CliModelList(listOf("models"))),
        build = { _, _, _ -> listOf("--output-format", "text", "-p") },
    )

    /**
     * xAI's Grok Build CLI (`grok`). `grok -p <prompt>` runs once; the app allows only Read and Grep (and Edit when the role may edit),
     * denies its shell and web tools on the command line, and never passes `--always-approve`.
     */
    val Grok = CliAgentSpec(
        npmPackage = "@xai-official/grok",
        id = "cli-grok", displayName = "Grok Build", binaries = listOf("grok"),
        versionArgs = listOf("version"),
        promptChannel = CliPromptChannel.Argument, outputFormat = CliOutputFormat.PlainText,
        capabilities = setOf(
            AgentCapability.RepositoryRead, AgentCapability.RepositoryWrite, AgentCapability.PlanGeneration,
            AgentCapability.PlanApproval, AgentCapability.TestAuthoring,
        ),
        optionalKeyEnvironment = listOf("XAI_API_KEY"),
        sandboxNote = "The app allows only the Read and Grep tools and, when it may edit, Edit, and denies its shell and web tools on the command line. " +
            "A repository that tracks Grok settings is refused unless you allow project settings.",
        projectConfig = listOf(".grok/"),
        models = CliModelOptions(thinkingFlag = "--reasoning-effort", thinkingWords = CliModelOptions.LOW_TO_MAX, list = CliModelList(listOf("models"))),
        build = { _, mode, dir ->
            listOf("--no-auto-update", "--cwd", dir, "--output-format", "plain", "--allow", "Read", "--allow", "Grep") +
                (if (mode == CliRunMode.EditFiles) listOf("--allow", "Edit") else emptyList()) +
                listOf("--deny", "Bash", "--deny", "WebFetch", "--deny", "WebSearch", "-p")
        },
    )

    /**
     * GitHub Copilot CLI (`copilot`). `copilot -p <prompt> -s --no-ask-user` runs once and prints only the answer; the app denies its
     * shell tool, allows file writes only when the role may edit, and never passes `--allow-all` or `--yolo`.
     */
    val Copilot = CliAgentSpec(
        npmPackage = "@github/copilot",
        // No Android install: its native terminal module has no Android build, in the latest release or older ones.
        id = "cli-copilot", displayName = "GitHub Copilot CLI", binaries = listOf("copilot"),
        promptChannel = CliPromptChannel.Argument, outputFormat = CliOutputFormat.PlainText,
        capabilities = Gemini.capabilities,
        sandboxNote = "Its shell tool is denied on the command line; file writes are allowed only when it may edit. " +
            "A repository that tracks Copilot settings is refused unless you allow project settings.",
        projectConfig = listOf(".copilot/", ".github/agents/", ".github/copilot/"),
        models = CliModelOptions(thinkingFlag = "--reasoning-effort", thinkingWords = CliModelOptions.NONE_TO_MAX),
        build = { _, mode, _ ->
            listOf("--no-auto-update", "--no-ask-user", "-s", "--deny-tool=shell") +
                (if (mode == CliRunMode.EditFiles) listOf("--allow-tool=write") else listOf("--deny-tool=write")) +
                listOf("-p")
        },
    )

    /**
     * Cursor's agent CLI (`agent -p <prompt>`). Headless, a change that needs approval is refused unless `--force` is given, which the
     * app never does; there is no read-only flag, so a read-only run relies on that refusal and on Cursor's own permission rules.
     */
    val Cursor = CliAgentSpec(
        installScript = CliInstallScript("https://cursor.com/install", "https://cursor.com/install?win32=true"),
        id = "cli-cursor", displayName = "Cursor", binaries = listOf("agent", "cursor-agent"),
        promptChannel = CliPromptChannel.Argument, outputFormat = CliOutputFormat.PlainText,
        capabilities = setOf(AgentCapability.RepositoryRead, AgentCapability.RepositoryWrite, AgentCapability.PlanGeneration, AgentCapability.PlanApproval),
        optionalKeyEnvironment = listOf("CURSOR_API_KEY"),
        sandboxNote = "Headless, anything that needs approval (shell commands included) is refused; the app never passes --force. " +
            "A repository that tracks Cursor settings is refused unless you allow project settings.",
        projectConfig = listOf(".cursor/"),
        models = CliModelOptions(thinkingWords = CliModelOptions.LOW_TO_MAX, thinkingNeedsModel = true, thinkingInModel = true, list = CliModelList(listOf("models"))),
        build = { _, _, _ -> listOf("--output-format", "text", "-p") },
    )

    /** Amp (`amp -x <prompt>`): the final message on stdout. It has no documented skip-everything flag; its own tool rules apply. */
    val Amp = CliAgentSpec(
        id = "cli-amp", displayName = "Amp", binaries = listOf("amp"),
        npmPackage = "@sourcegraph/amp",
        androidInstall = AndroidCliInstall(
            AndroidCliInstall.Source.Npm, "@sourcegraph/amp", version = "0.0.1778732631-gc5875c", runtimePackages = listOf("nodejs-lts"),
            note = "Pinned to the last release that is JavaScript: newer ones ship a native program with no Android build. Older than the current release.",
        ),
        promptChannel = CliPromptChannel.Argument, outputFormat = CliOutputFormat.PlainText,
        capabilities = setOf(AgentCapability.RepositoryRead, AgentCapability.PlanGeneration, AgentCapability.PlanApproval),
        optionalKeyEnvironment = listOf("AMP_API_KEY"),
        sandboxNote = "Run with its own tool permissions, which the app cannot narrow from the command line; declared for reading and planning only. " +
            "A repository that tracks Amp settings is refused unless you allow project settings.",
        projectConfig = listOf(".amp/"),
        models = CliModelOptions(thinkingFlag = "--effort", thinkingWords = CliModelOptions.LOW_TO_MAX, thinkingNeedsModel = true, list = CliModelList(listOf("models"))),
        build = { _, _, _ -> listOf("-x") },
    )

    /**
     * Meta's Muse Code (`muse`). `muse exec <prompt>` runs once and prints the answer; the prompt is an argument (a stdin prompt is not
     * documented). It is installed by Meta's own script (`curl -fsSL https://dev.meta.ai/install.sh | bash`, or `irm https://dev.meta.ai/install.ps1 | iex`
     * on Windows), not from npm, and runs under the keeper's own Muse login or a Meta API key, so a Muse Code subscription covers the work. The app
     * asks for `--approval-mode untrusted` (anything beyond its trusted reads needs approval, which a headless run cannot give) and bounds the model's
     * steps, so it is declared for reading and planning only; it has no read-only flag, so the app never passes `--disable-approval`, `--yolo` or
     * `--disable-sandbox`. Written from Meta's documentation (dev.meta.ai/docs/muse-code) and not run against a real install: the Test button shows
     * what the installed version does with these flags.
     */
    val Muse = CliAgentSpec(
        installScript = CliInstallScript("https://dev.meta.ai/install.sh", "https://dev.meta.ai/install.ps1"),
        id = "cli-muse", displayName = "Muse Code", binaries = listOf("muse"),
        promptChannel = CliPromptChannel.Argument, outputFormat = CliOutputFormat.PlainText,
        capabilities = setOf(AgentCapability.RepositoryRead, AgentCapability.PlanGeneration, AgentCapability.PlanApproval),
        optionalKeyEnvironment = listOf("META_API_KEY"),
        sandboxNote = "Run headless with approvals required for anything beyond its trusted reads, so it reads and answers but does not edit or run commands; " +
            "its own sandbox stays on. The app never skips its approvals or sandbox. A repository that tracks Muse settings (hooks in .muse/) is refused unless you allow project settings.",
        projectConfig = listOf(".muse/"),
        models = CliModelOptions(thinkingFlag = "--reasoning-effort", thinkingWords = listOf("minimal") + CliModelOptions.LOW_TO_MAX + "ultra"),
        build = { _, _, dir -> listOf("exec", "--approval-mode", "untrusted", "--max-model-steps", "40", "--workspace", dir) },
    )

    /** Kilo Code CLI (`kilo run <prompt>`). Without `--auto` a request for a permission is rejected, so it reads and answers; the app never passes `--auto`. */
    val Kilo = CliAgentSpec(
        id = "cli-kilo", displayName = "Kilo Code", binaries = listOf("kilo"),
        npmPackage = "@kilocode/cli",
        // No phone recipe: the npm package names darwin, linux and win32 only, so npm refuses to install it on Android.
        promptChannel = CliPromptChannel.Argument, outputFormat = CliOutputFormat.PlainText,
        capabilities = setOf(AgentCapability.RepositoryRead, AgentCapability.PlanGeneration, AgentCapability.PlanApproval),
        sandboxNote = "Headless, a request for a permission is rejected and the run ends, so it reads and answers; the app never passes --auto. " +
            "A repository that tracks Kilo settings is refused unless you allow project settings.",
        projectConfig = listOf(".kilo/", "kilo.json"),
        models = CliModelOptions(thinkingFlag = "--variant", thinkingWords = listOf("minimal") + CliModelOptions.LOW_TO_MAX, list = CliModelList(listOf("models"))),
        build = { _, _, dir -> listOf("run", "--dir", dir, "--format", "default") },
    )

    /** OpenCode (`opencode run <prompt>`). Beyond `run`, only the keeper's choice of model and thinking is passed. */
    val OpenCode = CliAgentSpec(
        id = "cli-opencode", displayName = "OpenCode", binaries = listOf("opencode"),
        npmPackage = "opencode-ai",
        androidInstall = AndroidCliInstall(AndroidCliInstall.Source.TermuxPackage, "opencode", note = "Installed from the Termux package repository. Not checked on a phone."),
        promptChannel = CliPromptChannel.Argument, outputFormat = CliOutputFormat.PlainText,
        capabilities = setOf(AgentCapability.RepositoryRead, AgentCapability.PlanGeneration, AgentCapability.PlanApproval),
        sandboxNote = "Run with its own permission settings, which the app cannot narrow from the command line; declared for reading and planning only. " +
            "A repository that tracks OpenCode settings is refused unless you allow project settings.",
        projectConfig = listOf(".opencode/", "opencode.json"),
        models = CliModelOptions(thinkingFlag = "--variant", thinkingWords = listOf("minimal") + CliModelOptions.LOW_TO_MAX, list = CliModelList(listOf("models"))),
        build = { _, _, _ -> listOf("run") },
    )

    /**
     * Aider (`aider --message <prompt>`). It edits only the files it is given and commits nothing here (`--no-auto-commits`); a
     * read-only run is a `--dry-run`. The app never passes `--yes-always`, so a confirmation is declined.
     */
    val Aider = CliAgentSpec(
        installScript = CliInstallScript("https://aider.chat/install.sh", "https://aider.chat/install.ps1"),
        id = "cli-aider", displayName = "Aider", binaries = listOf("aider"),
        promptChannel = CliPromptChannel.Argument, outputFormat = CliOutputFormat.PlainText,
        capabilities = setOf(AgentCapability.RepositoryRead, AgentCapability.RepositoryWrite, AgentCapability.PlanGeneration, AgentCapability.PlanApproval),
        sandboxNote = "It asks before changing anything and the app never answers yes for it; a read-only run is a dry run. Commits are off. " +
            "A repository that tracks Aider settings is refused unless you allow project settings.",
        projectConfig = listOf(".aider"),
        models = CliModelOptions(thinkingFlag = "--reasoning-effort", thinkingWords = listOf("low", "medium", "high")),
        build = { _, mode, _ ->
            listOf("--no-auto-commits", "--no-pretty", "--no-stream") +
                (if (mode == CliRunMode.ReadOnly) listOf("--dry-run") else emptyList()) + listOf("--message")
        },
    )

    /**
     * Block's goose (`goose run`). The task goes to standard input (`-i -`, documented as "use - for stdin"), with no session stored and
     * only the model's answer on stdout (`-q`). Goose's permission mode (autonomous, approve, smart approve) is the keeper's own
     * configuration, which the app cannot narrow from the command line, so it is declared for reading and planning only and the app
     * never changes the mode. Flags from the goose CLI reference (goose-docs.ai, guides/goose-cli-commands); not run by this project
     * against every version, and the Test button shows what the installed one did.
     */
    val Goose = CliAgentSpec(
        installScript = CliInstallScript(
            "https://github.com/block/goose/releases/latest/download/download_cli.sh", unixSetting = "CONFIGURE=false",
        ),
        id = "cli-goose", displayName = "Goose", binaries = listOf("goose"),
        promptChannel = CliPromptChannel.Stdin, outputFormat = CliOutputFormat.PlainText,
        capabilities = setOf(AgentCapability.RepositoryRead, AgentCapability.PlanGeneration, AgentCapability.PlanApproval),
        optionalKeyEnvironment = listOf("OPENAI_API_KEY", "ANTHROPIC_API_KEY", "GOOGLE_API_KEY"),
        sandboxNote = "Run with its own permission mode, which the app cannot narrow from the command line and never changes; declared for reading and planning only. " +
            "A repository that tracks Goose settings (hints, extensions) is refused unless you allow project settings.",
        projectConfig = listOf(".goosehints", ".goose/"),
        build = { _, _, _ -> listOf("run", "--no-session", "-q", "--output-format", "text", "-i", "-") },
    )

    /**
     * Charm's Crush (`crush run <prompt>`, the documented non-interactive form). Its permissions are the keeper's own rules (allowed
     * and denied tools in its configuration); the app passes none of them and never passes `--yolo`, which skips every prompt. Declared
     * for reading and planning only.
     */
    val Crush = CliAgentSpec(
        id = "cli-crush", displayName = "Crush", binaries = listOf("crush"),
        npmPackage = "@charmland/crush",
        promptChannel = CliPromptChannel.Argument, outputFormat = CliOutputFormat.PlainText,
        capabilities = setOf(AgentCapability.RepositoryRead, AgentCapability.PlanGeneration, AgentCapability.PlanApproval),
        optionalKeyEnvironment = listOf("ANTHROPIC_API_KEY", "OPENAI_API_KEY"),
        sandboxNote = "Run with its own permission rules, which the app cannot narrow from the command line; it never passes --yolo. Declared for reading and planning only. " +
            "A repository that tracks Crush settings (a crushrc or crush.json file, or a .crush folder) is refused unless you allow project settings.",
        projectConfig = listOf(".crushrc", "crushrc", "crush.json", ".crush/"),
        models = CliModelOptions(thinkingFlag = "--reasoning-effort", thinkingWords = listOf("low", "medium", "high"), list = CliModelList(listOf("models"))),
        build = { _, _, _ -> listOf("run") },
    )

    /** Every CLI the app knows how to drive. Adding one is adding a spec here. */
    val all: List<CliAgentSpec> = listOf(Claude, Codex, Gemini, Qwen, Antigravity, Grok, Copilot, Cursor, Amp, Muse, Kilo, OpenCode, Aider, Goose, Crush)

    fun byId(id: String): CliAgentSpec? = all.firstOrNull { it.id == id }
}
