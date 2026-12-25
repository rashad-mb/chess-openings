"""Runs a workflow from codemagic.yaml on Codemagic's Macs, waits for it and downloads one file from it.

usage: codemagic.py WORKFLOW FILE MINUTES [NAME=VALUE ...]

Exits with 1 if the build itself failed, and with 75 if Codemagic couldn't do it (no token, no minutes left, no free
machine), so that the caller can use another Mac.
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

API = "https://codemagic.io/api/v3"
UNAVAILABLE = 75
ENDED = {"finished", "failed", "canceled", "timeout", "skipped"}


class SameHostRedirects(urllib.request.HTTPRedirectHandler):
    """Files are served from another host, which must not get the token."""

    def redirect_request(self, req, *args):
        new = super().redirect_request(req, *args)
        if new and new.host != req.host:
            new.headers.pop("X-auth-token", None)
        return new


opener = urllib.request.build_opener(SameHostRedirects)


def call(url, body=None, method=None):
    request = urllib.request.Request(url, method=method, data=None if body is None else json.dumps(body).encode())
    request.add_header("x-auth-token", os.environ["CODEMAGIC_TOKEN"])
    request.add_header("Content-Type", "application/json")
    request.add_header("User-Agent", "chess-openings-ci")
    with opener.open(request, timeout=60) as response:
        return response.read()


def unavailable(why):
    print(f"::warning::Codemagic can't build this: {why}")
    sys.exit(UNAVAILABLE)


def reason(error):
    if isinstance(error, urllib.error.HTTPError):
        return f"HTTP {error.code} {error.read(500).decode(errors='replace')}"
    return str(error)


def app_id():
    apps = json.loads(call("https://api.codemagic.io/apps"))["applications"]
    found = [a for a in apps if "openings" in a.get("appName", "").lower()]
    if not found:
        unavailable("the repository isn't added there yet.")
    return found[0]["_id"]


def find_file(node, name):
    """The entry for a file, wherever the answer lists it."""
    if isinstance(node, dict):
        link = node.get("url") or node.get("download_url") or node.get("short_lived_download_url")
        if node.get("name") == name and link:
            return link
        node = list(node.values())
    if isinstance(node, list):
        return next(filter(None, (find_file(n, name) for n in node)), None)
    return None


def main():
    workflow, name, minutes = sys.argv[1], sys.argv[2], int(sys.argv[3])
    variables = dict(v.split("=", 1) for v in sys.argv[4:])
    if not os.environ.get("CODEMAGIC_TOKEN"):
        unavailable("the repository secret CODEMAGIC_TOKEN isn't set.")
    try:
        started = json.loads(call(f"{API}/apps/{app_id()}/builds", {
            "workflow_id": workflow,
            "branch": os.environ["GITHUB_REF_NAME"],
            "environment": {"variables": variables},
        }))
    except (OSError, KeyError, ValueError) as error:
        unavailable(reason(error))
    build = started["data"]["id"]
    print(f"Build {build} started", flush=True)

    deadline, status = time.time() + minutes * 60, None
    while status not in ENDED:
        if time.time() > deadline:
            try:
                call(f"{API}/builds/{build}/cancel", method="POST")
            except OSError as error:
                print(reason(error))
            unavailable(f"not done after {minutes} minutes (last status: {status}).")
        time.sleep(10)
        try:
            new = json.loads(call(f"{API}/builds/{build}"))["data"]["status"]
        except (OSError, ValueError) as error:  # also answers 404 for a moment after the start
            print(reason(error), flush=True)
            continue
        if new != status:
            print(time.strftime("%H:%M:%S"), new, flush=True)
        status = new

    if status in {"canceled", "skipped"}:
        unavailable(f"the build was {status}.")
    # This older address is the one whose file list is documented together with the download.
    link = find_file(json.loads(call(f"https://api.codemagic.io/builds/{build}")), name)
    if link:
        with open(name, "wb") as file:
            file.write(call(link))
        subprocess.run(["ls", "-l", name], check=True)
    if status != "finished" or not link:
        print(f"::error::Codemagic build {status}" + ("" if link else f", without {name}"))
        sys.exit(1)


main()
