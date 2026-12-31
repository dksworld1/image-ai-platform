"""공통 호출 계약 2: JSON 입출력과 포트 매핑은 실행기가 담당합니다."""
import argparse
import importlib.util
import json
import logging
import os
import re
import sys
import tempfile
import traceback
from pathlib import Path

logger = logging.getLogger("plugin_runner")


def configure_logging(level_name):
    if level_name not in ("DEBUG", "INFO", "WARNING", "ERROR", "CRITICAL"):
        raise ValueError("execution.logging.level 값이 잘못되었습니다.")
    level = getattr(logging, level_name)
    stdout = logging.StreamHandler(sys.stdout)
    stdout.setLevel(level)
    stdout.addFilter(lambda record: record.levelno <= logging.WARNING)
    stderr = logging.StreamHandler(sys.stderr)
    stderr.setLevel(max(level, logging.ERROR))
    logging.basicConfig(level=level, handlers=(stdout, stderr), force=True)


def execute(entry, request, work_directory):
    if request.get("contractVersion") != "2":
        raise ValueError("지원하지 않는 실행 계약입니다.")
    ports = request["ports"]
    bindings = request["inputs"]
    declared = {port["name"] for port in ports["inputs"]}
    if set(bindings) - declared:
        raise ValueError("선언되지 않은 입력 포트입니다.")
    inputs = {}
    for port in ports["inputs"]:
        name = port["name"]
        files = bindings.get(name, {}).get("files", [])
        if not isinstance(files, list) or (port["required"] and not files):
            raise ValueError(f"입력 포트 {name}: 필수 파일 누락 또는 목록 형식 오류")
        inputs[name] = files

    logging_options = request.get("execution", {}).get("logging", {})
    if "level" in logging_options:
        configure_logging(logging_options["level"])
    if "gpu" in request:
        gpu = request["gpu"]
        device_uuid = gpu.get("deviceUuid") if isinstance(gpu, dict) else None
        if not isinstance(device_uuid, str) or not re.fullmatch(
                r"GPU-[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}", device_uuid):
            raise ValueError("gpu.deviceUuid 값이 잘못되었습니다.")
        os.environ["CUDA_VISIBLE_DEVICES"] = device_uuid

    # 플러그인과 같은 폴더의 보조 모듈도 import할 수 있습니다.
    logger.info("Loading plugin: %s", entry.name)
    sys.path.insert(0, str(entry.parent))
    spec = importlib.util.spec_from_file_location("processor_plugin", entry)
    plugin = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = plugin
    spec.loader.exec_module(plugin)
    logger.info("Starting plugin.run")
    result = plugin.run(inputs, parameters=request["parameters"], work_directory=str(work_directory))
    logger.info("Validating plugin outputs")

    if not isinstance(result, dict):
        raise ValueError("run 반환값은 출력 포트 딕셔너리여야 합니다.")
    expected = {port["name"] for port in ports["outputs"]}
    missing, extra = expected - result.keys(), result.keys() - expected
    if missing or extra:
        raise ValueError(f"출력 포트 불일치: 누락={sorted(missing)}, 미선언={sorted(extra)}")
    for port in ports["outputs"]:
        name = port["name"]
        files = result[name]
        if not isinstance(files, list):
            raise ValueError(f"출력 포트 {name}: 값은 리스트여야 합니다.")
        if port["required"] and not files:
            raise ValueError(f"출력 포트 {name}: 필수 결과가 비었습니다.")
        root = (work_directory / request["outputs"][name]).resolve()
        unique = set()
        for file in files:
            if not isinstance(file, dict) or not isinstance(file.get("path"), str) or not file["path"]:
                raise ValueError(f"출력 포트 {name}: 파일 path 문자열이 필요합니다.")
            relative = Path(file["path"])
            path = work_directory / relative
            resolved = path.resolve()
            if relative.is_absolute() or "\\" in file["path"] or not resolved.is_relative_to(root) or path.is_symlink() or not path.is_file() or resolved in unique:
                raise ValueError(f"출력 포트 {name}: 파일 경로·존재·중복을 확인하세요.")
            unique.add(resolved)
    return {"outputs": result}


def write_result(result_file, result):
    temporary_path = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=result_file.parent,
                                         prefix=result_file.name + ".", suffix=".tmp", delete=False) as temporary:
            temporary_path = Path(temporary.name)
            json.dump(result, temporary, ensure_ascii=False, allow_nan=False)
        os.replace(temporary_path, result_file)
    finally:
        if temporary_path is not None:
            temporary_path.unlink(missing_ok=True)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--native-cpu", action="store_true")
    parser.add_argument("--entry", required=True)
    parser.add_argument("--request", required=True)
    parser.add_argument("--result", required=True)
    args = parser.parse_args()
    result_file = Path(args.result)
    result_file.unlink(missing_ok=True)
    request = json.loads(Path(args.request).read_text(encoding="utf-8"))
    # Docker GPU 요청에도 gpu 필드가 없으므로 네이티브 CPU 실행만 명시적으로 구분한다.
    if args.native_cpu:
        if "gpu" in request:
            raise ValueError("네이티브 CPU 실행에 GPU 임대를 지정할 수 없습니다.")
        os.environ["CUDA_VISIBLE_DEVICES"] = ""
    result = execute(Path(args.entry).resolve(), request, Path.cwd())
    logger.info("Writing result.json")
    write_result(result_file, result)
    logger.info("Saved result.json")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        # 네이티브 CPU 실행기는 첫 줄을 실패 요약으로 보존한다.
        print(f"{type(error).__name__}: {error}", file=sys.stderr)
        traceback.print_exc()
        sys.exit(1)
