"""UCI Optical Recognition of Handwritten Digits의 원래 train/test 분할을 PNG로 수집합니다."""
import argparse
import csv
import hashlib
import io
import json
from pathlib import Path
import urllib.request
import zipfile
from PIL import Image

SOURCE = 'https://archive.ics.uci.edu/static/public/80/optical+recognition+of+handwritten+digits.zip'


def collect(root, train_per_class=30, test_per_class=10):
    root = Path(root); root.mkdir(parents=True, exist_ok=True)
    archive = root / 'uci-optdigits.zip'
    if not archive.exists():
        with urllib.request.urlopen(SOURCE, timeout=45) as response:
            archive.write_bytes(response.read())
    seen = set(); splits = {}
    with zipfile.ZipFile(archive) as zipped:
        for split, suffix, maximum in [('train', 'optdigits.tra', train_per_class), ('test', 'optdigits.tes', test_per_class)]:
            name = next(name for name in zipped.namelist() if name.endswith(suffix))
            counts = {str(i): 0 for i in range(10)}; records = []
            for cells in csv.reader(io.StringIO(zipped.read(name).decode('ascii'))):
                if not cells:
                    continue
                label = cells[-1].strip()
                pixels = bytes(round(int(value) * 255 / 16) for value in cells[:-1])
                digest = hashlib.sha256(pixels).hexdigest()
                if counts[label] >= maximum or digest in seen:
                    continue
                seen.add(digest); relative = f'{split}/{label}-{counts[label]:03}.png'; path = root / relative
                path.parent.mkdir(exist_ok=True); Image.frombytes('L', (8, 8), pixels).save(path)
                records.append({'path': relative, 'imagePath': path.name, 'label': label, 'checksum': hashlib.sha256(path.read_bytes()).hexdigest()}); counts[label] += 1
            if any(count != maximum for count in counts.values()):
                raise ValueError('요청한 클래스별 이미지 수를 수집하지 못했습니다.')
            splits[split] = records
    metadata = {'source': SOURCE, 'dataset': 'Optical Recognition of Handwritten Digits', 'doi': '10.24432/C50P49',
                'authors': ['E. Alpaydin', 'C. Kaynak'], 'license': 'CC BY 4.0 (UCI dataset page)',
                'archiveSha256': hashlib.sha256(archive.read_bytes()).hexdigest(), 'transformation': '64 integer features (0..16) to 8x8 grayscale PNG (0..255)',
                'splitPolicy': 'Original optdigits.tra / optdigits.tes, unique image pixels across both splits', **splits}
    (root / 'collection.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
    return metadata


if __name__ == '__main__':
    parser = argparse.ArgumentParser(); parser.add_argument('directory'); args = parser.parse_args()
    result = collect(args.directory); print(f'Collected train={len(result["train"])}, test={len(result["test"])}, sha256={result["archiveSha256"]}')
