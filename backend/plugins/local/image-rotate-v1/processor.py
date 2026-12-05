"""공통 실행기가 포트별 파일 목록을 넘깁니다. JSON 처리는 하지 않습니다."""
import math
from pathlib import Path

from PIL import Image


def run(inputs: dict, parameters: dict, work_directory: str) -> dict:
    angle = parameters.get("angle", 90)
    if isinstance(angle, bool) or not isinstance(angle, (int, float)) or not math.isfinite(angle):
        raise ValueError("angle은 유한한 숫자여야 합니다.")
    # 출력 파일은 outputs/<출력 포트명>/ 아래에 만듭니다.
    output = Path(work_directory) / "outputs" / "rotated"
    output.mkdir(parents=True, exist_ok=True)
    files = []
    for index, item in enumerate(inputs["images"]):
        with Image.open(Path(work_directory) / item["path"]) as image:
            rotated = image.rotate(angle, expand=True)
            destination = output / f"{index}-rotated.png"
            rotated.save(destination, format="PNG")
        files.append({"path": destination.relative_to(work_directory).as_posix()})
    return {"rotated": files}
