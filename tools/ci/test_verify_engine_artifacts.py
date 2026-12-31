#!/usr/bin/env python3
"""Offline guards for the nightly's source-built Android-engine handoff."""

import copy
import unittest

from verify_engine_artifacts import ABIS, verify

SHA = "d" * 40
REPOSITORY = "owner/Peak"
BRANCH = "arena/native-test"
RUN_ID = 42
WORKFLOW_ID = 99


def run():
    return {
        "id": RUN_ID,
        "workflow_id": WORKFLOW_ID,
        "path": ".github/workflows/engine.yml",
        "head_sha": SHA,
        "head_branch": BRANCH,
        "event": "workflow_dispatch",
        "status": "completed",
        "conclusion": "success",
        "repository": {"full_name": REPOSITORY},
    }


def artifacts():
    return {"artifacts": [
        {"name": abi, "expired": False, "digest": "sha256:" + "a" * 64}
        for abi in ABIS
    ] + [{"name": "shader-diagnostics", "expired": False}]}


def checked(r=None, a=None, **kwargs):
    verify(r if r is not None else run(), a if a is not None else artifacts(),
           run_id=kwargs.get("run_id", RUN_ID), sha=kwargs.get("sha", SHA),
           branch=kwargs.get("branch", BRANCH), repository=kwargs.get("repository", REPOSITORY),
           workflow_id=kwargs.get("workflow_id", WORKFLOW_ID))


class EngineProvenanceTests(unittest.TestCase):
    def test_accepts_only_two_current_abi_artifacts_from_a_successful_run(self):
        checked()

    def test_rejects_an_engine_built_from_another_commit_or_branch(self):
        for field, value in (("head_sha", "e" * 40), ("head_branch", "main")):
            with self.subTest(field=field):
                r = run()
                r[field] = value
                with self.assertRaises(ValueError):
                    checked(r=r)

    def test_rejects_wrong_workflow_repository_or_id(self):
        for field, value in (("id", 40), ("workflow_id", 100),
                             ("path", ".github/workflows/nightly.yml")):
            with self.subTest(field=field):
                r = run()
                r[field] = value
                with self.assertRaises(ValueError):
                    checked(r=r)
        r = run()
        r["repository"]["full_name"] = "other/Peak"
        with self.assertRaises(ValueError):
            checked(r=r)

    def test_rejects_incomplete_or_failed_runs(self):
        for field, value in (("conclusion", "failure"), ("status", "in_progress"),
                             ("event", "push")):
            with self.subTest(field=field):
                r = run()
                r[field] = value
                with self.assertRaises(ValueError):
                    checked(r=r)

    def test_rejects_missing_duplicate_expired_or_unhashed_artifacts(self):
        for broken in range(5):
            with self.subTest(broken=broken):
                a = artifacts()
                if broken == 0:
                    a["artifacts"].pop(0)
                elif broken == 1:
                    a["artifacts"].append(copy.deepcopy(a["artifacts"][0]))
                elif broken == 2:
                    a["artifacts"][0]["expired"] = True
                elif broken == 3:
                    a["artifacts"][0]["digest"] = "sha256:not-a-digest"
                else:
                    del a["artifacts"][0]["digest"]
                with self.assertRaises(ValueError):
                    checked(a=a)

    def test_rejects_invalid_expected_identity(self):
        for kwargs in ({"run_id": -1}, {"workflow_id": 0}, {"sha": "short"}):
            with self.subTest(kwargs=kwargs), self.assertRaises(ValueError):
                checked(**kwargs)


if __name__ == "__main__":
    unittest.main()
