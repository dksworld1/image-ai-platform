"""실제 Runner와 하위 프로세스로 시작권, 스트림 보존과 종료 증거를 검증한다."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import uuid

PYTHON = Path(__file__).resolve().parents[2] / "main/resources/python"
SUPERVISOR = PYTHON / "plugin_supervisor.py"


class SupervisorTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.group = str(uuid.uuid4())
        self.plugin = self.root / "plugin.py"
        self.plugin.write_text("def run(inputs, parameters, work_directory):\n    print('done')\n    return {}\n",
                               encoding="utf-8")
        request = {
            "contractVersion": "2", "parameters": {}, "inputs": {}, "outputs": {},
            "ports": {"inputs": [], "outputs": []},
            "execution": {"logging": {"level": "INFO", "maxFileSizeMiB": 1, "maxTotalSizeMiB": None}},
        }
        (self.root / "request.json").write_text(json.dumps(request), encoding="utf-8")
        (self.root / "launch.ready").touch()
        self.command = [sys.executable, str(SUPERVISOR), "--entry", str(self.plugin),
                        "--attempt-id", "a", "--group-id", self.group]

    def read_exit(self):
        record = json.loads((self.root / "exit.json").read_text(encoding="utf-8"))
        self.assertEqual(record["attemptId"], "a")
        self.assertEqual(record["executionGroupId"], self.group)
        self.assertTrue(record["finishedAt"].endswith("Z"))
        self.assertFalse(list(self.root.glob("exit.json.*.tmp")))
        return record

    def test_concurrent_starts_and_child_streams(self):
        request = self.root / "request.json"
        request.write_text(request.read_text().replace("INFO", "WARNING"))
        self.plugin.write_text("""import subprocess, sys
def run(inputs, parameters, work_directory):
    script = "import sys; sys.stdout.buffer.write(b'A'*1300001); sys.stderr.buffer.write(b'B'*1300001)"
    subprocess.run([sys.executable, '-c', script], check=True)
    return {}
""", encoding="utf-8")
        with subprocess.Popen(self.command, cwd=self.root) as a, subprocess.Popen(self.command, cwd=self.root) as b:
            self.assertEqual(sorted((a.wait(15), b.wait(15))), [0, 1])
        record = self.read_exit()
        self.assertTrue(record["logCompleted"])
        self.assertEqual(record["status"], "SUCCEEDED")
        self.assertEqual(record["exitCode"], 0)
        log = (self.root / "logs/supervisor.000001.log").read_text(encoding="utf-8")
        for message in ("Starting attempt=a", "Runner started pid=", "Streams collected exitCode=0"):
            self.assertIn(message, log)
        self.assertTrue((self.root / "launch.claimed").is_file())
        for stream, byte in (("stdout", b"A"), ("stderr", b"B")):
            files = sorted((self.root / "logs").glob(stream + ".*.log"))
            self.assertEqual(len(files), 2)
            self.assertEqual(b"".join(f.read_bytes() for f in files), byte * 1300001)

    def test_closed_launch_does_not_publish_exit(self):
        (self.root / "launch.ready").rename(self.root / "launch.closed")
        self.assertNotEqual(subprocess.run(self.command, cwd=self.root, timeout=10).returncode, 0)
        for name in ("exit.json", "result.json", "logs"):
            self.assertFalse((self.root / name).exists())

    def test_log_open_error_prevents_runner(self):
        (self.root / "logs").touch()
        process = subprocess.run(self.command, cwd=self.root, timeout=10, stderr=subprocess.PIPE)
        self.assertNotEqual(process.returncode, 0)
        self.assertIn(b"Traceback", process.stderr)
        self.assertFalse(self.read_exit()["logCompleted"])
        self.assertFalse((self.root / "result.json").exists())

    def test_runner_start_failure_records_supervisor_traceback(self):
        code = """
import sys
sys.path.insert(0, sys.argv[1])
from unittest.mock import patch
from plugin_supervisor import supervise
with patch('subprocess.Popen', side_effect=OSError('spawn failed')):
    sys.exit(supervise('plugin.py','a',sys.argv[2]))
"""
        result = subprocess.run([sys.executable, "-c", code, str(PYTHON), self.group], cwd=self.root,
                                timeout=10, stderr=subprocess.PIPE)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("START_FAILED: OSError: spawn failed", self.read_exit()["error"])
        log = (self.root / "logs/supervisor.000001.log").read_text(encoding="utf-8")
        self.assertIn("Traceback", log)
        self.assertIn("OSError: spawn failed", log)

    def test_log_close_error_overrides_successful_runner(self):
        code = """
import sys
sys.path.insert(0,sys.argv[1])
from plugin_supervisor import LogStore, supervise
close = LogStore.close
def fail(self):
    close(self)
    raise OSError('disk error')
LogStore.close = fail
sys.exit(supervise('plugin.py','a',sys.argv[2]))
"""
        result = subprocess.run([sys.executable, "-c", code, str(PYTHON), self.group], cwd=self.root,
                                timeout=10, stderr=subprocess.PIPE)
        self.assertIn(b"Traceback", result.stderr)
        self.assertIn("LOG_FAILED: OSError: disk error", self.read_exit()["error"])
        self.assertNotEqual(result.returncode, 0)
        self.assertTrue((self.root / "result.json").is_file())
        record = self.read_exit()
        self.assertFalse(record["logCompleted"])
        self.assertEqual(record["status"], "FAILED")
        self.assertEqual(record["exitCode"], 0)

    def test_plugin_failure_is_distinct_from_log_failure(self):
        self.plugin.write_text("raise ValueError('aborted 학습 실패')", encoding="utf-8")
        self.assertNotEqual(subprocess.run(self.command, cwd=self.root, timeout=10).returncode, 0)
        record = self.read_exit()
        self.assertEqual(record["status"], "FAILED")
        self.assertTrue(record["logCompleted"])
        self.assertNotEqual(record["exitCode"], 0)
        stderr = (self.root / "logs/stderr.000001.log").read_bytes()
        for message in (b"Traceback", b"plugin.py", b"ValueError: aborted"):
            self.assertIn(message, stderr)
        self.assertIn("RUNNER_FAILED", record["error"])
        self.assertIn("ValueError: aborted 학습 실패", record["error"])
