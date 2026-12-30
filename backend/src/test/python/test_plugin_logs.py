"""표준 스트림 로그의 분할·보존·저장 오류를 확인합니다."""
from concurrent.futures import ThreadPoolExecutor
import importlib.util
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


LOGS = Path(__file__).resolve().parents[2] / "main/resources/python/plugin_logs.py"
SPEC = importlib.util.spec_from_file_location("plugin_logs", LOGS)
plugin_logs = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(plugin_logs)
MIB = 1024 * 1024


class LogStoreTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name) / "logs"

    def open_store(self, total_limit=None):
        store = plugin_logs.LogStore(self.root, {"maxFileSizeMiB": 1, "maxTotalSizeMiB": total_limit})
        self.addCleanup(store.close)
        return store

    def test_concurrent_writes_preserve_every_byte_across_segments(self):
        store = self.open_store()
        self.assertEqual(sorted(path.name for path in self.root.iterdir()),
                         ["stderr.000001.log", "stdout.000001.log", "supervisor.000001.log"])
        stdout = bytes(range(256)) * 8192 + b"stdout tail"
        stderr = bytes(reversed(range(256))) * 4096 + b"stderr tail"
        with ThreadPoolExecutor(max_workers=2) as workers:
            stdout_write = workers.submit(store.write, "stdout", stdout)
            stderr_write = workers.submit(store.write, "stderr", stderr)
            stdout_write.result()
            stderr_write.result()
        store.close()

        for stream, expected, sizes in [("stdout", stdout, [MIB, MIB, 11]),
                                        ("stderr", stderr, [MIB, 11])]:
            with self.subTest(stream=stream):
                segments = sorted(self.root.glob(f"{stream}.*.log"))
                self.assertEqual([path.stat().st_size for path in segments], sizes)
                self.assertEqual(b"".join(path.read_bytes() for path in segments), expected)

    def test_total_limit_removes_oldest_closed_segment_across_streams(self):
        store = self.open_store(total_limit=3)
        store.write("stderr", b"e" * (MIB + MIB // 4))
        store.write("stdout", b"o" * (2 * MIB - MIB // 4))
        store.write("stdout", b"tail")
        store.close()

        segments = {path.name: path.stat().st_size for path in self.root.iterdir()}
        self.assertEqual(segments, {"supervisor.000001.log": 0, "stderr.000002.log": MIB // 4,
                                    "stdout.000001.log": MIB,
                                    "stdout.000002.log": MIB - MIB // 4 + 4})

    def test_supervisor_shares_rotation_and_total_limit(self):
        store = self.open_store(total_limit=1)
        store.write("stdout", b"x" * MIB)
        store.write("supervisor", b"s" * MIB + b"tail")
        store.close()
        self.assertEqual(sum(p.stat().st_size for p in self.root.iterdir()), 4)
        self.assertEqual((self.root / "supervisor.000002.log").read_bytes(), b"tail")

    def test_total_limit_rotates_writing_stream_when_only_open_segments_remain(self):
        store = self.open_store(total_limit=1)
        store.write("stdout", b"o" * (MIB // 2))
        store.write("stderr", b"e" * (MIB // 2))
        store.write("stdout", b"tail")
        store.close()

        self.assertFalse((self.root / "stdout.000001.log").exists())
        self.assertEqual((self.root / "stdout.000002.log").read_bytes(), b"tail")
        self.assertEqual((self.root / "stderr.000001.log").read_bytes(), b"e" * (MIB // 2))

    def test_full_other_stream_can_make_room_for_first_write(self):
        store = self.open_store(total_limit=1)
        store.write("stderr", b"e" * MIB)
        store.write("stdout", b"first")
        store.close()

        self.assertFalse((self.root / "stderr.000001.log").exists())
        self.assertEqual((self.root / "stderr.000002.log").stat().st_size, 0)
        self.assertEqual((self.root / "stdout.000001.log").read_bytes(), b"first")

    def test_invalid_size_is_rejected_before_creating_logs(self):
        for file_limit, total_limit in [(0, None), (True, None), (1.5, None),
                                        (2, 1), (1, True)]:
            with self.subTest(file_limit=file_limit, total_limit=total_limit):
                with self.assertRaises(ValueError):
                    plugin_logs.LogStore(self.root, {"maxFileSizeMiB": file_limit,
                                                     "maxTotalSizeMiB": total_limit})
                self.assertFalse(self.root.exists())

    def test_failure_opening_second_stream_closes_first_stream(self):
        stdout = io.BytesIO()
        with patch.object(Path, "open", side_effect=[stdout, OSError("open failed")]):
            with self.assertRaisesRegex(OSError, "open failed"):
                self.open_store()
        self.assertTrue(stdout.closed)

    def test_storage_failures_propagate_and_all_streams_are_closed(self):
        stdout = io.BytesIO()
        stderr = io.BytesIO()
        supervisor = io.BytesIO()
        with patch.object(Path, "open", side_effect=[stdout, stderr, supervisor]):
            store = self.open_store()
        with patch.object(stdout, "write", side_effect=OSError("disk full")):
            with self.assertRaisesRegex(OSError, "disk full"):
                store.write("stdout", b"logs")
        with patch.object(stderr, "close", side_effect=OSError("close failed")):
            with self.assertRaisesRegex(OSError, "close failed"):
                store.close()
        self.assertTrue(stdout.closed)
        self.assertTrue(supervisor.closed)


if __name__ == "__main__":
    unittest.main()
