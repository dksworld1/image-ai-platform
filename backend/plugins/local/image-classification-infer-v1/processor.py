"""JSON 분류 모델을 재로딩하여 이미지별 예측 결과를 생성합니다."""
import hashlib
import json
from pathlib import Path
import numpy as np
from PIL import Image, ImageOps


def run(inputs, *, parameters, work_directory):
    source = next(f for f in inputs['model'] if f['internalName'] == 'model.json')
    model = json.loads(Path(source['path']).read_text(encoding='utf-8'))
    if model.get('format') != 'image-classifier/1' or model.get('algorithm') != 'logistic-regression':
        raise ValueError('지원하는 분류 모델 형식이 아닙니다.')
    spec, classes = model['preprocessing'], model['classes']
    width, height = int(spec['width']), int(spec['height'])
    if not 4 <= width <= 128 or not 4 <= height <= 128 or spec['mode'] != 'L' or spec['resampling'] != 'BILINEAR' or spec['scale'] != 255.0:
        raise ValueError('모델의 전처리 설정이 올바르지 않습니다.')
    coefficients, intercepts = np.asarray(model['coefficients']), np.asarray(model['intercepts'])
    expected_rows = 1 if len(classes) == 2 else len(classes)
    if len(classes) < 2 or coefficients.shape != (expected_rows, width * height) or intercepts.shape != (expected_rows,) or not np.isfinite(coefficients).all() or not np.isfinite(intercepts).all():
        raise ValueError('모델 계수와 클래스 구성이 올바르지 않습니다.')
    rows = []
    for item in inputs['images']:
        row = {'imagePath': item['internalName'], 'checksum': hashlib.sha256(Path(item['path']).read_bytes()).hexdigest()}
        try:
            with Image.open(item['path']) as raw:
                image = ImageOps.exif_transpose(raw).convert('L').resize((width, height), Image.Resampling.BILINEAR)
                vector = np.asarray(image, dtype=np.float64).ravel() / spec['scale']
            logits = coefficients @ vector + intercepts
            if len(classes) == 2:
                logits = np.array([0., logits[0]])
            probabilities = np.exp(logits - np.max(logits)); probabilities /= probabilities.sum()
            index = int(np.argmax(probabilities))
            row.update(status='SUCCEEDED', predictedClass=classes[index], confidence=float(probabilities[index]),
                       scores=[{'label': label, 'confidence': float(probabilities[i])} for i, label in enumerate(classes)], error=None)
        except (OSError, ValueError) as error:
            row.update(status='FAILED', predictedClass=None, confidence=None, scores=[], error=str(error))
        rows.append(row)
    result = {'schemaVersion': 1, 'task': 'image-classification', 'imagePort': 'images', 'modelChecksum': hashlib.sha256(Path(source['path']).read_bytes()).hexdigest(), 'classes': classes, 'images': rows}
    path = Path('outputs/predictions/predictions.json'); path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(result, ensure_ascii=False, allow_nan=False), encoding='utf-8')
    print(f'images={len(rows)}, failed={sum(row["status"] == "FAILED" for row in rows)}')
    return {'predictions': [{'path': path.as_posix()}]}
