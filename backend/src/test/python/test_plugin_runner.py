"""실제 자식 프로세스로 공통 실행 계약의 성공·실패를 확인합니다."""
import json
import importlib.util
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

RUNNER = Path(__file__).resolve().parents[2] / "main/resources/python/plugin_runner.py"
SPEC = importlib.util.spec_from_file_location("plugin_runner", RUNNER)
plugin_runner = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(plugin_runner)


class PluginRunnerTest(unittest.TestCase):
    def test_result_is_replaced_atomically_and_temporary_file_is_removed_on_failure(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            result = root / "result.json"
            result.write_text('{"old": true}', encoding="utf-8")
            with patch.object(plugin_runner.os, "replace", side_effect=OSError("replace failed")):
                with self.assertRaises(OSError):
                    plugin_runner.write_result(result, {"outputs": {}})
            self.assertEqual(json.loads(result.read_text(encoding="utf-8")), {"old": True})
            self.assertEqual(list(root.iterdir()), [result])
            plugin_runner.write_result(result, {"outputs": {}})
            self.assertEqual(json.loads(result.read_text(encoding="utf-8")), {"outputs": {}})
            self.assertEqual(list(root.iterdir()), [result])

    def invoke(self, source, inputs=None, **execution_options):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "plugin.py").write_text(source, encoding="utf-8")
            (root / "outputs/files").mkdir(parents=True)
            request = {
                "contractVersion": "2", "parameters": {"angle": 90},
                "ports": {
                    "inputs": [{"name": "images", "required": True}, {"name": "labels", "required": False}],
                    "outputs": [{"name": "files", "required": True}, {"name": "report", "required": False}],
                },
                "inputs": inputs if inputs is not None else {"images": {"files": [{"path": "source.png"}]}},
                "outputs": {"files": "outputs/files", "report": "outputs/report"},
                **execution_options,
            }
            (root / "request.json").write_text(json.dumps(request), encoding="utf-8")
            process = subprocess.run([sys.executable, "-X", "utf8", str(RUNNER), "--entry", str(root / "plugin.py"),
                                      "--request", "request.json", "--result", "result.json"],
                                     cwd=root, capture_output=True, encoding="utf-8", timeout=5)
            result = json.loads((root / "result.json").read_text()) if (root / "result.json").exists() else None
            return process, result

    def test_maps_ports_and_parameters_and_serializes_valid_output(self):
        process, result = self.invoke('''from pathlib import Path

def run(inputs, parameters, work_directory):
    assert inputs == {'images': [{'path': 'source.png'}], 'labels': []}
    assert parameters == {'angle': 90}
    assert Path(work_directory).is_absolute()
    Path('outputs/files/result.txt').write_text('result')
    return {'files': [{'path': 'outputs/files/result.txt'}], 'report': []}
''')
        self.assertEqual(process.returncode, 0, process.stderr)
        self.assertEqual(result, {"outputs": {"files": [{"path": "outputs/files/result.txt"}], "report": []}})

    def test_binds_gpu_before_import(self):
        device_uuid = "GPU-a167a559-2481-49e6-aa78-65e6123522bf"
        process, _ = self.invoke('''import os
from pathlib import Path

print(os.environ["CUDA_VISIBLE_DEVICES"])

def run(inputs, parameters, work_directory):
    Path("outputs/files/result.txt").write_text("result")
    return {"files": [{"path": "outputs/files/result.txt"}], "report": []}
''', gpu={"deviceUuid": device_uuid})
        self.assertEqual(process.returncode, 0, process.stderr)
        self.assertEqual(process.stdout.splitlines(), [device_uuid])

    def test_applies_log_level_and_routes_import_logs_and_prints(self):
        plugin = '''import logging
import sys
from pathlib import Path

logger = logging.getLogger(__name__)
logger.debug("debug message")
logger.info("info message")
logger.warning("warning message")
logger.error("error message")
logger.critical("critical message")
print("stdout print")
print("stderr print", file=sys.stderr)

def run(inputs, parameters, work_directory):
    Path("outputs/files/result.txt").write_text("result")
    return {"files": [{"path": "outputs/files/result.txt"}], "report": []}
'''
        levels = ("DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL")
        for threshold_index, threshold in enumerate(levels):
            with self.subTest(threshold=threshold):
                process, _ = self.invoke(plugin, execution={"logging": {"level": threshold}})
                self.assertEqual(process.returncode, 0, process.stderr)
                lines = process.stdout.splitlines()
                self.assertEqual([line for line in lines if line.startswith("INFO:plugin_runner:")],
                                 ["INFO:plugin_runner:" + message for message in (
                                     "Loading plugin: plugin.py", "Starting plugin.run", "Validating plugin outputs",
                                     "Writing result.json", "Saved result.json")] if threshold_index <= 1 else [])
                self.assertEqual([line for line in lines if not line.startswith("INFO:plugin_runner:")], [
                    *(f"{level}:processor_plugin:{level.lower()} message" for level in levels[threshold_index:3]),
                    "stdout print",
                ])
                self.assertEqual(process.stderr.splitlines(), [
                    *(f"{level}:processor_plugin:{level.lower()} message" for level in levels[max(3, threshold_index):]),
                    "stderr print",
                ])

    def test_rejects_invalid_execution_options_before_import(self):
        cases = [
            ({"gpu": {"deviceUuid": "0,1"}}, "gpu.deviceUuid"),
            ({"execution": {"logging": {"level": "TRACE"}}}, "execution.logging.level"),
        ]
        for options, error in cases:
            with self.subTest(options=options):
                process, result = self.invoke("raise AssertionError('must not import')", **options)
                self.assertNotEqual(process.returncode, 0)
                self.assertIn(error, process.stderr)
                self.assertNotIn("must not import", process.stderr)
                self.assertIsNone(result)

    def test_rejects_missing_extra_null_wrong_type_and_empty_required_outputs(self):
        cases = [
            ("{'files': []}", "report"),
            ("{'files': [], 'report': [], 'unknown': []}", "unknown"),
            ("{'files': None, 'report': []}", "files"),
            ("{'files': {}, 'report': []}", "files"),
            ("{'files': [], 'report': []}", "files"),
            ("[]", "딕셔너리"),
            ("{'files': [{}], 'report': []}", "path"),
            ("{'files': [{'path': '../escape.txt'}], 'report': []}", "files"),
            ("{'files': [{'path': 'outputs/files/missing.txt'}], 'report': []}", "files"),
        ]
        for value, error in cases:
            with self.subTest(value=value):
                process, result = self.invoke(f"def run(inputs, parameters, work_directory):\n    return {value}\n")
                self.assertNotEqual(process.returncode, 0)
                self.assertIn(error, process.stderr)
                self.assertIsNone(result)

    def test_rejects_missing_required_input_before_import(self):
        process, result = self.invoke("raise AssertionError('must not import')", inputs={})
        self.assertNotEqual(process.returncode, 0)
        self.assertIn("images", process.stderr)
        self.assertNotIn("must not import", process.stderr)
        self.assertIsNone(result)

    def test_records_plugin_exception_without_result_json(self):
        process, result = self.invoke("def run(inputs, parameters, work_directory):\n    raise RuntimeError('rotation failed')\n")
        self.assertNotEqual(process.returncode, 0)
        self.assertIn("rotation failed", process.stderr)
        self.assertIsNone(result)


if __name__ == "__main__":
    unittest.main()
