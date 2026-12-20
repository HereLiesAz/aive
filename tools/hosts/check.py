#!/usr/bin/env python3
"""Fail if the checked-in host plugins are out of sync or invalid.

Usage: python3 -I tools/hosts/check.py
Regenerates into a temp dir and compares with the repository, then validates:
  - every manifest parses and has its required fields
  - every aive_* tool named anywhere in the output exists in mcpBridge Tools.kt
  - every skill has name and description, and its name matches its folder
  - no bypass flags, no key-shaped text, no tokens in MCP configs
  - no memory tool, memory skill or memory command anywhere (memory is not a tool)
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
errors = []


def err(m):
    errors.append(m)


def real_tools():
    src = open(TOOLS_KT, encoding="utf8").read()
    return set(re.findall(r'Tool\(\s*"(aive_[a-z_]+)"', src))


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
    for rel in ("plugins/claude/aive/.mcp.json", "plugins/antigravity/mcp_config.json"):
        j = jload(rel)
        for n, s in j.get("mcpServers", {}).items():
            need(s, ["command"], rel + " server " + n)
            if "env" in s or "headers" in s:
                err(rel + ": holds env/headers; none are allowed (placeholders only in docs)")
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


def main():
    with tempfile.TemporaryDirectory() as tmp:
        generate.render(tmp)
        files = compare(tmp)
    validate(files)
    if errors:
        print("host plugins check FAILED:")
        for e in errors:
            print(" -", e)
        return 1
    print("host plugins check ok (%d files)" % len(files))
    return 0


if __name__ == "__main__":
    sys.exit(main())
