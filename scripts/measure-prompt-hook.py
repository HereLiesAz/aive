#!/usr/bin/env python3
"""How long a prompt waits for the memory hook (docs/architecture/MEMORY_GIT_BANKS.md, "The delay of a prompt").

Usage: python3 scripts/measure-prompt-hook.py [--aive FILE] [--sessions N] [--prompts N]

Makes a throwaway home folder, git repository and memory seed, banks N made-up sessions there through the hooks, then times prompts through
tools/hosts/banks.sh as a host runs it. Nothing of yours is read or changed and nothing is sent; the folder is deleted at the end.
Build the program first with ./gradlew :cliApp:installDist (it is at cliApp/build/install/aive/bin/aive).
"""
import argparse
import base64
import json
import os
import secrets
import shutil
import statistics
import subprocess
import sys
import tempfile
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SCRIPT = os.path.join(ROOT, "tools/hosts/banks.sh")
BUILT = os.path.join(ROOT, "cliApp/build/install/aive/bin/aive")
BIRDS = ["pelican", "heron", "cormorant", "gannet", "plover", "curlew", "avocet", "egret"]
PLACES = ["harbour lighthouse", "salt marsh", "north pier", "river mouth", "old quay", "tide pools"]
MONTHS = ["March", "April", "June", "September", "October"]


def chat(n):
    bird, place, month = BIRDS[n % len(BIRDS)], PLACES[n % len(PLACES)], MONTHS[n % len(MONTHS)]
    lines = []
    for turn in range(6):
        lines.append({"type": "user", "message": {"role": "user", "content": "Help me plan part %d of the %s survey %d at the %s." % (turn + 1, bird, n, place)}})
        lines.append({"type": "assistant", "message": {"role": "assistant", "content": [{"type": "text", "text":
            "Decision: part %d of the %s survey %d at the %s starts in the first week of %s, and the ledger is signed each evening." % (turn + 1, bird, n, place, month)}]}})
    return "".join(json.dumps(line) + "\n" for line in lines)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--aive", help="the aive program (default: the built one, then the one on your PATH)")
    ap.add_argument("--sessions", type=int, default=20, help="made-up sessions to bank first (default 20)")
    ap.add_argument("--prompts", type=int, default=20, help="prompts to time (default 20)")
    a = ap.parse_args()
    if a.sessions < 1 or a.prompts < 1:
        ap.error("--sessions and --prompts are at least 1")
    aive = a.aive or (BUILT if os.path.isfile(BUILT) else shutil.which("aive"))
    if not aive or not os.path.isfile(aive):
        sys.exit("No aive program: build it with ./gradlew :cliApp:installDist, or name it with --aive.")

    with tempfile.TemporaryDirectory(prefix="aive-measure-", ignore_cleanup_errors=True) as tmp:
        home, project, tools = (os.path.join(tmp, d) for d in ("home", "project", "bin"))
        for d in (home, project, tools):
            os.mkdir(d)
        os.symlink(os.path.abspath(aive), os.path.join(tools, "aive"))
        env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        env.update(
            HOME=home, PATH=tools + os.pathsep + env["PATH"], CLAUDE_PROJECT_DIR=project,
            # Java takes the home folder from the system, not from HOME.
            JAVA_TOOL_OPTIONS=("%s -Duser.home=%s" % (env.get("JAVA_TOOL_OPTIONS", ""), home)).strip(),
            AIVE_BANK_SEED="aive-bank-seed-1-" + base64.urlsafe_b64encode(secrets.token_bytes(32)).decode().rstrip("="))
        subprocess.run(["git", "init", "-q", project], check=True, env=env)

        def call(command, given=None):
            began = time.perf_counter()
            done = subprocess.run(command, input=json.dumps(given or {}), text=True, capture_output=True, env=env, cwd=project)
            took = (time.perf_counter() - began) * 1000
            if done.returncode != 0:
                sys.exit("%s failed (%d): %s" % (" ".join(command), done.returncode, done.stderr))
            return took, done

        def times(command, given=None):
            return [call(command, given)[0] for _ in range(a.prompts)]

        for n in range(a.sessions):
            path = os.path.join(tmp, "s%d.jsonl" % n)
            with open(path, "w", encoding="utf8") as f:
                f.write(chat(n))
            # Not through the script, which would not wait for it.
            _, done = call(["aive", "memory", "hook", "claude", "end"], {"session_id": "s%d" % n, "transcript_path": path})
            if not os.path.isdir(os.path.join(home, ".aive/memory-git")):
                sys.exit("The program did not use the throwaway home folder, so nothing was measured: " + done.stderr)
            print("\rbanked %d of %d" % (n + 1, a.sessions), end="", file=sys.stderr, flush=True)
        print(file=sys.stderr)

        ask = {"session_id": "asking", "transcript_path": os.path.join(tmp, "asking.jsonl"), "prompt": "When does the pelican survey at the harbour lighthouse start?"}
        hook = ["sh", SCRIPT, "claude", "prompt"]
        _, first = call(hook, ask)
        if "additionalContext" not in first.stdout:
            with open(os.path.join(home, ".aive/memory-git/hooks.log"), encoding="utf8") as f:
                sys.exit("The hook added nothing to the prompt, so nothing was measured:\n" + f.read())
        rows = [("a prompt, whole hook", times(hook, ask)), ("starting the program alone", times(["aive", "memory", "git", "--help"]))]
        print("%d sessions banked, %d prompts, milliseconds" % (a.sessions, a.prompts))
        print("%-28s %8s %8s %8s" % ("", "median", "fastest", "slowest"))
        for name, took in rows:
            print("%-28s %8.0f %8.0f %8.0f" % (name, statistics.median(took), min(took), max(took)))


if __name__ == "__main__":
    main()
