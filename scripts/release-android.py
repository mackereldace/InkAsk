#!/usr/bin/env python3
"""Publish a signed InkAsk Android release to the repository for this edition."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
from tempfile import TemporaryDirectory
from urllib.parse import quote, urlencode, urlsplit
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent.parent
GRADLE = "android/app/build.gradle"
DEX_MARKERS = (b"Lapp/inkask/tablet/ReaderSplitKt;", b"Lapp/inkask/tablet/ReaderPane;")


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def git(*args):
    return subprocess.check_output(["git", "-C", str(ROOT), *args], text=True).strip()


def sha256(path):
    with path.open("rb") as source:
        digest = hashlib.sha256()
        for block in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(block)
        return digest.hexdigest()


def version_at(commit):
    gradle = git("show", f"{commit}:{GRADLE}")
    version = re.search(r"\bversionName\s*=\s*'([\d.]+(?:-pri)?)'", gradle)
    code = re.search(r"\bversionCode\s*=\s*(\d+)", gradle)
    require(version and code, "The source commit does not contain a release version.")
    return version[1], int(code[1])


def check_source(release, commit):
    version, code = version_at(commit)
    require(version.endswith("-pri") == release["private"], "Version belongs to the other edition.")
    tracked = git("ls-tree", "-r", "--name-only", commit).splitlines()
    has_split = any(path.endswith("/ReaderSplit.kt") for path in tracked)
    require(has_split == release["private"], "Source contains the wrong split-reader implementation.")
    for package in ("package.json", "package-lock.json"):
        require(json.loads(git("show", f"{commit}:{package}"))["version"] == version, f"{package} version differs.")
    return version, code


def android_tools():
    sdk = (os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
           or str(Path.home() / "Library/Android/sdk"))
    directory = Path(sdk) / "build-tools" / "36.0.0"
    for name in ("aapt2", "apksigner", "zipalign"):
        require((directory / name).is_file(), f"Missing {name} in Android SDK build-tools 36.0.0.")
    return directory


def verify_apk(path, version, code, release, sdk):
    require(path.is_file(), f"APK does not exist: {path}")
    badge = subprocess.check_output([sdk / "aapt2", "dump", "badging", path], text=True)
    require("name='app.inkask.tablet'" in badge and f"versionCode='{code}'" in badge
            and f"versionName='{version}'" in badge and "application-debuggable" not in badge,
            "APK metadata does not match the source version or the APK is debuggable.")
    signer = subprocess.check_output([sdk / "apksigner", "verify", "--print-certs", path], text=True)
    fingerprints = re.findall(r"certificate SHA-256 digest: ([0-9a-f]+)", signer, re.IGNORECASE)
    require([fingerprint.lower() for fingerprint in fingerprints] == [release["signerSha256"]],
            "APK signer differs from the installed InkAsk release signer.")
    with ZipFile(path) as apk:
        has_split = False
        for name in apk.namelist():
            if re.fullmatch(r"classes\d*\.dex", name):
                dex = apk.read(name)
                if any(marker in dex for marker in DEX_MARKERS):
                    has_split = True
                    break
    require(has_split == release["private"], "APK contains the wrong split-reader implementation.")
    return sha256(path)


def build_apk(path, sdk):
    subprocess.run(["npm", "test"], cwd=ROOT, check=True)
    subprocess.run([
        str(ROOT / "android/gradlew"), "-p", "android", "--no-daemon", "--max-workers=2",
        "-Pkotlin.compiler.execution.strategy=in-process", "testDebugUnitTest", "assembleRelease",
    ], cwd=ROOT, check=True)
    require(not git("status", "--porcelain"), "The build changed tracked source files.")
    keystore = Path(os.environ.get("INKASK_KEYSTORE", Path.home() / ".android/debug.keystore"))
    require(keystore.is_file(), "Set INKASK_KEYSTORE to the local InkAsk signing keystore.")
    env = os.environ.copy()
    if "INKASK_KEYSTORE" not in env:
        env.setdefault("INKASK_STORE_PASSWORD", "android")
        env.setdefault("INKASK_KEY_PASSWORD", "android")
    require(env.get("INKASK_STORE_PASSWORD") and env.get("INKASK_KEY_PASSWORD"),
            "Set the signing passwords in local environment variables.")
    raw = ROOT / "android/app/build/outputs/apk/release/app-release-unsigned.apk"
    aligned = path.with_name("aligned.apk")
    subprocess.run([sdk / "zipalign", "-P", "16", "-f", "4", raw, aligned], check=True)
    subprocess.run([sdk / "apksigner", "sign", "--ks", keystore,
                    "--ks-key-alias", env.get("INKASK_KEY_ALIAS", "androiddebugkey"),
                    "--ks-pass", "env:INKASK_STORE_PASSWORD", "--key-pass", "env:INKASK_KEY_PASSWORD",
                    "--v4-signing-enabled", "false", "--out", path, aligned], env=env, check=True)


class GitHub:
    def __init__(self, repo):
        self.base = f"https://api.github.com/repos/{repo}"
        self.token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
        if not self.token:
            result = subprocess.run(
                ["git", "credential", "fill"], cwd=ROOT, text=True, capture_output=True, timeout=12,
                input=f"protocol=https\nhost=github.com\npath={repo}.git\n\n",
                env=dict(os.environ, GIT_TERMINAL_PROMPT="0", GCM_INTERACTIVE="Never"),
            )
            fields = dict(line.split("=", 1) for line in result.stdout.splitlines() if "=" in line)
            self.token = fields.get("password")
        require(self.token and "\n" not in self.token and "\r" not in self.token, "GitHub credentials are unavailable.")

    def request(self, method, endpoint, *, payload=None, upload=None, download=None):
        url = self.base + endpoint if endpoint.startswith("/") else endpoint
        origin = urlsplit(url)
        require(origin.scheme == "https" and origin.netloc in {"api.github.com", "uploads.github.com"},
                "Unexpected GitHub endpoint.")
        headers = [
            f"Authorization: Bearer {self.token}", "Cache-Control: no-cache",
            "X-GitHub-Api-Version: 2022-11-28",
            "Accept: " + ("application/octet-stream" if download else "application/vnd.github+json"),
        ]
        # A signed APK can take longer than five minutes on a home uplink.
        # Keep metadata calls short and never replay a partially sent POST.
        timeout = 1200 if upload else (420 if download else 180)
        args = ["curl", "-q", "--proto", "=https", "--proto-redir", "=https", "-sS",
                "--connect-timeout", "15", "--max-time", str(timeout), "-H", "@-", "-X", method,
                "-w", "\n%{http_code}"]
        if method == "GET":
            args += ["--retry", "3", "--retry-delay", "2"]
        with TemporaryDirectory(prefix="inkask-api-") as temp:
            if payload is not None:
                body = Path(temp) / "request.json"
                body.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
                headers.append("Content-Type: application/json")
                args += ["--data-binary", "@" + str(body)]
            if upload is not None:
                headers.append("Content-Type: application/vnd.android.package-archive")
                # Keep the POST method above, but stream the file rather than
                # buffering the entire APK into curl's request data.
                args += ["--http1.1", "--upload-file", str(upload)]
            if download is not None:
                args += ["--location", "--max-redirs", "3", "--output", str(download)]
            result = subprocess.run(args + [url], input="\n".join(headers) + "\n", text=True,
                                    capture_output=True, timeout=timeout + 60 if upload else 550)
        require(result.returncode == 0, f"GitHub transport failed ({result.returncode}).")
        response, code = result.stdout.rsplit("\n", 1)
        if download is not None:
            require(code == "200", f"APK download returned HTTP {code}.")
            return None
        if code == "404" and method in ("GET", "DELETE"):
            return None
        message = json.loads(response) if response else None
        if code not in ("200", "201", "204"):
            details = message.get("message", "") if isinstance(message, dict) else ""
            raise RuntimeError(f"GitHub HTTP {code}: {details}")
        return message

    def verify_repo(self, config):
        info = self.request("GET", self.base)
        require(info and info["full_name"].lower() == config["repository"].lower()
                and info["private"] == config["private"] and info["default_branch"] == "main"
                and info.get("permissions", {}).get("push") and not info["archived"],
                "GitHub repository identity, visibility, or access differs from the release configuration.")

    def check_tag(self, tag, commit, exists=False):
        ref = self.request("GET", f"/git/ref/tags/{quote(tag)}")
        if not ref:
            require(not exists, f"Missing GitHub tag {tag}.")
            return False
        target = ref["object"]
        if target["type"] == "tag":
            target = self.request("GET", f"/git/tags/{target['sha']}")["object"]
        require(target["type"] == "commit" and target["sha"] == commit,
                f"Existing tag {tag} points to a different commit.")
        return True

    def release_by_tag(self, tag):
        return self.request("GET", f"/releases/tags/{quote(tag)}")

    def publish(self, repo, version, commit, apk, apk_name, digest, notes, latest):
        tag = f"v{version}"
        self.check_tag(tag, commit)
        release = self.release_by_tag(tag)
        if not release:
            drafts = self.request("GET", "/releases?per_page=100") or []
            release = next((row for row in drafts if row["tag_name"] == tag), None)
        if not release:
            body = f"{notes}\n\n源码提交 `{commit}`\n\nAPK SHA-256 `{digest}`"
            release = self.request("POST", "/releases", payload={
                "tag_name": tag, "target_commitish": commit, "name": f"InkAsk Android {version}",
                "body": body, "draft": True, "prerelease": False,
            })
            print(f"{repo} {tag} draft created.", flush=True)
        if release["draft"]:
            require(release["target_commitish"] == commit, f"Draft {tag} points to a different commit.")
        asset = next((row for row in release["assets"] if row["name"] == apk_name), None)
        if asset and release["draft"] and asset["state"] == "starter":
            self.request("DELETE", f"/releases/assets/{asset['id']}")
            asset = None
        if not asset:
            url = release["upload_url"].split("{", 1)[0]
            require(url == f"https://uploads.github.com/repos/{repo}/releases/{release['id']}/assets",
                    "Unexpected release upload endpoint.")
            print(f"{repo} {tag} uploading {apk_name} ({apk.stat().st_size} bytes).", flush=True)
            asset = self.request("POST", url + "?" + urlencode({"name": apk_name}), upload=apk)
        require(asset["state"] == "uploaded" and asset["size"] == apk.stat().st_size,
                f"APK size or upload state differs for {tag}.")
        if asset.get("digest"):
            require(asset["digest"] == f"sha256:{digest}", f"Existing release asset differs for {tag}.")
        with TemporaryDirectory(prefix="inkask-apk-download-") as temp:
            print(f"{repo} {tag} downloading APK for SHA-256 verification.", flush=True)
            downloaded = Path(temp) / apk_name
            self.request("GET", f"/releases/assets/{asset['id']}", download=downloaded)
            require(sha256(downloaded) == digest, f"Downloaded APK differs for {tag}.")

        if release["draft"] or latest:
            release = self.request("PATCH", f"/releases/{release['id']}", payload={
                "draft": False, "make_latest": "true" if latest else "false",
            })
        approved = self.release_by_tag(tag)
        require(approved and approved["id"] == release["id"] and not approved["draft"]
                and not approved["prerelease"] and approved["published_at"], f"Release {tag} is incomplete.")
        published = next((row for row in approved["assets"] if row["id"] == asset["id"]), None)
        require(published and published["browser_download_url"].endswith(f"/releases/download/{tag}/{apk_name}"),
                f"Published APK link is missing for {tag}.")
        self.check_tag(tag, commit, exists=True)
        if latest:
            require(self.request("GET", "/releases/latest")["id"] == release["id"], f"Latest release is not {tag}.")
        print(json.dumps({"repository": repo, "version": version, "release": approved["html_url"],
                          "apk": published["browser_download_url"], "sha256": digest}, ensure_ascii=False), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--commit", help="Publish an archived version from a specific source commit on main.")
    parser.add_argument("--apk", type=Path, help="Use an existing signed APK for a backfill.")
    parser.add_argument("--notes-file", type=Path, help="Use this file as the release notes.")
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--verify-only", action="store_true", help="Validate the APK and source locally.")
    modes.add_argument("--verify-source", action="store_true", help="Check the source edition before pushing.")
    parser.add_argument("--output-dir", type=Path, help="Keep a copy of the signed APK in this directory.")
    args = parser.parse_args()
    config = json.loads((ROOT / "scripts/android-release.json").read_text(encoding="utf-8"))
    repo = config["repository"]
    origin = f"https://github.com/{repo}.git"
    require(git("remote", "get-url", "origin") == origin
            and git("remote", "get-url", "--push", "origin") == origin, "Git origin differs from the release configuration.")
    head = git("rev-parse", "HEAD")
    commit = git("rev-parse", "--verify", (args.commit or "HEAD") + "^{commit}")
    require(not args.commit or args.apk or args.verify_source, "A historical release requires its signed APK.")
    require(not args.verify_only or args.apk, "Verification requires an existing APK.")
    if not args.apk and not args.verify_source:
        require(not git("status", "--porcelain") and git("branch", "--show-current") == "main",
                "Start a new release from a clean main branch.")
    require(subprocess.run(["git", "-C", str(ROOT), "merge-base", "--is-ancestor", commit, head]).returncode == 0,
            "Release source is outside the main branch history.")
    version, code = check_source(config, commit)
    if args.verify_source:
        print(f"{repo} v{version} source verified at {commit}")
        return
    apk_name = f"InkAsk-{version}-release.apk"
    sdk = android_tools()
    latest = args.commit is None
    if not args.verify_only:
        remote = git("ls-remote", "origin", "refs/heads/main").split()
        require(remote and remote[0] == head, "Push the current main branch before releasing.")
        github = GitHub(repo)
        github.verify_repo(config)
    notes = args.notes_file.read_text(encoding="utf-8").strip() if args.notes_file else git("log", "-1", "--format=%s", commit)
    with TemporaryDirectory(prefix="inkask-signed-release-") as temp:
        path = args.apk.resolve() if args.apk else Path(temp) / apk_name
        if not args.apk:
            build_apk(path, sdk)
        digest = verify_apk(path, version, code, config, sdk)
        if args.output_dir:
            directory = args.output_dir.resolve()
            directory.mkdir(parents=True, exist_ok=True)
            destination = directory / apk_name
            if path != destination:
                require(not destination.exists() or sha256(destination) == digest,
                        f"Output directory already contains a different {apk_name}.")
                if not destination.exists():
                    shutil.copy2(path, destination)
        if args.verify_only:
            print(f"{repo} v{version} {commit} {digest}")
        else:
            github.publish(repo, version, commit, path, apk_name, digest, notes, latest)


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, subprocess.SubprocessError, ValueError) as error:
        raise SystemExit(f"Release failed: {error}")
