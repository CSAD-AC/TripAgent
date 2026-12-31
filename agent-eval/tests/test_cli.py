import io
import json
import os
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

from runner.__main__ import main, select_cases
from runner.dataset import DatasetError, validate_case
from runner.replay import run_case as run_replay_case


class CliTest(unittest.TestCase):
    def test_case_filter_runs_before_limit(self):
        cases = [{"id": "first"}, {"id": "second"}, {"id": "target"}]

        selected = select_cases(cases, ["target"], 1)

        self.assertEqual([{"id": "target"}], selected)

    def test_limit_must_be_positive(self):
        with self.assertRaisesRegex(ValueError, "limit"):
            select_cases([{"id": "first"}], limit=0)

    def test_strict_replay_invokes_java_command_and_reads_trace(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            temp = Path(temp_dir)
            script = temp / "fake_replay.py"
            script.write_text(
                "import json, pathlib, sys\n"
                "args = sys.argv[1:]\n"
                "output = pathlib.Path(args[args.index('--output') + 1])\n"
                "trace = {'caseId': 'graph-replay-001', 'events': [], "
                "'toolCalls': [], 'finalAnswer': 'ok', "
                "'factWarnings': ['stale'], "
                "'graph': {'reusedNodes': ['route'], 'rerunNodes': ['budget']}, "
                "'nodeData': {}, 'nodeErrors': 0, 'graphIterations': 0}\n"
                "output.write_text(json.dumps(trace), encoding='utf-8')\n",
                encoding="utf-8",
            )
            case_path = temp / "case.json"
            bundle_path = temp / "bundle.json"
            case_path.write_text("{}", encoding="utf-8")
            bundle_path.write_text("{}", encoding="utf-8")
            case = {
                "id": "graph-replay-001",
                "mode": "graph",
                "input": {"message": "北京3天"},
                "expect": {"requiresTool": False, "answerNotContains": []},
                "replay": {
                    "sourceRunId": "run-1",
                    "fixtureBundle": "bundle.json",
                    "strict": True,
                },
            }

            trace = run_replay_case(
                case,
                case_path,
                bundle_path,
                java_cmd=[sys.executable, str(script)],
                root=temp,
            )

            self.assertTrue(trace["strictReplay"])
            self.assertEqual("ok", trace["finalAnswer"])
            self.assertEqual(["route"], trace["graph"]["reusedNodes"])

    def test_strict_dataset_case_requires_fixture_bundle(self):
        case = {
            "id": "graph-replay-002",
            "mode": "graph",
            "input": {"message": "北京3天"},
            "expect": {"requiresTool": False, "answerNotContains": []},
            "replay": {"sourceRunId": "run-1", "strict": True},
        }

        with self.assertRaisesRegex(DatasetError, "fixtureBundle"):
            validate_case(case, Path("case.json"), 1)

    def test_strict_replay_timeout_reports_deadline_without_dumping_command(self):
        command = ["java", "private-argument"]
        case = {"id": "graph-timeout", "mode": "graph", "replay": {"strict": True}}
        timeout = subprocess.TimeoutExpired(command, 3)

        with patch("runner.replay.subprocess.run", side_effect=timeout):
            trace = run_replay_case(
                case, Path("case.json"), Path("bundle.json"), java_cmd=command, timeout_sec=3
            )

        self.assertIn("timed out after 3 seconds", trace["exception"])
        self.assertNotIn("private-argument", trace["exception"])

    def test_replay_cli_bootstraps_maven_from_checkout_and_reads_relative_bundle(self):
        with tempfile.TemporaryDirectory(dir=Path.cwd(), prefix="replay workspace ") as temp_dir:
            checkout = Path(temp_dir)
            eval_root = checkout / "agent-eval"
            eval_root.mkdir()
            (checkout / "pom.xml").touch()
            target = checkout / "agent-core" / "target"
            target.mkdir(parents=True)
            bin_dir = checkout / "bin"
            bin_dir.mkdir()
            maven = bin_dir / ("mvn.cmd" if os.name == "nt" else "mvn")
            maven.touch()
            maven.chmod(0o755)
            bundle_path = eval_root / "bundle.json"
            bundle_path.write_text('{"fixture": true}', encoding="utf-8")
            case_path = eval_root / "case.json"
            case_path.write_text(json.dumps({
                "id": "graph-replay-cli",
                "mode": "graph",
                "input": {"message": "北京3天"},
                "expect": {"requiresTool": False, "answerNotContains": []},
                "replay": {"strict": True, "fixtureBundle": "bundle.json"},
            }), encoding="utf-8")
            out_dir = eval_root / "report"

            def run_external(command, *, cwd, **kwargs):
                self.assertEqual(checkout, Path(cwd), "Maven needs the reactor root")
                if "dependency:build-classpath" in command:
                    self.assertEqual(maven, Path(command[0]))
                    (target / "replay-classpath.txt").write_text("fixture.jar", encoding="utf-8")
                else:
                    self.assertIn("uno.zhuchen.workflow.run.GraphReplayCli", command)
                    self.assertIn(str(target / "test-classes"), command[2].split(os.pathsep))
                    supplied_bundle = Path(command[command.index("--bundle") + 1])
                    self.assertEqual(bundle_path, Path(cwd) / supplied_bundle)
                    trace_path = Path(command[command.index("--output") + 1])
                    trace_path.write_text('{"finalAnswer": "ok", "clarified": false}', encoding="utf-8")
                return subprocess.CompletedProcess(command, 0)

            with (
                patch.dict(os.environ, {"PATH": str(bin_dir)}),
                patch("runner.__main__.ROOT", eval_root),
                patch("runner.replay.subprocess.run", side_effect=run_external) as run,
                redirect_stdout(io.StringIO()),
                self.assertRaises(SystemExit) as error,
            ):
                main([
                    "replay",
                    "--case", str(case_path.relative_to(Path.cwd())),
                    "--bundle", str(bundle_path.relative_to(Path.cwd())),
                    "--out", str(out_dir),
                ])

            self.assertEqual(0, error.exception.code)
            self.assertEqual(2, run.call_count)
            trace = json.loads((out_dir / "runs.jsonl").read_text(encoding="utf-8"))
            self.assertTrue(trace["strictReplay"])
