#!/usr/bin/env python3
"""Fail if the checked-in host plugins are out of sync or invalid.

Usage: python3 -I tools/hosts/check.py
Regenerates into a temp dir and compares with the repository, then validates:
  - every manifest parses and has its required fields
  - every aive_* tool named anywhere in the output exists in mcpBridge Tools.kt
  - every skill has name and description, and its name matches its folder
  - no bypass flags, no key-shaped text, no tokens in MCP configs
  - no memory tool, memory skill or memory command anywhere (memory is not a tool)
  - the Claude Code, Codex and Gemini CLI plugins' hooks call hosts and events the CLI knows, and their one command is /remindme
  - the workflow is pinned, runs for the memory branch only, has no more rights than it needs and names no owner
  - every tool's method and path is a real control API route (ControlApi.kt), and no tool is missing its route
  - every `aive <command>` and every endpoint a capability names exists in the headless CLI or the control API
"""
import filecmp
import json
import os
import re
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
import generate  # noqa: E402

TOOLS_KT = os.path.join(ROOT, "mcpBridge/src/main/kotlin/com/hereliesaz/geministrator/mcpbridge/Tools.kt")
CONTROL_API_KT = os.path.join(ROOT, "shared/src/commonMain/kotlin/com/hereliesaz/geministrator/control/ControlApi.kt")
CLI_DIR = os.path.join(ROOT, "cliApp/src/main/kotlin")
errors = []


def err(m):
    errors.append(m)


def real_tools():
    src = open(TOOLS_KT, encoding="utf8").read()
    return set(re.findall(r'Tool\(\s*"(aive_[a-z_]+)"', src))


def tool_routes():
    """(name, METHOD, path) for every Tool(...) in Tools.kt: the constructor is name, description, method, path."""
    src = open(TOOLS_KT, encoding="utf8").read()
    return re.findall(r'Tool\(\s*"(aive_[a-z_]+)",\s*"(?:[^"\\]|\\.)*",\s*"(GET|POST|PUT|PATCH|DELETE)",\s*"(/[^"]*)"', src)


def control_routes():
    src = open(CONTROL_API_KT, encoding="utf8").read()
    return set(re.findall(r'ControlRoute\(ControlMethod\.(GET|POST|PUT|PATCH|DELETE),\s*"(/[^"]*)"', src))


def cli_source():
    out = []
    for d, _, fs in os.walk(CLI_DIR):
        for f in fs:
            if f.endswith(".kt"):
                out.append(open(os.path.join(d, f), encoding="utf8").read())
    return "\n".join(out)


def check_grounding(cat):
    """Every tool maps to a real route and every CLI command and endpoint a skill names exists (a skill must not teach a call that is not there)."""
    tools, routes = tool_routes(), control_routes()
    if len(tools) != len(real_tools()):
        err("could not read every tool's method and path from Tools.kt (%d of %d)" % (len(tools), len(real_tools())))
    if len(routes) < 20:
        err("could not read the route table from ControlApi.kt (found %d)" % len(routes))
    def shape(path):
        return re.sub(r"\{[^}]*\}", "{}", path)

    routes = {(m, shape(p)) for m, p in routes}
    tools = [(n, m, shape(p)) for n, m, p in tools]
    for name, method, path in tools:
        if (method, path) not in routes:
            err("tool %s maps to %s %s, which is not a control API route" % (name, method, path))
    mapped = {(m, p) for _, m, p in tools}
    # A route with no tool is allowed (some are for other callers); a session route without one would strand the session skills.
    for m, p in sorted(r for r in routes if r[1].startswith("/sessions/")):
        if (m, p) not in mapped:
            err("session route %s %s has no bridge tool" % (m, p))
    cli = cli_source()
    api = open(CONTROL_API_KT, encoding="utf8").read()
    for c in cat["capabilities"]:
        for line in c.get("cli", []):
            words = line.split()
            if len(words) < 2 or words[0] != "aive":
                continue
            verb = words[1]
            sub = words[2] if len(words) > 2 and re.fullmatch(r"[a-z]+", words[2]) else None
            # `aive hives list` is `command("hives list", ...)`; `aive run` or `aive serve` is a quoted word in the CLI's own dispatch.
            pattern = r'"%s %s"' % (verb, sub) if sub else r'"%s"' % verb
            if not re.search(pattern, cli):
                err("capability %s names `%s`, but the CLI has no such command (%s)" % (c["id"], line, pattern))
        for ep in c.get("endpoints", []):
            path = ep.split()[-1]
            if path not in api:
                err("capability %s names endpoint %s, which ControlApi does not serve" % (c["id"], ep))


def files_under(base, subs):
    out = []
    for s in subs:
        p = os.path.join(base, s)
        if os.path.isfile(p):
            out.append(s)
        for d, _, fs in os.walk(p):
            for f in fs:
                out.append(os.path.relpath(os.path.join(d, f), base))
    return sorted(out)


def compare(tmp):
    a, b = files_under(tmp, generate.MANAGED), files_under(ROOT, generate.MANAGED)
    for f in sorted(set(a) - set(b)):
        err("missing from repository (run generate.py): " + f)
    for f in sorted(set(b) - set(a)):
        err("stale file not produced by the generator: " + f)
    for f in sorted(set(a) & set(b)):
        if not filecmp.cmp(os.path.join(tmp, f), os.path.join(ROOT, f), shallow=False):
            err("out of date (run generate.py): " + f)
    return a


def jload(rel):
    try:
        return json.load(open(os.path.join(ROOT, rel), encoding="utf8"))
    except Exception as e:  # noqa: BLE001
        err("%s: not valid JSON: %s" % (rel, e))
        return {}


def need(obj, keys, rel):
    for k in keys:
        if not obj.get(k):
            err("%s: missing required field %s" % (rel, k))


def validate(files):
    tools = real_tools()
    for t in tools:
        if "memory" in t:
            err("Tools.kt defines a memory tool: " + t)
    for c in generate.load()["capabilities"]:
        if "memory" in c["id"] or any("memory" in t for t in c["tools"]):
            err("capability %s offers a memory command" % c["id"])
    if len(tools) < 20:
        err("could not read the tool list from Tools.kt (found %d)" % len(tools))
    cat = generate.load()
    check_grounding(cat)
    for c in cat["capabilities"]:
        for t in c["tools"]:
            if t not in tools:
                err("catalog %s names a tool that does not exist: %s" % (c["id"], t))
        if c["status"] == "available":
            need(c, ["title", "description", "when", "example", "safety", "steps"], "capability " + c["id"])
            if not (c["tools"] or c["cli"] or c["endpoints"]):
                err("capability %s has nothing grounded" % c["id"])
        elif not c.get("planned_reason"):
            err("planned capability %s needs planned_reason" % c["id"])
    mp = jload(".claude-plugin/marketplace.json")
    need(mp, ["name", "owner", "plugins"], "marketplace.json")
    for p in mp.get("plugins", []):
        need(p, ["name", "source"], "marketplace.json plugin")
        if not os.path.isdir(os.path.join(ROOT, p.get("source", "x"))):
            err("marketplace source missing: " + str(p.get("source")))
    pj = jload("plugins/claude/aive/.claude-plugin/plugin.json")
    need(pj, ["name", "version", "description"], "plugin.json")
    if pj.get("name") and mp.get("plugins") and mp["plugins"][0]["name"] != pj["name"]:
        err("marketplace entry name and plugin.json name differ")
    for rel in ("plugins/claude/aive/.mcp.json", "plugins/codex/mcp.json", "plugins/antigravity/mcp_config.json"):
        j = jload(rel)
        for n, s in j.get("mcpServers", {}).items():
            need(s, ["command"], rel + " server " + n)
            if "env" in s or "headers" in s:
                err(rel + ": holds env/headers; none are allowed (placeholders only in docs)")
    cm = jload(".agents/plugins/marketplace.json")
    need(cm, ["name", "plugins"], ".agents/plugins/marketplace.json")
    for p in cm.get("plugins", []):
        need(p, ["name", "source", "policy", "category"], ".agents/plugins/marketplace.json plugin")
        need(jload(os.path.join(p["source"]["path"], "plugin.json")), ["$schema", "name", "version", "description"], "Codex plugin.json")
    ge = jload("plugins/gemini/aive/gemini-extension.json")
    need(ge, ["name", "version", "mcpServers"], "gemini-extension.json")
    oa = jload("plugins/openai/aive-collective.openapi.json")
    if not str(oa.get("openapi", "")).startswith("3.1"):
        err("openapi must be 3.1.x")
    toml = open(os.path.join(ROOT, "plugins/codex/config.toml.snippet"), encoding="utf8").read()
    if "[mcp_servers.aive]" not in toml or "command" not in toml:
        err("codex snippet lacks [mcp_servers.aive] command")
    bad = [r"--dangerously", r"--yolo", r"bypass-permissions", r"auto-approve", r"skip[- ]approval",
           r"sk-[A-Za-z0-9]{16,}", r"ghp_[A-Za-z0-9]{20,}", r"AIza[0-9A-Za-z_-]{20,}", r"Bearer [A-Za-z0-9._-]{20,}"]
    for f in files:
        text = open(os.path.join(ROOT, f), encoding="utf8").read()
        for t in set(re.findall(r"aive_[a-z_]+", text)):
            if t not in tools:
                err("%s names an unknown tool: %s" % (f, t))
        # Memory is not a tool (docs/MCP.md, "Memory is not a tool"): the memory layer supplies cues by itself, and no generated plugin
        # offers a model-directed memory command (search, read, propose) or a memory skill.
        if re.search(r"aive[_-]memory|memory[_-](search|read|propose)", text, re.I):
            err("%s offers a memory command; memory is not a tool" % f)
        for pat in bad:
            for m in re.finditer(pat, text, re.I):
                line = text[max(0, text.rfind("\n", 0, m.start())):text.find("\n", m.end())]
                # the safety text may forbid these; only a suggestion is a failure
                if not re.search(r"\b(never|not|no|don't|do not|without)\b", line, re.I):
                    err("%s: forbidden text %r" % (f, m.group(0)))
        if f.endswith("/SKILL.md"):
            fm = re.match(r"---\nname: (.+)\ndescription: (.+)\n---\n", text)
            if not fm:
                err(f + ": bad frontmatter")
            elif os.path.basename(os.path.dirname(f)) != fm.group(1):
                err(f + ": name does not match folder")
            elif len(fm.group(1)) > 64:
                err(f + ": name too long")
            for must in ("approv", "untrusted"):
                if must not in text.lower():
                    err("%s: safety text lacks '%s'" % (f, must))


BANKS = {
    # host: (plugin folder, how its hooks name the script, its command file)
    "claude": ("plugins/claude/aive", "${CLAUDE_PLUGIN_ROOT}/hooks/banks.sh", "remindme.md"),
    "codex": ("plugins/codex", "${PLUGIN_ROOT}/hooks/banks.sh", None),
    "gemini": ("plugins/gemini/aive", "${extensionPath}/hooks/banks.sh", "remindme.toml"),
}


def check_banks():
    cli = cli_source()
    known = re.search(r"val EVENTS = listOf\(([^)]*)\)", cli)
    words = set(re.findall(r'"([a-z]+)"', known.group(1))) if known else set()
    hosts = set(re.findall(r'^    [A-Z][a-z]+\("([a-z]+)", "[A-Za-z]+", "[a-z_]+", ', cli, re.M))
    if hosts != set(BANKS):
        err("plugins with memory hooks: %s; the CLI's hosts are %s" % (sorted(BANKS), sorted(hosts)))
    used = set()
    for host, (base, script_path, command) in BANKS.items():
        script = open(os.path.join(ROOT, base, "hooks/banks.sh"), encoding="utf8").read()
        for event, groups in jload(base + "/hooks/hooks.json").get("hooks", {}).items():
            for hook in (h for g in groups for h in g["hooks"]):
                line = " ".join([hook.get("command", "")] + hook.get("args", [])).replace('"', "")
                called = line.split()[-1] if line else ""
                if line != "sh %s %s %s" % (script_path, host, called):
                    err("%s hooks.json %s does not run the plugin's own script" % (host, event))
                    continue
                used.add(called)
                if not re.search(r"^\s*(?:[a-z]+ \| )*%s(?: \| [a-z]+)*\)$" % called, script, re.M):
                    err("banks.sh does not handle " + called)
                if host == "codex" and event == "SessionEnd" and hook["timeout"] > 3:
                    err("Codex allows SessionEnd three seconds")
        folder = os.path.join(ROOT, base, "commands")
        if (os.listdir(folder) if os.path.isdir(folder) else []) != ([command] if command else []):
            err("the %s plugin has one command, %s" % (host, command))
    if used != words:
        err("the plugins' hooks call %s; the CLI's hook events are %s" % (sorted(used), sorted(words)))
    base = BANKS["claude"][0]
    flow = open(os.path.join(ROOT, base, "workflow/aive-banks.yml"), encoding="utf8").read()
    for line in re.findall(r"uses:\s*(.+)", flow):
        if not re.fullmatch(r"[\w.-]+/[\w./-]+@[0-9a-f]{40} # v[\d.]+", line):
            err("workflow action is not pinned to a commit: " + line)
    if "\non:\n  push:\n    branches:\n      - aive-banks\n\npermissions:\n  contents: write\n\n" not in flow:
        err("the workflow must run for pushes to aive-banks only, with contents: write and no other right")
    if "!contains(github.event.head_commit.message, '[aive-banks drained]')" not in flow or 'const val DRAINED = "[aive-banks drained]"' not in cli:
        err("the workflow must not run for its own commits")
    if generate.load()["plugin"]["author"].lower() in flow.lower():
        err("the workflow names an owner")


def main():
    with tempfile.TemporaryDirectory() as tmp:
        generate.render(tmp)
        files = compare(tmp)
    validate(files)
    check_banks()
    if errors:
        print("host plugins check FAILED:")
        for e in errors:
            print(" -", e)
        return 1
    print("host plugins check ok (%d files)" % len(files))
    return 0


if __name__ == "__main__":
    sys.exit(main())
