#!/usr/bin/env python3
"""Release immutability and version policy check.

No workflow in this repository publishes a release: HereLiesAz/workflows does (the APK, the installers, the terminal programs
and the Play bundle). This checks what is still this repository's to get wrong: that no workflow here edits or deletes a
published release or moves a version tag, that the checked-in `app.versionName` is a four-part version with BUILD 0, and that
every artifact a workflow downloads is uploaded by a step in that same workflow.
"""
from pathlib import Path
import re


def artifact_contract_violations(name, text):
    """Names a workflow downloads that none of its steps uploads.

    A templated upload name (`${{ matrix.artifact }}`) is resolved from the literal `artifact:`
    values of the workflow's matrix entries.
    """
    uploads = set()
    downloads = set()
    lines = text.split("\n")
    for index, line in enumerate(lines):
        step = re.match(r"^(\s*)(- )?uses: actions/(upload|download)-artifact@", line)
        if not step:
            continue
        # The step's own keys sit at this indent; a line indented less is the next step or the
        # end of the steps list, so adjacent steps without a blank line are never merged.
        key_indent = len(step.group(1)) + (2 if step.group(2) else 0)
        body = []
        for following in lines[index + 1:]:
            if following.strip() and len(following) - len(following.lstrip()) < key_indent:
                break
            body.append(following)
        found = re.search(r"^\s+name: (\S+)", "\n".join(body), re.MULTILINE)
        if found:
            (uploads if step.group(3) == "upload" else downloads).add(found.group(1))
    if any("${{" in u for u in uploads):
        uploads.update(m.group(1) for m in re.finditer(r"^\s*(?:- )?artifact: (\S+)", text, re.MULTILINE))
    return [
        f"{name} downloads artifact '{d}' that no step in the workflow uploads"
        for d in sorted(downloads)
        if "${{" not in d and d not in uploads
    ]


def main():
    all_workflows = {
        path.name: path.read_text(encoding="utf-8")
        for path in sorted(Path(".github/workflows").glob("*.yml"))
    }
    properties = Path("gradle.properties").read_text(encoding="utf-8")

    forbidden = {
        "rolling release": "rolling release job/name",
        'tag_name="latest-v': "rolling latest-v tag",
        "gh release edit ": "editing an existing release",
        "gh release delete ": "deleting an existing release",
        "gh release delete-asset ": "deleting an existing release asset",
        "--clobber": "clobbering an existing release asset",
        "git tag -f": "force-moving a tag",
        "git tag -fa": "force-moving an annotated tag",
        'git push origin "$tag_name" --force': "force-pushing a version tag",
    }

    violations = [
        f"{label} ({name})"
        for name, text in all_workflows.items()
        for token, label in forbidden.items()
        if token in text.lower()
    ]

    match = re.search(r"^app\.versionName=(\d+)\.(\d+)\.(\d+)\.(\d+)$", properties, re.MULTILINE)
    if not match:
        violations.append("app.versionName is not MAJOR.MINOR.PATCH.BUILD")
    elif match.group(4) != "0":
        violations.append("checked-in app.versionName BUILD must be 0; CI supplies the release build number")

    for name, text in all_workflows.items():
        violations.extend(artifact_contract_violations(name, text))

    if violations:
        raise SystemExit(
            "Release immutability/version policy violated:\n- "
            + "\n- ".join(sorted(set(violations)))
        )

    print("Immutable MAJOR.MINOR.PATCH.BUILD release policy verified.")


if __name__ == "__main__":
    main()
