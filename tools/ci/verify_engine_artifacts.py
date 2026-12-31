#!/usr/bin/env python3
"""Refuse native artifacts that cannot be tied to this checkout and engine run.

The caller retrieves the JSON with gh api, verifies it here before using
`gh run download`, and checks the downloaded libraries' ELF machine IDs. No
public release is changed by this script.
"""

import argparse
import json
import re
from pathlib import Path

ABIS = ("arm64-v8a", "armeabi-v7a")


def verify(run: dict, listing: dict, *, run_id: int, sha: str, branch: str,
           repository: str, workflow_id: int) -> None:
    expected = {
        "id": run_id,
        "workflow_id": workflow_id,
        "path": ".github/workflows/engine.yml",
        "head_sha": sha,
        "head_branch": branch,
        "event": "workflow_dispatch",
        "status": "completed",
        "conclusion": "success",
    }
    if run_id < 1 or workflow_id < 1 or not re.fullmatch(r"[0-9a-f]{40}", sha):
        raise ValueError("invalid native run ID, workflow ID or checkout SHA")
    for key, value in expected.items():
        if run.get(key) != value:
            raise ValueError(f"native engine run has the wrong {key}")
    if run.get("repository", {}).get("full_name") != repository:
        raise ValueError("native engine run belongs to another repository")
    artifacts = listing.get("artifacts")
    if not isinstance(artifacts, list):
        raise ValueError("native engine artifact list is missing")
    for abi in ABIS:
        matches = [a for a in artifacts if isinstance(a, dict) and a.get("name") == abi]
        if len(matches) != 1:
            raise ValueError(f"expected one {abi} artifact from this run")
        artifact = matches[0]
        if artifact.get("expired") is not False:
            raise ValueError(f"{abi} artifact has expired")
        if not re.fullmatch(r"sha256:[0-9a-f]{64}", str(artifact.get("digest", ""))):
            raise ValueError(f"{abi} artifact lacks a SHA-256 digest")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run_json", type=Path)
    parser.add_argument("artifacts_json", type=Path)
    parser.add_argument("run_id", type=int)
    parser.add_argument("sha")
    parser.add_argument("branch")
    parser.add_argument("repository")
    parser.add_argument("workflow_id", type=int)
    args = parser.parse_args()
    try:
        verify(
            json.loads(args.run_json.read_text()),
            json.loads(args.artifacts_json.read_text()),
            run_id=args.run_id,
            sha=args.sha,
            branch=args.branch,
            repository=args.repository,
            workflow_id=args.workflow_id,
        )
    except (ValueError, OSError, TypeError) as error:
        parser.exit(1, f"Native engine provenance rejected: {error}\n")
    print(f"Verified Android engine artifacts from run {args.run_id} at {args.sha[:12]}")


if __name__ == "__main__":
    main()
