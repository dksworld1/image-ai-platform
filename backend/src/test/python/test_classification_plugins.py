import contextlib
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import tempfile
import unittest
from collect_digits import collect

ROOT = Path(__file__).resolve().parents[3]


def plugin(action):
    spec = importlib.util.spec_from_file_location('classification_' + action, ROOT / 'plugins/local' / f'image-classification-{action}-v1/processor.py')
    module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module)
    return module


@contextlib.contextmanager
def directory(path):
    old = Path.cwd(); os.chdir(path)
    try:
        yield
    finally:
        os.chdir(old)


class ClassificationPluginsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.data = ROOT / 'target/ml-digits'; cls.collection = collect(cls.data)

    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(); self.addCleanup(self.temporary.cleanup)
        self.work = Path(self.temporary.name)

    def images(self, split):
        return [{'internalName': row['imagePath'], 'path': str(self.data / row['path'])} for row in self.collection[split]]

    def labels(self, split):
        path = self.work / f'{split}-labels.json'
        path.write_text(json.dumps({'datasetId': split, 'datasetVersionId': split + '-v1', 'labelVersion': {'labelVersionId': split + '-labels'},
            'images': [{'imagePath': row['imagePath'], 'checksum': row['checksum'], 'labels': [{'name': row['label']}]} for row in self.collection[split]]}))
        return [{'internalName': 'labels.json', 'path': str(path)}]

    def execute(self, action, inputs):
        work = self.work / action; work.mkdir(exist_ok=True)
        with directory(work):
            result = plugin(action).run(inputs, parameters={}, work_directory=str(work))
        return {key: [{'internalName': Path(item['path']).name, 'path': str(work / item['path'])} for item in value] for key, value in result.items()}

    def train(self):
        return self.execute('train', {'images': self.images('train'), 'labels': self.labels('train')})

    def test_real_training_reload_inference_and_independent_evaluation(self):
        trained = self.train(); model = json.loads(Path(trained['model'][0]['path']).read_text())
        self.assertEqual(len(model['training']['fit']), 240); self.assertEqual(len(model['training']['validation']), 60)
        self.assertEqual(model['classes'], [str(i) for i in range(10)])
        predicted = self.execute('infer', {'images': self.images('test'), 'model': trained['model']})
        rows = json.loads(Path(predicted['predictions'][0]['path']).read_text())['images']; self.assertEqual(len(rows), 100)
        self.assertTrue(all(row['status'] == 'SUCCEEDED' and 0 <= row['confidence'] <= 1 for row in rows))
        evaluated = self.execute('evaluate', {'predictions': predicted['predictions'], 'labels': self.labels('test'), 'model': trained['model']})
        metrics = json.loads(Path(evaluated['metrics'][0]['path']).read_text()); self.assertEqual(metrics['sampleCount'], 100)
        self.assertEqual(sum(map(sum, metrics['confusionMatrix'])), 100); self.assertGreater(metrics['accuracy'], .7)
        print('REAL DIGITS:', json.dumps({k: metrics[k] for k in ['accuracy', 'precisionMacro', 'recallMacro', 'f1Macro']}))

    def test_evaluation_rejects_seen_images_and_wrong_label_contents(self):
        trained = self.train(); predicted = self.execute('infer', {'images': self.images('train'), 'model': trained['model']})
        with self.assertRaisesRegex(ValueError, '학습/검증'):
            self.execute('evaluate', {'predictions': predicted['predictions'], 'labels': self.labels('train'), 'model': trained['model']})
        predicted = self.execute('infer', {'images': self.images('test'), 'model': trained['model']}); labels = self.labels('test')
        path = Path(labels[0]['path']); value = json.loads(path.read_text()); value['images'][0]['checksum'] = 'incorrect'; path.write_text(json.dumps(value))
        with self.assertRaisesRegex(ValueError, '내용이 다릅니다'):
            self.execute('evaluate', {'predictions': predicted['predictions'], 'labels': labels, 'model': trained['model']})

    def test_image_failure_is_recorded_without_dropping_other_predictions(self):
        trained = self.train(); bad = self.work / 'broken.png'; bad.write_text('invalid image')
        output = self.execute('infer', {'images': [self.images('test')[0], {'internalName': 'broken.png', 'path': str(bad)}], 'model': trained['model']})
        rows = json.loads(Path(output['predictions'][0]['path']).read_text())['images']
        self.assertEqual([row['status'] for row in rows], ['SUCCEEDED', 'FAILED'])

    def test_binary_class_model_reloads_and_wrong_model_is_rejected(self):
        train = [item for item in self.images('train') if item['internalName'].startswith(('0-', '1-'))]
        test = [item for item in self.images('test') if item['internalName'].startswith(('0-', '1-'))]
        trained = self.execute('train', {'images': train, 'labels': self.labels('train')})
        output = self.execute('infer', {'images': test, 'model': trained['model']})
        rows = json.loads(Path(output['predictions'][0]['path']).read_text())['images']
        self.assertEqual(len(rows), 20)
        self.assertTrue(all(row['predictedClass'] == row['imagePath'][0] for row in rows))
        model_file = Path(trained['model'][0]['path']); model = json.loads(model_file.read_text()); model['intercepts'][0] += .1; model_file.write_text(json.dumps(model))
        with self.assertRaisesRegex(ValueError, '평가 모델이 다릅니다'):
            self.execute('evaluate', {'predictions': output['predictions'], 'labels': self.labels('test'), 'model': trained['model']})

    def test_training_rejects_multiple_labels_and_duplicate_pixels(self):
        labels = self.labels('train'); path = Path(labels[0]['path']); value = json.loads(path.read_text()); value['images'][0]['labels'].append({'name': 'other'}); path.write_text(json.dumps(value))
        with self.assertRaisesRegex(ValueError, '정확히 하나'):
            self.execute('train', {'images': self.images('train'), 'labels': labels})
        with self.assertRaisesRegex(ValueError, '중복 이미지'):
            self.execute('train', {'images': self.images('train') + [self.images('train')[0]], 'labels': self.labels('train')})


if __name__ == '__main__':
    unittest.main()
