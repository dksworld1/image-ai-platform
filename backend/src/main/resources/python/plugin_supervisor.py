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
import traceback

from plugin_logs import LogStore
from plugin_runner import write_result


def utc_now():
    return datetime.now(timezone.utc).isoformat().replace("+00:00", "Z")


def record(logs, message, level="INFO"):
    logs.write("supervisor", f"{utc_now()} {level} {message}\n".encode("utf-8", "backslashreplace"))


def collect(runner, logs):
    failed = threading.Event()
    tail = bytearray()

    def drain(stream, pipe):
        try:
            with pipe:
                while data := pipe.read1(65536):
                    if not failed.is_set():
                        logs.write(stream, data)
                        if stream == "stderr":
                            tail.extend(data)
                            del tail[:-4096]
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
    return runner.wait(), tail.decode("utf-8", "replace").strip()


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
    phase = "START_FAILED"
    try:
        request = json.loads(Path("request.json").read_text(encoding="utf-8"))
        phase = "LOG_FAILED"
        logs = LogStore(Path("logs"), request["execution"]["logging"])
        try:
            record(logs, f"Starting attempt={attempt_id} group={group_id} supervisorPid={os.getpid()}")
            phase = "START_FAILED"
            startup = None
            if os.name == "nt":
                from windows_job import assign_current, runner_startup_info
                assign_current(group_id)
                startup = runner_startup_info()
            runner = subprocess.Popen(
                [sys.executable, "-X", "utf8", "-u", str(Path(__file__).with_name("plugin_runner.py").resolve()),
                 "--entry", str(entry), "--request", "request.json", "--result", "result.json"],
                stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                startupinfo=startup, start_new_session=os.name == "posix")
            phase = "LOG_FAILED"
            record(logs, f"Runner started pid={runner.pid}")
            code, stderr = collect(runner, logs)
            if code != 0:
                error = f"RUNNER_FAILED: exitCode={code}"
                if stderr:
                    error += ": " + stderr.splitlines()[-1][:1500]
            elif not Path("result.json").is_file():
                error = "RESULT_MISSING"
            record(logs, f"Streams collected exitCode={code} result={error or 'SUCCEEDED'}",
                   "ERROR" if error else "INFO")
        except Exception:
            if runner is not None and runner.poll() is None:
                runner.kill()
                code = runner.wait()
            record(logs, f"{phase}\n{traceback.format_exc()}", "ERROR")
            raise
        finally:
            logs.close()
        completed = True
    except Exception as failure:
        # 로그 저장소 초기화·쓰기·닫기까지 실패할 때는 외부 실행 환경으로 전달한다.
        traceback.print_exc()
        error = f"{phase}: {type(failure).__name__}: {failure}"[:1600]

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
