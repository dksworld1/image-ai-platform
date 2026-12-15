"""독립 테스트 이미지의 예측과 정답을 비교합니다. 학습/검증 이미지 재사용은 거부합니다."""
import hashlib
import json
from pathlib import Path
from sklearn.metrics import accuracy_score, precision_recall_fscore_support, confusion_matrix


def read(files, name):
    item = next(item for item in files if item['internalName'] == name)
    return json.loads(Path(item['path']).read_text(encoding='utf-8'))


def run(inputs, *, parameters, work_directory):
    predictions = read(inputs['predictions'], 'predictions.json')
    labels = read(inputs['labels'], 'labels.json')
    model = read(inputs['model'], 'model.json')
    if predictions.get('task') != 'image-classification' or model.get('format') != 'image-classifier/1':
        raise ValueError('이미지 분류 예측과 모델이 필요합니다.')
    model_file = next(item for item in inputs['model'] if item['internalName'] == 'model.json')
    if predictions.get('modelChecksum') != hashlib.sha256(Path(model_file['path']).read_bytes()).hexdigest():
        raise ValueError('예측을 생성한 모델과 평가 모델이 다릅니다.')
    classes = model['classes']
    if predictions['classes'] != classes:
        raise ValueError('예측과 모델의 클래스 순서가 다릅니다.')
    truth = {}
    for image in labels['images']:
        if len(image['labels']) != 1 or image['labels'][0]['name'] not in classes:
            raise ValueError('평가 정답은 모델 클래스에 속하는 단일 라벨이어야 합니다.')
        truth[image['imagePath']] = (image['labels'][0]['name'], image.get('checksum'))
    used = {row['checksum'] for split in ('fit', 'validation') for row in model['training'][split]}
    rows = predictions['images']
    if not rows or len({row['imagePath'] for row in rows}) != len(rows):
        raise ValueError('예측 목록이 비었거나 이미지 경로가 중복됩니다.')
    actual, predicted = [], []
    for row in rows:
        if row['checksum'] in used:
            raise ValueError('학습/검증에 사용한 이미지로 독립 테스트를 평가할 수 없습니다.')
        if row['status'] != 'SUCCEEDED' or row['imagePath'] not in truth or row['predictedClass'] not in classes:
            raise ValueError('평가할 이미지의 정답 누락 또는 예측 실패가 있습니다.')
        label, checksum = truth[row['imagePath']]
        if not checksum or checksum != row['checksum']:
            raise ValueError('정답 라벨 버전과 예측 이미지의 내용이 다릅니다.')
        actual.append(label); predicted.append(row['predictedClass'])
    precision, recall, f1, _ = precision_recall_fscore_support(actual, predicted, labels=classes, average='macro', zero_division=0)
    result = {'schemaVersion': 1, 'task': 'image-classification', 'split': 'test', 'sampleCount': len(rows), 'classes': classes,
              'accuracy': float(accuracy_score(actual, predicted)), 'precisionMacro': float(precision), 'recallMacro': float(recall), 'f1Macro': float(f1),
              'confusionMatrix': confusion_matrix(actual, predicted, labels=classes).tolist(),
              'datasetId': labels['datasetId'], 'datasetVersionId': labels['datasetVersionId'], 'labelVersion': labels['labelVersion']}
    path = Path('outputs/metrics/metrics.json'); path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(result, ensure_ascii=False, allow_nan=False), encoding='utf-8')
    print(f'test={len(rows)}, accuracy={result["accuracy"]:.4f}, macroF1={result["f1Macro"]:.4f}')
    return {'metrics': [{'path': path.as_posix()}]}
