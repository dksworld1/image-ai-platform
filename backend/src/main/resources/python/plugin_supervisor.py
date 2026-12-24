"""시도별 시작권을 획득하고 Runner의 두 출력 스트림과 종료 기록을 관리한다."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import signal
import subprocess
import sys
import threading

from plugin_logs import LogStore
from plugin_runner import write_result


def utc_now():
    return datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")


def collect(runner, logs):
    failed = threading.Event()

    def drain(stream, pipe):
        try:
            with pipe:
                while data := pipe.read1(65536):
                    if not failed.is_set():
                        logs.write(stream, data)
        except Exception:
            failed.set()
            try:
                if os.name == "posix":
                    os.killpg(runner.pid, signal.SIGTERM)
                else:
                    runner.terminate()
            except ProcessLookupError:
                pass
            raise

    with ThreadPoolExecutor(max_workers=2) as readers:
        stdout = readers.submit(drain, "stdout", runner.stdout)
        stderr = readers.submit(drain, "stderr", runner.stderr)
        stdout.result()
        stderr.result()
    return runner.wait()


def supervise(entry, attempt_id, group_id):
    # 복구자의 ready → closed와 같은 디렉터리에서 경합한다. 패자는 어떤 결과도 게시하지 않는다.
    if Path("launch.claimed").exists() or Path("launch.closed").exists():
        return 1
    try:
        Path("launch.ready").rename("launch.claimed")
    except FileNotFoundError:
        return 1

    started = utc_now()
    code = None
    completed = False
    error = None
    runner = None
    try:
        startup = None
        if os.name == "nt":
            from windows_job import assign_current, runner_startup_info
            assign_current(group_id)
            startup = runner_startup_info()
        request = json.loads(Path("request.json").read_text(encoding="utf-8"))
        logs = LogStore(Path("logs"), request["execution"]["logging"])
        try:
            runner = subprocess.Popen(
                [sys.executable, "-u", str(Path(__file__).with_name("plugin_runner.py").resolve()),
                 "--entry", str(entry), "--request", "request.json", "--result", "result.json"],
                stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                startupinfo=startup, start_new_session=os.name == "posix")
            code = collect(runner, logs)
        finally:
            logs.close()
        completed = True
        if code != 0:
            error = "RUNNER_FAILED"
        elif not Path("result.json").is_file():
            error = "RESULT_MISSING"
    except Exception as failure:
        if runner is not None:
            code = runner.wait()
        error = f"{'LOG_FAILED' if runner else 'START_FAILED'}: {type(failure).__name__}"

    write_result(Path("exit.json"), {
        "attemptId": attempt_id, "executionGroupId": group_id,
        "status": "SUCCEEDED" if error is None else "FAILED", "exitCode": code,
        "startedAt": started, "finishedAt": utc_now(), "logCompleted": completed, "error": error,
    })
    return 0 if error is None else 1


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--entry", type=Path, required=True)
    parser.add_argument("--attempt-id", required=True)
    parser.add_argument("--group-id", required=True)
    args = parser.parse_args()
    sys.exit(supervise(args.entry, args.attempt_id, args.group_id))
