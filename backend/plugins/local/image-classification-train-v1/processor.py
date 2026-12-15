"""단일 라벨 이미지 분류. 모델은 실행 가능한 pickle 대신 JSON 계수로 저장합니다."""
import hashlib
import json
from pathlib import Path
import numpy as np
import sklearn
from PIL import Image, ImageOps
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import accuracy_score, precision_recall_fscore_support, confusion_matrix
from sklearn.model_selection import train_test_split


def run(inputs, *, parameters, work_directory):
    label_file = next(f for f in inputs['labels'] if f['internalName'] == 'labels.json')
    labels = json.loads(Path(label_file['path']).read_text(encoding='utf-8'))
    assignments = {}
    for image in labels['images']:
        if len(image['labels']) != 1:
            raise ValueError('단일 라벨 분류에는 이미지마다 정확히 하나의 라벨이 필요합니다.')
        assignments[image['imagePath']] = image['labels'][0]['name']
    size = int(parameters.get('image_size', 16))
    fraction = float(parameters.get('validation_fraction', .2))
    seed = int(parameters.get('random_seed', 42))
    regularization = float(parameters.get('regularization_c', 1.0))
    if not 4 <= size <= 128 or not .1 <= fraction <= .5 or regularization <= 0:
        raise ValueError('image_size(4~128), validation_fraction(0.1~0.5), regularization_c(양수)를 확인하세요.')
    features, targets, records = [], [], []
    for item in inputs['images']:
        name = item['internalName']
        if name not in assignments:
            raise ValueError('이미지 라벨 누락: ' + name)
        with Image.open(item['path']) as raw:
            image = ImageOps.exif_transpose(raw).convert('L').resize((size, size), Image.Resampling.BILINEAR)
            features.append(np.asarray(image, dtype=np.float64).ravel() / 255.)
        targets.append(assignments[name])
        records.append({'imagePath': name, 'checksum': hashlib.sha256(Path(item['path']).read_bytes()).hexdigest()})
    # 바이트가 같은 이미지가 서로 다른 분할에 들어가는 것을 막습니다.
    if len({r['checksum'] for r in records}) != len(records):
        raise ValueError('중복 이미지 바이트를 제거한 뒤 학습하세요.')
    classes, counts = np.unique(targets, return_counts=True)
    if len(classes) < 2 or min(counts) < 3:
        raise ValueError('분류 클래스는 2개 이상이며 클래스마다 이미지가 3개 이상 필요합니다.')
    x, y = np.asarray(features), np.asarray(targets)
    fit, validation = train_test_split(np.arange(len(y)), test_size=fraction, stratify=y, random_state=seed)
    classifier = LogisticRegression(C=regularization, max_iter=1000, random_state=seed).fit(x[fit], y[fit])
    predicted = classifier.predict(x[validation])
    precision, recall, f1, _ = precision_recall_fscore_support(y[validation], predicted, labels=classifier.classes_, average='macro', zero_division=0)
    metrics = {'schemaVersion': 1, 'task': 'image-classification', 'split': 'validation', 'sampleCount': len(validation),
               'classes': classifier.classes_.tolist(), 'accuracy': float(accuracy_score(y[validation], predicted)),
               'precisionMacro': float(precision), 'recallMacro': float(recall), 'f1Macro': float(f1),
               'confusionMatrix': confusion_matrix(y[validation], predicted, labels=classifier.classes_).tolist()}
    model = {'schemaVersion': 1, 'format': 'image-classifier/1', 'algorithm': 'logistic-regression',
             'classes': classifier.classes_.tolist(), 'preprocessing': {'width': size, 'height': size, 'mode': 'L', 'resampling': 'BILINEAR', 'scale': 255.0, 'exifTranspose': True},
             'coefficients': classifier.coef_.tolist(), 'intercepts': classifier.intercept_.tolist(),
             'training': {'datasetId': labels['datasetId'], 'datasetVersionId': labels['datasetVersionId'],
                          'labelVersion': labels['labelVersion'], 'randomSeed': seed, 'validationFraction': fraction,
                          'regularizationC': regularization, 'fit': [records[i] for i in fit], 'validation': [records[i] for i in validation], 'sklearnVersion': sklearn.__version__},
             'metrics': metrics}
    # 검증 데이터로 재학습하지 않습니다. 저장된 모델은 fit 분할만 사용한 모델입니다.
    model_path = Path('outputs/model/model.json'); model_path.parent.mkdir(parents=True, exist_ok=True)
    model_path.write_text(json.dumps(model, ensure_ascii=False, allow_nan=False), encoding='utf-8')
    metrics_path = Path('outputs/metrics/metrics.json'); metrics_path.parent.mkdir(parents=True, exist_ok=True)
    metrics_path.write_text(json.dumps(metrics, ensure_ascii=False, allow_nan=False), encoding='utf-8')
    print(f'fit={len(fit)}, validation={len(validation)}, accuracy={metrics["accuracy"]:.4f}, macroF1={metrics["f1Macro"]:.4f}')
    return {'model': [{'path': model_path.as_posix()}], 'metrics': [{'path': metrics_path.as_posix()}]}
