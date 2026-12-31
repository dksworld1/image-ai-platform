"""PyTorch로 다중 클래스 로지스틱 회귀를 학습하고 image-classifier/1로 내보낸다."""
import hashlib
import json
import random
from pathlib import Path

import torch
from PIL import Image, ImageOps


def run(inputs, *, parameters, work_directory):
    size = int(parameters.get('image_size', 16))
    fraction = float(parameters.get('validation_fraction', .2))
    seed = int(parameters.get('random_seed', 42))
    epochs = int(parameters.get('epochs', 100))
    rate = float(parameters.get('learning_rate', .03))
    device = parameters.get('device', 'cuda')
    if device not in ('cpu', 'cuda') or not 4 <= size <= 128 or not .1 <= fraction <= .5:
        raise ValueError('device(cpu/cuda), image_size(4~128), validation_fraction(0.1~0.5)을 확인하세요.')
    if not 1 <= epochs <= 10000 or not 0 < rate <= 1:
        raise ValueError('epochs(1~10000), learning_rate(0 초과 1 이하)를 확인하세요.')
    if device == 'cuda' and not torch.cuda.is_available():
        raise RuntimeError('device=cuda로 설정했지만 CUDA를 사용할 수 없습니다. CPU 실행 시 프로세서 설정에서 device를 cpu로 변경하세요. GPU 실행 시 GPU 할당과 PyTorch 설치를 확인하세요.')

    label_file = next(f for f in inputs['labels'] if f['internalName'] == 'labels.json')
    labels = json.loads(Path(label_file['path']).read_text(encoding='utf-8'))
    assignments = {}
    for row in labels['images']:
        if len(row['labels']) != 1 or row['imagePath'] in assignments:
            raise ValueError('이미지마다 정확히 하나의 라벨이 필요합니다.')
        assignments[row['imagePath']] = row['labels'][0]['name']

    groups, features, records, seen = {}, [], [], set()
    for item in inputs['images']:
        name, path = item['internalName'], Path(item['path'])
        if name not in assignments:
            raise ValueError('이미지 라벨 누락: ' + name)
        checksum = hashlib.sha256(path.read_bytes()).hexdigest()
        if checksum in seen:
            raise ValueError('중복 이미지 바이트를 제거한 뒤 학습하세요.')
        seen.add(checksum)
        groups.setdefault(assignments[name], []).append(len(records))
        records.append({'imagePath': name, 'checksum': checksum})
        with Image.open(path) as raw:
            image = ImageOps.exif_transpose(raw).convert('L').resize((size, size), Image.Resampling.BILINEAR)
            features.append(list(image.tobytes()))

    classes = sorted(groups)
    n = len(classes)
    if n < 2 or any(len(group) < 3 for group in groups.values()):
        raise ValueError('클래스는 2개 이상이며 클래스마다 이미지가 3개 이상 필요합니다.')
    rng = random.Random(seed)
    fit, validation = [], []
    targets = torch.empty(len(records), dtype=torch.long)
    for index, label in enumerate(classes):
        group = groups[label]
        targets[group] = index
        rng.shuffle(group)
        count = max(1, round(len(group) * fraction))
        validation.extend(group[:count])
        fit.extend(group[count:])

    torch.manual_seed(seed)
    x = torch.tensor(features, dtype=torch.float32, device=device) / 255.
    y = targets.to(device)
    classifier = torch.nn.Linear(size * size, n).to(device)
    optimizer = torch.optim.Adam(classifier.parameters(), lr=rate)
    train_x, train_y = x[fit], y[fit]
    for _ in range(epochs):
        optimizer.zero_grad()
        loss = torch.nn.functional.cross_entropy(classifier(train_x), train_y)
        loss.backward()
        optimizer.step()

    with torch.no_grad():
        predicted = classifier(x[validation]).argmax(dim=1)
        matrix = torch.bincount((y[validation] * n + predicted).cpu(), minlength=n*n).reshape(n, n)
        hits = matrix.diag()
        actual, assigned = matrix.sum(1), matrix.sum(0)
        metrics = {
            'schemaVersion': 1, 'task': 'image-classification', 'split': 'validation',
            'sampleCount': len(validation), 'classes': classes, 'confusionMatrix': matrix.tolist(),
            'accuracy': hits.sum().item() / len(validation),
            'precisionMacro': (hits / assigned.clamp_min(1)).mean().item(),
            'recallMacro': (hits / actual).mean().item(),
            'f1Macro': (2 * hits / (actual + assigned)).mean().item(),
        }
        weights, bias = classifier.weight, classifier.bias
        if n == 2:
            # 기존 추론기는 이진 분류 시 첫 클래스의 로짓을 0으로 둔다.
            weights, bias = weights[1:] - weights[:1], bias[1:] - bias[:1]

    model = {
        'schemaVersion': 1, 'format': 'image-classifier/1', 'algorithm': 'logistic-regression',
        'classes': classes, 'coefficients': weights.tolist(), 'intercepts': bias.tolist(),
        'preprocessing': {'width': size, 'height': size, 'mode': 'L', 'resampling': 'BILINEAR',
                          'scale': 255.0, 'exifTranspose': True},
        'training': {'datasetId': labels['datasetId'], 'datasetVersionId': labels['datasetVersionId'],
                     'labelVersion': labels['labelVersion'], 'randomSeed': seed, 'validationFraction': fraction,
                     'torchVersion': torch.__version__, 'device': device, 'epochs': epochs, 'learningRate': rate,
                     'fit': [records[i] for i in fit], 'validation': [records[i] for i in validation]},
        'metrics': metrics,
    }
    outputs = {}
    for port, content in [('model', model), ('metrics', metrics)]:
        relative = Path('outputs') / port / (port + '.json')
        path = Path(work_directory) / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(content, ensure_ascii=False, allow_nan=False), encoding='utf-8')
        outputs[port] = [{'path': relative.as_posix()}]
    print(f'device={device}, fit={len(fit)}, validation={len(validation)}, accuracy={metrics["accuracy"]:.4f}')
    return outputs
