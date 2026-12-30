"""시도별 로그를 분할하고 모든 스트림에 공통 용량 한도를 적용합니다."""
from collections import deque
from contextlib import ExitStack
from pathlib import Path
from threading import Lock


MIB = 1024 * 1024


class LogStore:
    def __init__(self, directory: Path, options: dict):
        file_limit = options.get("maxFileSizeMiB")
        total_limit = options.get("maxTotalSizeMiB")
        if type(file_limit) is not int or file_limit <= 0:
            raise ValueError("maxFileSizeMiB는 양의 정수여야 합니다.")
        if total_limit is not None and (type(total_limit) is not int or total_limit < file_limit):
            raise ValueError("maxTotalSizeMiB는 maxFileSizeMiB 이상인 정수여야 합니다.")
        self._file_limit = file_limit * MIB
        self._total_limit = total_limit * MIB if total_limit is not None else None
        self._directory = directory
        self._numbers = {"stdout": 1, "stderr": 1, "supervisor": 1}
        self._sizes = dict.fromkeys(self._numbers, 0)
        self._total_size = 0
        self._closed = deque()
        self._lock = Lock()

        directory.mkdir(parents=True, exist_ok=True)
        with ExitStack() as files:
            self._files = {
                stream: files.enter_context(self._path(stream).open("xb", buffering=0))
                for stream in self._numbers
            }
            files.pop_all()

    def write(self, stream: str, data: bytes) -> None:
        remaining = memoryview(data)
        with self._lock:
            while remaining:
                if self._sizes[stream] == self._file_limit:
                    self._rotate(stream)
                if self._total_size == self._total_limit:
                    self._remove_oldest(stream)
                available = self._file_limit - self._sizes[stream]
                if self._total_limit is not None:
                    available = min(available, self._total_limit - self._total_size)
                written = self._files[stream].write(remaining[:available])
                if not written:
                    raise OSError(f"로그 파일에 기록하지 못했습니다. {self._path(stream)}")
                self._sizes[stream] += written
                self._total_size += written
                remaining = remaining[written:]

    def close(self) -> None:
        with self._lock, ExitStack() as files:
            for file in self._files.values():
                files.callback(file.close)

    def _path(self, stream: str) -> Path:
        return self._directory / f"{stream}.{self._numbers[stream]:06d}.log"

    def _rotate(self, stream: str) -> None:
        self._files[stream].close()
        if self._total_limit is not None:
            self._closed.append((self._path(stream), self._sizes[stream]))
        self._numbers[stream] += 1
        self._sizes[stream] = 0
        self._files[stream] = self._path(stream).open("xb", buffering=0)

    def _remove_oldest(self, stream: str) -> None:
        if not self._closed:
            # 빈 파일을 회전해도 공간이 생기지 않으므로 사용 중인 파일을 고른다.
            if not self._sizes[stream]:
                stream = max(self._sizes, key=self._sizes.get)
            self._rotate(stream)
        path, size = self._closed[0]
        path.unlink()
        self._closed.popleft()
        self._total_size -= size
