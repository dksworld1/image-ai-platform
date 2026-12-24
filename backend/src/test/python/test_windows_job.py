"""같은 Windows 세션의 독립 프로세스에서 Job 소속과 이름 충돌을 확인합니다."""
import json
from pathlib import Path
import subprocess
import sys
import unittest
from uuid import uuid4

JOB = Path(__file__).resolve().parents[2] / "main/resources/python/windows_job.py"
ASSIGN = "import sys, windows_job; windows_job.assign_current(sys.argv[1])"
RUNNER = """
import subprocess, sys
with subprocess.Popen([sys.executable, '-c', 'input()'], stdin=subprocess.PIPE) as worker:
    print(worker.pid, flush=True)
    sys.stdin.readline()
    worker.communicate(b'\\n')
"""
SUPERVISOR = ASSIGN + """
import subprocess
with subprocess.Popen([sys.executable, '-c', sys.argv[2]], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                      startupinfo=windows_job.runner_startup_info()) as runner:
    print(runner.pid, int(runner.stdout.readline()), flush=True)
    sys.stdin.readline()
    runner.communicate(b'\\n')
"""


@unittest.skipUnless(sys.platform == "win32", "Windows Job Object")
class WindowsJobTest(unittest.TestCase):
    def query(self, group_id):
        result = subprocess.run([sys.executable, JOB, group_id], capture_output=True, timeout=5, check=True)
        return json.loads(result.stdout)

    def test_queries_all_descendants_and_rejects_duplicate_name(self):
        group_id = str(uuid4())
        with subprocess.Popen([sys.executable, "-B", "-c", SUPERVISOR, group_id, RUNNER], cwd=JOB.parent,
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE) as supervisor:
            runner, worker = map(int, supervisor.stdout.readline().split())
            duplicate = subprocess.run([sys.executable, "-B", "-c", ASSIGN, group_id], cwd=JOB.parent,
                                       capture_output=True, timeout=5)
            self.assertNotEqual(duplicate.returncode, 0)
            self.assertIn(b"WinError 183", duplicate.stderr)
            result = self.query(group_id)
            self.assertTrue(result["present"])
            self.assertCountEqual(result["pids"], [supervisor.pid, runner, worker])
            supervisor.communicate(b"\n", timeout=5)
            self.assertEqual(supervisor.returncode, 0)
        self.assertEqual(self.query(group_id), {"present": False, "pids": []})

    def test_runner_remains_visible_after_supervisor_exit(self):
        group_id = str(uuid4())
        source = ASSIGN + """
import subprocess
subprocess.Popen([sys.executable, '-c', 'import os, sys; print(os.getpid(), flush=True); sys.stdin.readline()'],
                 stdin=sys.stdin, stdout=sys.stdout, startupinfo=windows_job.runner_startup_info())
"""
        with subprocess.Popen([sys.executable, "-B", "-c", source, group_id], cwd=JOB.parent,
                              stdin=subprocess.PIPE, stdout=subprocess.PIPE) as supervisor:
            self.assertEqual(supervisor.wait(timeout=5), 0)
            runner = int(supervisor.stdout.readline())
            self.assertEqual(self.query(group_id), {"present": True, "pids": [runner]})
            supervisor.stdin.close()
            self.assertEqual(supervisor.stdout.read(), b"")
        self.assertEqual(self.query(group_id), {"present": False, "pids": []})

    def test_invalid_group_id_is_not_absence(self):
        result = subprocess.run([sys.executable, JOB, "invalid"], capture_output=True, timeout=5)
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(result.stdout, b"")


if __name__ == "__main__":
    unittest.main()
