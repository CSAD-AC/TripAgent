import json
import os
import shlex
import shutil
import subprocess
import tempfile
from pathlib import Path

from runner.sse_client import new_trace


def run_case(
    case,
    case_path,
    bundle_path,
    java_cmd=None,
    root=None,
    timeout_sec=120,
):
    if case.get("mode") != "graph":
        return failed_trace(case, "strict replay only supports graph mode")
    replay = case.get("replay") or {}
    if not replay.get("strict"):
        return failed_trace(case, "replay.strict must be true")

    root = Path(root or Path(__file__).resolve().parent.parent.parent).resolve()
    bundle_path = Path(bundle_path).resolve()
    try:
        command = _command_prefix(java_cmd, root)
    except (OSError, RuntimeError, ValueError, json.JSONDecodeError) as exc:
        return failed_trace(case, f"java replay command unavailable: {exc}")
    with tempfile.TemporaryDirectory(prefix="travelpal-replay-") as temp_dir:
        temp = Path(temp_dir)
        trace_path = temp / "trace.json"
        case_snapshot = temp / "case.json"
        case_snapshot.write_text(
            json.dumps(case, ensure_ascii=False, indent=2), encoding="utf-8"
        )
        try:
            completed = subprocess.run(
                command
                + [
                    "--case",
                    str(case_snapshot),
                    "--bundle",
                    str(bundle_path),
                    "--output",
                    str(trace_path),
                ],
                cwd=str(root),
                capture_output=True,
                text=True,
                errors="replace",
                timeout=timeout_sec,
                check=False,
            )
        except subprocess.TimeoutExpired:
            return failed_trace(case, f"strict replay timed out after {timeout_sec} seconds")
        except OSError as exc:
            return failed_trace(case, f"{type(exc).__name__}: {exc}")

        if completed.returncode != 0:
            detail = (completed.stderr or completed.stdout or "").strip()
            return failed_trace(
                case,
                f"strict replay exited {completed.returncode}: {detail[-1000:]}",
            )
        if not trace_path.is_file():
            return failed_trace(case, "strict replay did not produce trace.json")
        try:
            trace = json.loads(trace_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            return failed_trace(case, f"invalid replay trace: {exc}")
        if not isinstance(trace, dict):
            return failed_trace(case, "replay trace must be an object")
        trace.setdefault("caseId", case.get("id"))
        trace["strictReplay"] = True
        return trace


def _command_prefix(java_cmd, root):
    if java_cmd:
        if isinstance(java_cmd, (list, tuple)):
            return [str(part) for part in java_cmd]
        text = str(java_cmd).strip()
        if text.startswith("["):
            parsed = json.loads(text)
            if isinstance(parsed, list) and parsed:
                return [str(part) for part in parsed]
        return shlex.split(text, posix=(os.name != "nt"))

    classpath_file = root / "agent-core" / "target" / "replay-classpath.txt"
    if not classpath_file.is_file():
        maven = shutil.which("mvn.cmd") if os.name == "nt" else None
        maven = maven or shutil.which("mvn")
        if maven is None:
            raise RuntimeError("Maven executable not found on PATH")
        prepared = subprocess.run(
            [
                maven,
                "-o",
                "-q",
                "-pl",
                "agent-core",
                "test-compile",
                "dependency:build-classpath",
                "-Dmdep.outputFile=target/replay-classpath.txt",
                "-Dmdep.includeScope=test",
            ],
            cwd=str(root),
            capture_output=True,
            text=True,
            errors="replace",
            check=False,
        )
        if prepared.returncode != 0:
            raise RuntimeError(
                "failed to prepare Java replay classpath offline "
                "(see agent-eval/README.md for Maven setup): "
                + (prepared.stderr or prepared.stdout or "")[-1000:]
            )
    dependencies = classpath_file.read_text(encoding="utf-8").strip()
    classpath_parts = [
        str(root / "agent-core" / "target" / "test-classes"),
        str(root / "agent-core" / "target" / "classes"),
    ]
    if dependencies:
        classpath_parts.append(dependencies)
    return [
        "java",
        "-cp",
        os.pathsep.join(classpath_parts),
        "uno.zhuchen.workflow.run.GraphReplayCli",
    ]


def failed_trace(case, message):
    trace = new_trace(case.get("id", "unknown"))
    trace["exception"] = message
    trace["factWarnings"] = []
    trace["graph"] = {"reusedNodes": [], "rerunNodes": []}
    return trace
