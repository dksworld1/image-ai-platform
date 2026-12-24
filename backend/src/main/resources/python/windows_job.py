"""Windows 로컬 세션에서 Supervisor의 Job을 만들고 현재 소속 PID를 조회합니다."""
import ctypes
from ctypes.wintypes import BOOL, DWORD, HANDLE, LPCWSTR, LPDWORD, LPVOID
import json
import os
import subprocess
import sys
from uuid import UUID

JOB_OBJECT_QUERY = 0x0004
JOB_OBJECT_BASIC_PROCESS_ID_LIST = 3
ERROR_FILE_NOT_FOUND = 2
ERROR_ALREADY_EXISTS = 183
ERROR_MORE_DATA = 234

_kernel = ctypes.WinDLL("kernel32", use_last_error=True)
_kernel.CreateJobObjectW.argtypes = [LPVOID, LPCWSTR]
_kernel.CreateJobObjectW.restype = HANDLE
_kernel.GetCurrentProcess.argtypes = []
_kernel.GetCurrentProcess.restype = HANDLE
_kernel.AssignProcessToJobObject.argtypes = [HANDLE, HANDLE]
_kernel.AssignProcessToJobObject.restype = BOOL
_kernel.OpenJobObjectW.argtypes = [DWORD, BOOL, LPCWSTR]
_kernel.OpenJobObjectW.restype = HANDLE
_kernel.QueryInformationJobObject.argtypes = [HANDLE, ctypes.c_int, LPVOID, DWORD, LPDWORD]
_kernel.QueryInformationJobObject.restype = BOOL
_kernel.CloseHandle.argtypes = [HANDLE]
_kernel.CloseHandle.restype = BOOL
_supervisor_job = None


def _name(group_id: str) -> str:
    return f"Local\\image-ai-{UUID(group_id)}"


def assign_current(group_id: str) -> None:
    global _supervisor_job
    job = _kernel.CreateJobObjectW(None, _name(group_id))
    error = ctypes.get_last_error()
    if not job:
        raise ctypes.WinError(error)
    if error == ERROR_ALREADY_EXISTS or not _kernel.AssignProcessToJobObject(job, _kernel.GetCurrentProcess()):
        error = ctypes.get_last_error()
        _kernel.CloseHandle(job)
        raise ctypes.WinError(error)
    # Supervisor 종료까지 핸들을 유지합니다.
    _supervisor_job = job


def runner_startup_info() -> subprocess.STARTUPINFO:
    # 마지막 핸들이 닫히면 실행 중인 멤버가 있어도 이름으로 다시 열 수 없습니다.
    os.set_handle_inheritable(_supervisor_job, True)
    return subprocess.STARTUPINFO(lpAttributeList={"handle_list": [_supervisor_job]})


def _process_ids(job: int) -> list[int]:
    capacity = 2
    while True:
        class ProcessIdList(ctypes.Structure):
            _fields_ = [("assigned", DWORD), ("count", DWORD), ("pids", ctypes.c_size_t * capacity)]

        result = ProcessIdList()
        if _kernel.QueryInformationJobObject(job, JOB_OBJECT_BASIC_PROCESS_ID_LIST, ctypes.byref(result),
                                             ctypes.sizeof(result), None):
            if result.count == result.assigned:
                return result.pids[:result.count]
        elif ctypes.get_last_error() != ERROR_MORE_DATA:
            raise ctypes.WinError(ctypes.get_last_error())
        capacity = max(capacity * 2, result.assigned)


def query(group_id: str) -> dict:
    job = _kernel.OpenJobObjectW(JOB_OBJECT_QUERY, False, _name(group_id))
    if not job:
        error = ctypes.get_last_error()
        if error == ERROR_FILE_NOT_FOUND:
            return {"present": False, "pids": []}
        raise ctypes.WinError(error)
    try:
        return {"present": True, "pids": _process_ids(job)}
    finally:
        _kernel.CloseHandle(job)


if __name__ == "__main__":
    try:
        group_id, = sys.argv[1:]
        print(json.dumps(query(group_id)))
    except (OSError, ValueError) as error:
        print(error, file=sys.stderr)
        sys.exit(1)
