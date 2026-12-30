#!/usr/bin/env python3
"""Apply new upstream work on top of this fork without losing fork customisations.

The upstream commit synced last time is stored in .github/upstream-base and used
as the 3-way merge base, so it stays correct even if upstream rewrites history.
  * only upstream changed something -> take upstream
  * only the fork changed something -> keep the fork
  * both changed the same lines     -> keep the fork's lines
.github/ always stays the fork's own.

Usage: sync_upstream.py <upstream-url> <upstream-branch>
Creates a local merge commit; the workflow verifies and pushes it.
"""
import os
import subprocess
import sys
import tempfile

BASE_FILE = ".github/upstream-base"


def git(*args, check=True, data=None, env=None):
    result = subprocess.run(["git", *args], input=data, capture_output=True, env=env)
    if check and result.returncode != 0:
        sys.exit(f"git {' '.join(args)} failed:\n{result.stderr.decode(errors='replace')}")
    return result


def out(*args, **kwargs):
    return git(*args, **kwargs).stdout.decode().strip()


def report(changed, conflicts, upstream=""):
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a") as f:
            f.write(f"changed={'true' if changed else 'false'}\n")
    lines = [f"Upstream: {upstream[:12]}" if changed else "No new upstream commits."]
    if conflicts:
        lines.append("Both sides changed these files; the fork's lines were kept:")
        lines += [f"- {path}" for path in conflicts]
    print("\n".join(lines))
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as f:
            f.write("\n".join(lines) + "\n")


def merge_blobs(stages, tmp):
    """Return (mode, oid) for a conflicted path, or None to delete it."""
    if 2 not in stages:  # the fork deleted it: stays deleted
        return None
    if 3 not in stages:  # upstream deleted a file the fork customised: keep it
        return stages[2]
    paths = []
    for stage in (2, 1, 3):
        path = os.path.join(tmp, str(stage))
        with open(path, "wb") as f:
            if stage in stages:
                f.write(git("cat-file", "blob", stages[stage][1]).stdout)
        paths.append(path)
    merged = git("merge-file", "-p", "--ours", *paths, check=False)
    if merged.returncode != 0:  # binary file
        return stages[2]
    oid = out("hash-object", "-w", "--stdin", data=merged.stdout)
    return stages[2][0], oid


def main(url, branch):
    if out("status", "--porcelain", "--untracked-files=no"):
        sys.exit("The working tree is not clean.")
    git("fetch", "--quiet", "--no-tags", url, branch)
    upstream = out("rev-parse", "FETCH_HEAD")
    head = out("rev-parse", "HEAD")

    base = git("show", f"HEAD:{BASE_FILE}", check=False).stdout.decode().strip()
    if not base or git("cat-file", "-e", f"{base}^{{commit}}", check=False).returncode != 0:
        base = out("merge-base", "HEAD", upstream)
    if base == upstream:
        report(False, [])
        return

    result = git("merge-tree", "--write-tree", "-z", "--no-messages",
                 f"--merge-base={base}", head, upstream, check=False)
    if result.returncode not in (0, 1):
        sys.exit(result.stderr.decode(errors="replace"))
    records = result.stdout.decode().split("\0")
    tree, conflicted = records[0], {}
    for record in records[1:]:
        if not record:
            break
        info, path = record.split("\t", 1)
        mode, oid, stage = info.split()
        conflicted.setdefault(path, {})[int(stage)] = (mode, oid)

    with tempfile.TemporaryDirectory() as tmp:
        env = dict(os.environ, GIT_INDEX_FILE=os.path.join(tmp, "index"))
        git("read-tree", tree, env=env)
        for path, stages in conflicted.items():
            entry = merge_blobs(stages, tmp)
            if entry:
                git("update-index", "--add", "--cacheinfo", f"{entry[0]},{entry[1]},{path}", env=env)
            else:
                git("update-index", "--force-remove", "--", path, env=env)

        # Workflows and scripts belong to the fork.
        git("rm", "-r", "-f", "--cached", "--quiet", "--ignore-unmatch", ".github", env=env)
        if git("cat-file", "-e", "HEAD:.github", check=False).returncode == 0:
            git("read-tree", "--prefix=.github/", "HEAD:.github", env=env)
        oid = out("hash-object", "-w", "--stdin", data=f"{upstream}\n".encode())
        git("update-index", "--add", "--cacheinfo", f"100644,{oid},{BASE_FILE}", env=env)
        new_tree = out("write-tree", env=env)

    commit = out("commit-tree", new_tree, "-p", head, "-p", upstream,
                 "-m", f"Sync upstream {upstream[:12]}")
    git("reset", "--hard", "--quiet", commit)
    report(True, sorted(p for p in conflicted if not p.startswith(".github/")), upstream)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
