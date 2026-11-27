#!/usr/bin/env python3
"""Rebuild Android APKs and refuse completion with stale or missing artifacts.

Uses only the Python standard library. Install a copy in ~/.codex/scripts for
the global UserPromptSubmit/Stop hooks; it also works directly in any checkout.
"""
from __future__ import annotations

import argparse
import fcntl
import fnmatch
import hashlib
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time
import zipfile


CONFIG = "scripts/android-build.json"
STATE_DIR = ".gradle/codex-apk"
EXCLUDED = {".git", ".gradle", ".kotlin", ".idea", ".serena", ".codex",
            ".impeccable", "__pycache__", "build", "node_modules", "output"}
CONTINUATION = "Android APK completion check:"
STATE_VERSION = 2


def write_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.with_name(path.name + "." + str(os.getpid()) + ".tmp")
    temp.write_text(json.dumps(value, indent=2) + "\n")
    temp.replace(path)


def read_json(path, default=None):
    if not path.exists():
        return default
    return json.loads(path.read_text())


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def project_at(cwd):
    current = Path(cwd).resolve()
    for candidate in (current, *current.parents):
        if (candidate / "gradlew").is_file():
            if candidate.name == "android" and not (candidate / ".git").exists():
                repository = subprocess.run(["git", "rev-parse", "--show-toplevel"],
                                            cwd=candidate, capture_output=True, text=True)
                if repository.returncode == 0 and Path(repository.stdout.strip()).resolve() != candidate:
                    return candidate.parent
            return candidate
        if (candidate / "android/gradlew").is_file():
            return candidate
    return None


def gradle_directory(root):
    return root if (root / "gradlew").is_file() else root / "android"


def source_files(root):
    """Include tracked and new sources, plus ignored local Gradle configuration."""
    result = subprocess.run(["git", "ls-files", "--cached", "--others",
                             "--exclude-standard", "-z"], cwd=root,
                            capture_output=True)
    if result.returncode == 0:
        names = set(os.fsdecode(result.stdout).split("\0")) - {""}
    else:
        names = set()
        for parent, dirs, files in os.walk(root):
            dirs[:] = [d for d in dirs if d not in EXCLUDED]
            names.update(str((Path(parent) / f).relative_to(root)) for f in files)
    names.update(p for p in ("local.properties", "gradle.properties",
                            "android/local.properties", "android/gradle.properties", CONFIG)
                 if (root / p).is_file())
    return sorted(p for p in names if not set(Path(p).parts) & EXCLUDED
                  and not p.endswith((".apk", ".pyc", ".DS_Store")))


def fingerprint(root):
    digest = hashlib.sha256()
    for name in android_source_files(root):
        path = root / name
        value = sha256(path) if path.is_file() else "missing"
        digest.update(os.fsencode(name) + b"\0" + value.encode() + b"\0")
    return digest.hexdigest()


def android_source_files(root):
    """Fingerprint Android inputs rather than every app in a monorepo."""
    config = read_json(root / CONFIG, {})
    patterns = config.get("source_globs")
    excludes = config.get("exclude_globs", [])
    if not isinstance(excludes, list) or not all(isinstance(p, str) for p in excludes):
        raise ValueError("exclude_globs must be a list of patterns")
    if patterns is not None and (not isinstance(patterns, list) or not patterns
            or not all(isinstance(p, str) and p for p in patterns)):
        raise ValueError("source_globs must be a nonempty list of Android input patterns")
    for name in source_files(root):
        parts = Path(name).parts
        if (name.endswith((".md", "_test.go"))
                or set(parts) & {"test", "tests", "androidTest", "testFixtures", "docs"}
                or any(fnmatch.fnmatchcase(name, pattern) for pattern in excludes)):
            continue
        if name == CONFIG:
            yield name
        elif patterns is not None:
            if any(fnmatch.fnmatchcase(name, pattern) for pattern in patterns):
                yield name
        else:
            # Explicit builds without a configured scope retain conservative
            # verification. The automatic hook never uses this fallback.
            yield name


def is_android(root):
    return (root / CONFIG).is_file() or any(
        p.endswith("AndroidManifest.xml") for p in source_files(root))


def config_at(root):
    config = read_json(root / CONFIG, {})
    config.setdefault("tasks", ["assembleDebug", "assembleRelease"])
    config.setdefault("clean_tasks", ["clean"])
    config.setdefault("gradle_args", [])
    config.setdefault("required_variants", {})
    return config


def apk_record(root, path, module, variant):
    path = path.resolve()
    path.relative_to(root)
    if path.suffix != ".apk" or not path.is_file():
        raise ValueError(f"Missing APK: {path}")
    with zipfile.ZipFile(path) as archive:
        if "AndroidManifest.xml" not in archive.namelist():
            raise ValueError(f"Not an Android APK: {path}")
    return {"path": str(path.relative_to(root)), "module": module,
            "variant": variant, "size": path.stat().st_size, "sha256": sha256(path)}


def collect_apks(root, config, started):
    artifacts = []
    variants = {}
    for parent, dirs, files in os.walk(root):
        dirs[:] = [d for d in dirs if d not in EXCLUDED - {"build"}]
        path = Path(parent)
        if "output-metadata.json" not in files or "/build/outputs/apk/" not in str(path) + "/":
            continue
        metadata_path = path / "output-metadata.json"
        metadata = read_json(metadata_path)
        variant = metadata.get("variantName", "")
        if not variant.endswith(("Debug", "Release", "debug", "release")):
            continue
        if metadata_path.stat().st_mtime < started - 1:
            raise ValueError(f"Stale APK metadata: {metadata_path}")
        module = str(path.relative_to(root)).split("/build/outputs/apk")[0]
        elements = metadata.get("elements", [])
        if not elements:
            raise ValueError(f"No APKs for {module}:{variant}")
        variants.setdefault(module, set()).add(variant)
        for element in elements:
            apk = path / element["outputFile"]
            if apk.exists() and apk.stat().st_mtime < started - 1:
                raise ValueError(f"Stale APK: {apk}")
            artifacts.append(apk_record(root, apk, module, variant))
    check_variants(variants, config)
    return sorted(artifacts, key=lambda item: item["path"])


def check_variants(variants, config):
    if not variants:
        raise ValueError("No debug or release APKs were produced")
    for module, names in variants.items():
        debug = {re.sub(r"[Dd]ebug$", "", n) for n in names if n.lower().endswith("debug")}
        release = {re.sub(r"[Rr]elease$", "", n) for n in names if n.lower().endswith("release")}
        if not debug or debug != release:
            raise ValueError(f"Debug/release variants do not match for {module}: {sorted(names)}")
    for module, required in config["required_variants"].items():
        missing = set(required) - variants.get(module, set())
        if missing:
            raise ValueError(f"Missing required APK variants for {module}: {sorted(missing)}")


def verify(root, required_after=0):
    receipt = read_json(root / STATE_DIR / "receipt.json", {})
    if receipt.get("status") != "success":
        raise ValueError("No successful debug AND release build receipt")
    if receipt.get("project") != str(root):
        raise ValueError("Build receipt belongs to another checkout")
    if receipt.get("started", 0) < required_after:
        raise ValueError("The build predates the rebuild request")
    if receipt.get("source_sha256") != fingerprint(root):
        raise ValueError("Sources changed after the recorded build; rebuild both APK types")
    variants = {}
    for item in receipt.get("apks", []):
        path = root / item["path"]
        if not path.is_file() or path.suffix != ".apk":
            raise ValueError(f"Missing APK: {path}")
        if path.stat().st_size != item["size"] or sha256(path) != item["sha256"]:
            raise ValueError(f"APK changed after the build: {path}")
        variants.setdefault(item["module"], set()).add(item["variant"])
    check_variants(variants, config_at(root))
    return receipt


def build(root, extra_args):
    state = root / STATE_DIR
    state.mkdir(parents=True, exist_ok=True)
    with (state / "build.lock").open("w") as lock:
        # Two Codex tasks must not clean/rebuild the same checkout concurrently.
        fcntl.flock(lock, fcntl.LOCK_EX)
        config = config_at(root)
        started = time.time()
        log = state / (time.strftime("build-%Y%m%d-%H%M%S") + ".log")
        receipt = {"status": "running", "project": str(root), "started": started,
                   "source_sha256": fingerprint(root), "log": str(log),
                   "tasks": [*config["clean_tasks"], *config["tasks"]],
                   "rerun_tasks": True, "build_cache": False}
        receipt_path = state / "receipt.json"
        write_json(receipt_path, receipt)
        gradle_root = gradle_directory(root)
        command = [str(gradle_root / "gradlew"), *config["clean_tasks"], *config["tasks"],
                   "--continue", "--rerun-tasks", "--no-build-cache", "--console=plain",
                   *config["gradle_args"]]
        for key, value in config.get("gradle_properties_files", {}).items():
            command.append(f"-P{key}={Path(value).expanduser()}")
        command.extend(extra_args)
        print(f"Rebuilding debug and release APKs. Log: {log}", flush=True)
        try:
            # Keep Gradle output in a durable log; credentials are never read here.
            with log.open("w") as stream:
                result = subprocess.run(command, cwd=gradle_root, stdout=stream, stderr=subprocess.STDOUT)
            receipt["gradle_exit_code"] = result.returncode
            if result.returncode:
                raise ValueError(f"Gradle exited with code {result.returncode}; inspect {log}")
            receipt["apks"] = collect_apks(root, config, started)
            if fingerprint(root) != receipt["source_sha256"]:
                raise ValueError("Sources changed during the build; rebuild after edits finish")
            receipt.update(status="success", finished=time.time())
            write_json(receipt_path, receipt)
            verify(root)
        except (OSError, ValueError, zipfile.BadZipFile, KeyboardInterrupt) as error:
            receipt.update(status="failed", finished=time.time(), error=str(error))
            write_json(receipt_path, receipt)
            with log.open("a") as stream:
                stream.write(f"\nAndroid build blocked: {error}\n")
            print(f"Android build blocked: {error}", file=sys.stderr)
            return 1
        print_receipt(root, receipt)
        return 0


def print_receipt(root, receipt):
    print(f"Verified {len(receipt['apks'])} APKs against the final source fingerprint.")
    for item in receipt["apks"]:
        print(f"{item['variant']}: {root / item['path']}")
    print(f"Receipt: {root / STATE_DIR / 'receipt.json'}")


def is_planning_turn(payload):
    if payload.get("permission_mode") == "plan":
        return True
    # Codex can report permission_mode=default for Plan collaboration mode:
    # permission_mode is derived from the approval policy, not collaboration.
    # Read only metadata for this exact turn, never prose or prior turns. The
    # transcript is a compatibility fallback; unknown formats do not disable
    # enforcement, and the retry guard below still bounds failures.
    turn_id = payload.get("turn_id")
    transcript = payload.get("transcript_path")
    if not turn_id or not transcript:
        return False
    mode = None
    try:
        with Path(transcript).open() as stream:
            for line in stream:
                try:
                    record = json.loads(line)
                except ValueError:
                    continue
                if not isinstance(record, dict):
                    continue
                data = record.get("payload")
                if not isinstance(data, dict) or data.get("turn_id") != turn_id:
                    continue
                if record.get("type") == "turn_context":
                    collaboration = data.get("collaboration_mode")
                    if isinstance(collaboration, dict):
                        mode = collaboration.get("mode")
                elif record.get("type") == "event_msg" and data.get("type") == "task_started":
                    mode = data.get("collaboration_mode_kind")
    except (OSError, ValueError):
        return False
    return mode == "plan"


def hook(payload, state_home=None):
    # Planning cannot change application inputs. Another task's writes to the
    # shared checkout must not turn a planning conversation into a build loop.
    if is_planning_turn(payload):
        return {}
    root = project_at(payload.get("cwd", os.getcwd()))
    if root is None or not is_android(root):
        return {}
    # Automatic enforcement requires an explicit dependency scope. Guessing at
    # Gradle's module graph can include unrelated apps or omit shared modules.
    if not read_json(root / CONFIG, {}).get("source_globs"):
        return {}
    event = payload.get("hook_event_name")
    if event not in ("UserPromptSubmit", "Stop"):
        return {}
    state_home = state_home or Path.home() / ".codex/android-build-state"
    identity = str(root) + "\0" + payload.get("session_id", "default")
    state_path = state_home / (hashlib.sha256(identity.encode()).hexdigest() + ".json")
    current = fingerprint(root)
    prompt = payload.get("prompt", "")
    continuation = bool(re.match(r"\s*<hook_prompt(?:\s[^>]*)?>", prompt)) and CONTINUATION in prompt
    if event == "UserPromptSubmit" and not continuation:
        # A new user turn owns only changes made after it starts. Old dirty
        # files and other tasks must not latch this session indefinitely.
        write_json(state_path, {"version": STATE_VERSION, "baseline": current, "required_after": 0,
                               "observed_at": time.time()})
        return {}
    state = read_json(state_path, {"version": STATE_VERSION, "baseline": current, "required_after": 0,
                                   "observed_at": time.time()})
    if state.get("version") != STATE_VERSION:
        # Fingerprints from earlier scope rules are not comparable. Establish
        # a new baseline instead of mistaking a gate upgrade for an app edit.
        write_json(state_path, {"version": STATE_VERSION, "baseline": current,
                               "required_after": 0, "observed_at": time.time()})
        return {}
    # Only changed Android inputs arm the automatic completion gate. Prompt
    # text (including injected instructions and our own continuation) is not
    # evidence of an app edit. Clear legacy keyword-triggered requirements
    # when the source fingerprint still matches the session baseline.
    changed = state["baseline"] != current
    if not changed:
        state["required_after"] = 0
    else:
        state.pop("suppressed", None)
        if not state["required_after"]:
            state["required_after"] = state["observed_at"]
    if event == "Stop" and not changed:
        write_json(state_path, state)
        return {}
    command = f"python3 {shlex.quote(str(Path(__file__).resolve()))} build --project {shlex.quote(str(root))}"
    if event == "UserPromptSubmit":
        write_json(state_path, state)
        return {}
    if not state["required_after"]:
        return {}
    try:
        verify(root, state["required_after"])
    except (OSError, ValueError, KeyError) as error:
        receipt = read_json(root / STATE_DIR / "receipt.json", {})
        message = payload.get("last_assistant_message") or ""
        # A real failed attempt can finish only with an explicit, inspectable blocker.
        if (receipt.get("status") == "failed"
                and receipt.get("source_sha256") == current
                and receipt.get("started", 0) >= state["required_after"]
                and "Android build blocked:" in message
                and receipt.get("log") and receipt["log"] in message
                and Path(receipt["log"]).is_file()):
            return {}
        reason = (f"{CONTINUATION} {error}. Run {command} "
                "after all edits finish, then verify and provide existing debug and release APK paths. "
                "If a real build attempt fails and cannot be fixed, explicitly report "
                "'Android build blocked:' and include its absolute log path.")
        # A Stop block starts another model turn; it is not a terminal failure.
        # Never keep generating identical work indefinitely. Keep the pending
        # requirement and invalid receipt intact, but surface a terminal warning
        # after one continuation. A fresh user task gets its own baseline above.
        already_continued = payload.get("stop_hook_active", False) or state.get("continuation_requested", False)
        state["continuation_requested"] = True
        write_json(state_path, state)
        if already_continued:
            warning = f"{CONTINUATION} Verification is still unresolved: {error}. Automatic retries stopped; no build success is recorded."
            return {"continue": False, "stopReason": warning, "systemMessage": warning}
        return {"decision": "block", "reason": reason}
    write_json(state_path, {"version": STATE_VERSION, "baseline": current, "required_after": 0, "observed_at": time.time()})
    return {}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("build", "verify", "hook"))
    parser.add_argument("--project", type=Path, default=Path.cwd())
    parser.add_argument("--scoped", action="store_true", help="use the reviewed application-scoped hook configuration")
    args, extra = parser.parse_known_args()
    if args.action == "hook":
        try:
            print(json.dumps(hook(json.load(sys.stdin))))
            return 0
        except (OSError, ValueError, KeyError) as error:
            # Surface broken enforcement; never silently accept an invalid receipt.
            print(f"Android APK completion check failed: {error}", file=sys.stderr)
            return 2
    root = project_at(args.project)
    if root is None or not is_android(root):
        parser.error("No Android Gradle project found")
    if args.action == "build":
        return build(root, extra[1:] if extra[:1] == ["--"] else extra)
    try:
        print_receipt(root, verify(root))
        return 0
    except (OSError, ValueError, KeyError) as error:
        print(f"Android APK verification failed: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
