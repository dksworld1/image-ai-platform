const assert = require('node:assert/strict')
const fs = require('node:fs')
const { test } = require('node:test')
const ts = require('typescript')
require.extensions['.ts'] = (module, filename) => module._compile(ts.transpileModule(fs.readFileSync(filename, 'utf8'), {
  compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS },
}).outputText, filename)
const { labelsComplete, isActiveTraining, trainingRequest } = require('../src/api/modelTraining.ts')

test('빈 이미지·부분 라벨은 실행 준비가 아니며 모든 이미지에 라벨이 있어야 한다', () => {
  const snapshot = images => ({ version: { labelVersionId: 'label' }, labels: ['normal'], images })
  assert.equal(labelsComplete(null, 2), false)
  assert.equal(labelsComplete(snapshot([]), 0), false)
  assert.equal(labelsComplete(snapshot([{ imageId: 'a', labels: [] }]), 1), false)
  assert.equal(labelsComplete(snapshot([{ imageId: 'a', labels: [{ name: 'normal' }] }]), 2), false)
  assert.equal(labelsComplete(snapshot([{ imageId: 'a', labels: [{ name: 'normal' }] }, { imageId: 'b', labels: [{ name: 'normal' }] }]), 2), true)
  assert.equal(isActiveTraining('QUEUED'), true); assert.equal(isActiveTraining('RUNNING'), true)
  assert.equal(isActiveTraining('SUCCEEDED'), false); assert.equal(isActiveTraining('FAILED'), false)
})
test('학습 접수는 고정 이미지·라벨·스테이지 버전을 전송하고 202 응답을 처리한다', async t => {
  const body = { workspaceId: 'space', name: 'Training', datasetId: 'dataset', datasetVersionId: 'v1', labelVersionId: 'label-v1', stageVersionId: 'stage-v2' }
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({ run: { runId: 'queued', status: 'QUEUED' } }, { status: 202 }))
  assert.equal((await trainingRequest('token', '/runs', undefined, body)).run.status, 'QUEUED')
  const [path, options] = fetch.mock.calls[0].arguments
  assert.equal(path, '/api/model-training/runs'); assert.equal(options.method, 'POST')
  assert.equal(options.headers.Authorization, 'Bearer token'); assert.deepEqual(JSON.parse(options.body), body)
})
test('서버 입력 검증과 권한 오류를 사용자에게 전달한다', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({ message: '모든 이미지의 라벨을 입력해 주세요.' }, { status: 400 }))
  await assert.rejects(trainingRequest('token', '/runs'), /모든 이미지/)
  fetch.mock.mockImplementation(async () => new Response('', { status: 403 }))
  await assert.rejects(trainingRequest('token', '/runs'), /워크스페이스 멤버십/)
})
