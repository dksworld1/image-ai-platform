const assert = require('node:assert/strict')
const fs = require('node:fs')
const { test } = require('node:test')
const ts = require('typescript')
require.extensions['.ts'] = (module, filename) => module._compile(ts.transpileModule(fs.readFileSync(filename, 'utf8'), {
  compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS },
}).outputText, filename)
const { inferenceReady, inferenceRequest, isInferenceStage, inferenceDefinition } = require('../src/api/modelInference.ts')
test('스테이지의 가변 필수 입력과 선택 입력을 판정하고 이전 스테이지의 연결을 거부한다', () => {
  const stage = { inputs: [{ name: 'pictures', required: true }, { name: 'weights', required: true }, { name: 'truth', required: false }] }
  const inputs = { pictures: { datasetId: 'd', versionId: 'v5', kind: 'images' }, weights: { artifactId: 'trained-model' } }
  assert.equal(inferenceReady(undefined, {}), false)
  assert.equal(inferenceReady(stage, {}), false)
  assert.equal(inferenceReady(stage, inputs), true)
  assert.equal(inferenceReady(stage, { ...inputs, pictures: { datasetId: 'd', kind: 'images' } }), false)
  assert.equal(inferenceReady(stage, { ...inputs, weights: { artifactId: 'a', datasetId: 'd' } }), false)
  assert.equal(inferenceReady(stage, { ...inputs, truth: { datasetId: 'd', versionId: 'v5', kind: 'files' } }), true)
  assert.equal(inferenceReady({ inputs: [{ name: 'new-port', required: true }] }, inputs), false)
  assert.equal(inferenceReady({ inputs: [] }, {}), true)
})
test('추론 접수는 파이프라인 버전과 장치 및 이름별 입력을 전송하고 202를 처리한다', async t => {
  const body = { workspaceId: 'space', name: 'Inference', pipelineVersionId: 'pv', useGpu: true, inputs: { images: { datasetId: 'd', versionId: 'v', kind: 'both' }, model: { artifactId: 'a' } } }
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({ run: { runId: 'r', status: 'QUEUED' } }, { status: 202 }))
  assert.equal((await inferenceRequest('token', '/runs', undefined, body)).run.status, 'QUEUED')
  const [path, options] = fetch.mock.calls[0].arguments
  assert.equal(path, '/api/model-inference/runs'); assert.equal(options.method, 'POST')
  assert.equal(options.headers.Authorization, 'Bearer token'); assert.deepEqual(JSON.parse(options.body), body)
})
test('필수 포트 오류와 권한 오류를 사용자에게 전달한다', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({ message: '필수 입력 포트가 누락되었습니다: source' }, { status: 400 }))
  await assert.rejects(inferenceRequest('token', '/runs'), /source/)
  fetch.mock.mockImplementation(async () => new Response('', { status: 403 }))
  await assert.rejects(inferenceRequest('token', '/runs'), /워크스페이스 멤버십/)
})
test('평가 라벨은 고정 이미지 버전과 연관 라벨 버전을 함께 요구한다', () => {
  const stage = { inputs: [{ name: 'labels', required: true }] }
  assert.equal(inferenceReady(stage, { labels: { datasetId: 'd', versionId: 'v', kind: 'labels' } }), false)
  assert.equal(inferenceReady(stage, { labels: { datasetId: 'd', versionId: 'v', kind: 'labels', labelVersionId: 'l' } }), true)
  assert.equal(inferenceReady(stage, { labels: { artifactId: 'a', labelVersionId: 'l' } }), false)
})

test('추론 템플릿은 입력 순서와 무관하게 이미지와 모델을 연결하고 예측 결과를 노출한다', () => {
  const stage = { stageVersionId: 'infer-v1', name: '분류 추론', inputs: [{ portName: 'model' }, { portName: 'images' }], outputs: [{ portName: 'predictions' }] }
  assert.equal(isInferenceStage(stage), true)
  assert.equal(isInferenceStage({ ...stage, outputs: [{ portName: 'model' }] }), false)
  const graph = inferenceDefinition(stage)
  assert.equal(graph.stageNodes[0].stageVersionId, 'infer-v1')
  assert.deepEqual(graph.inputBindings, ['images', 'model'].map(name => ({ inputKey: name, targetStageNodeKey: 'infer', targetPort: name })))
  assert.equal(graph.outputs[0].sourcePort, 'predictions')
  assert.deepEqual(inferenceDefinition().inputs.map(i => i.name), ['images', 'model'])
})

test('공개된 추론 버전만 선택하고 추가 입력을 유지한다', async t => {
  const { publishedModelPipelines } = require('../src/api/modelTraining.ts')
  const versions = ['DRAFT', 'PUBLISHED', 'PUBLISHED'].map((status, i) => ({ status, pipelineVersionId: String(i) }))
  const responses = [[{ pipelineId: 'p' }], { version: versions[0], versions },
    { version: versions[1], definition: { inputs: [{ name: 'images' }, { name: 'labels' }], outputs: [{ name: 'model' }] } },
    { version: versions[2], definition: { inputs: [{ name: 'images' }, { name: 'model' }, { name: 'labels' }], outputs: [{ name: 'predictions' }] } }]
  t.mock.method(globalThis, 'fetch', async () => Response.json(responses.shift()))
  const choices = await publishedModelPipelines('token', 'space', new AbortController().signal, true)
  assert.deepEqual(choices.map(c => c.version.pipelineVersionId), ['2'])
  assert.equal(choices[0].definition.inputs.length, 3)
})
