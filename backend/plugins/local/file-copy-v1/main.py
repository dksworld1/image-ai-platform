"""운영 코드 업로드가 아닌 local 실행 확인용 표준 라이브러리 플러그인."""
import argparse
import json
import shutil
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument('--request', required=True)
parser.add_argument('--result', required=True)
args = parser.parse_args()
request = json.loads(Path(args.request).read_text(encoding='utf-8'))
output = Path(request['outputs']['files'])
written = []
for index, item in enumerate(request['inputs']['files']['files']):
    destination = output / f"{index}-{Path(item['internalName']).name}"
    shutil.copyfile(item['path'], destination)
    written.append(destination.as_posix())
Path(args.result).write_text(json.dumps({'outputs': {'files': written}}), encoding='utf-8')
print(f"Copied {len(written)} files")
