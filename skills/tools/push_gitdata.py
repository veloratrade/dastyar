#!/usr/bin/env python3
"""Push local commits of /workspace/work/v2294/repo to veloratrade/dastyar branch $VELORA_BRANCH (default hark-2.30) via the git-data API.
Usage: push.py "<commit message>"
Diffs the local working tree (HEAD) against the local tag 'remote-base' (= the remote branch head we built on),
uploads changed files as blobs, creates one commit on top of the current remote head, moves the ref,
then tags local HEAD as the new remote-base. Auth is added on the wire (no token in env). NEVER merges.
"""
import base64, json, os, subprocess, sys, urllib.request

REPO = "veloratrade/dastyar"; BRANCH = os.environ.get("VELORA_BRANCH", "hark-2.30")
API = f"https://api.github.com/repos/{REPO}"
ROOT = os.environ.get("VELORA_REPO", "/workspace/work/v2294/repo")


def call(method, path, body=None):
    req = urllib.request.Request(API + path, method=method, data=json.dumps(body).encode() if body is not None else None,
                                 headers={"Accept": "application/vnd.github+json", "Content-Type": "application/json", "User-Agent": "hark"})
    with urllib.request.urlopen(req, timeout=120) as r:
        return json.loads(r.read() or b"{}")


def git(*a):
    return subprocess.check_output(["git", "-C", ROOT, *a]).decode()


def main():
    msg = sys.argv[1]
    remote = call("GET", f"/git/ref/heads/{BRANCH}")["object"]["sha"]
    base_tree = call("GET", f"/git/commits/{remote}")["tree"]["sha"]
    known = git("rev-parse", "remote-base").strip()
    expect = git("config", "--get", "velora.remotesha").strip() if subprocess.call(["git", "-C", ROOT, "config", "--get", "velora.remotesha"], stdout=subprocess.DEVNULL) == 0 else ""
    if expect and expect != remote:
        print(f"WARNING: remote moved ({expect[:7]} → {remote[:7]}); pushing on top of the remote head anyway")
    changes = [l.split("\t") for l in git("diff", "--name-status", "--no-renames", known, "HEAD").splitlines() if l.strip()]
    tree = []
    for c in changes:
        st, path = c[0], c[-1]
        if st.startswith("D"):
            tree.append({"path": path, "mode": "100644", "type": "blob", "sha": None})
            continue
        full = os.path.join(ROOT, path)
        data = open(full, "rb").read()
        mode = (git("ls-files", "-s", "--", path).split() or ["100644"])[0]
        blob = call("POST", "/git/blobs", {"content": base64.b64encode(data).decode(), "encoding": "base64"})
        tree.append({"path": path, "mode": mode, "type": "blob", "sha": blob["sha"]})
    if not tree:
        print("nothing to push"); return
    t = call("POST", "/git/trees", {"base_tree": base_tree, "tree": tree})
    cm = call("POST", "/git/commits", {"message": msg, "tree": t["sha"], "parents": [remote],
                                       "author": {"name": "Hark (Velora agent)", "email": "hark-agent@users.noreply.github.com"}})
    call("PATCH", f"/git/refs/heads/{BRANCH}", {"sha": cm["sha"], "force": False})
    git("tag", "-f", "remote-base", "HEAD")
    subprocess.call(["git", "-C", ROOT, "config", "velora.remotesha", cm["sha"]])
    print(f"pushed {len(tree)} files → {cm['sha']}")


if __name__ == "__main__":
    main()
