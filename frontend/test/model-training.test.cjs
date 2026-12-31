const assert = require('node:assert/strict')
const fs = require('node:fs')
const { test } = require('node:test')
const ts = require('typescript')
require.extensions['.ts'] = (module, filename) => module._compile(ts.transpileModule(fs.readFileSync(filename, 'utf8'), {
  compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS },
}).outputText, filename)
const { publishedModelPipelines, isActiveTraining, trainingRequest, isTrainingStage, trainingDefinition } = require('../src/api/modelTraining.ts')

test('학습용 스테이지의 버전을 고정하고 images·labels와 모든 출력을 포트 이름으로 연결한다', () => {
  const stage = { stageVersionId: 'train-v2', name: '분류 학습', inputs: [{ portName: 'labels' }, { portName: 'images' }], outputs: [{ portName: 'metrics' }, { portName: 'model' }] }
  assert.equal(isTrainingStage(stage), true)
  assert.equal(isTrainingStage({ ...stage, inputs: [...stage.inputs, { portName: 'extra' }] }), false)
  assert.equal(isTrainingStage({ ...stage, outputs: [{ portName: 'metrics' }] }), false)
  const graph = trainingDefinition(stage)
  assert.equal(graph.stageNodes[0].stageVersionId, 'train-v2')
  assert.deepEqual(graph.inputBindings, ['images', 'labels'].map(name => ({ inputKey: name, targetStageNodeKey: 'train', targetPort: name })))
  assert.deepEqual(graph.outputs.map(o => [o.name, o.sourceStageNodeKey, o.sourcePort]), [['metrics', 'train', 'metrics'], ['model', 'train', 'model']])
  const manual = trainingDefinition()
  assert.deepEqual(manual.inputs.map(i => i.key), ['images', 'labels'])
  assert.deepEqual(manual.stageNodes, [])
  assert.deepEqual(manual.inputBindings, [])
})

test('학습 이력 진행 상태', () => {
  assert.equal(isActiveTraining('QUEUED'), true); assert.equal(isActiveTraining('RUNNING'), true)
  assert.equal(isActiveTraining('SUCCEEDED'), false); assert.equal(isActiveTraining('FAILED'), false)
})
test('최신 작성본을 제외하고 학습 가능한 공개 버전만 선택한다', async t => {
  const versions = ['DRAFT','PUBLISHED','PUBLISHED'].map((status,i)=>({status,pipelineVersionId:String(3-i)}))
  const responses = [[{pipelineId:'p'}], {version:versions[0],versions},
    {version:versions[1],definition:{inputs:[{name:'images'},{name:'labels'},{name:'validation'}],outputs:[{name:'model'}]}},
    {version:versions[2],definition:{inputs:[],outputs:[{name:'other'}]}}]
  t.mock.method(globalThis,'fetch',async ()=>Response.json(responses.shift()))
  const list=await publishedModelPipelines('token','space',new AbortController().signal)
  assert.deepEqual(list.map(d=>d.version.pipelineVersionId),['2'])
})
test('학습 접수는 파이프라인과 포트별 원본을 전송하고 학습 이력 ID를 받는다', async t => {
  const inputs = {
    images: {source:'dataset',datasetId:'d',versionId:'v',kind:'both'},
    labels: {source:'labels',datasetId:'d',versionId:'v',labelVersionId:'l'},
    validation: {source:'artifact',artifactId:'a'},
  }
  const body={workspaceId:'space',name:'mixed',pipelineVersionId:'pv',inputs,useGpu:false}
  const fetch=t.mock.method(globalThis,'fetch',async()=>Response.json({run:{runId:'id'}},{status:202}))
  assert.equal((await trainingRequest('token','/runs',undefined,body)).run.runId,'id')
  const [path,options]=fetch.mock.calls[0].arguments
  assert.equal(path,'/api/model-training/runs')
  assert.equal(options.method,'POST')
  assert.deepEqual(JSON.parse(options.body),body)
})
test('서버 입력 검증과 권한 오류를 사용자에게 전달한다', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => Response.json({ message: '모든 이미지의 라벨을 입력해 주세요.' }, { status: 400 }))
  await assert.rejects(trainingRequest('token', '/runs'), /모든 이미지/)
  fetch.mock.mockImplementation(async () => new Response('', { status: 403 }))
  await assert.rejects(trainingRequest('token', '/runs'), /워크스페이스 멤버십/)
})

test('아티팩트는 학습명과 원본 버전을 우선 표시하고 출처 미확인 항목도 구별한다', () => {
  const { artifactTitle } = require('../src/api/provenance.ts')
  assert.equal(artifactTitle({ trainingName: '숫자 학습', pipelineName: '분류', description: '스테이지 실행 출력' }), '숫자 학습')
  assert.equal(artifactTitle({ datasetName: '숫자', datasetVersionNo: 7, labelName: '정답', labelVersionNo: 3 }), '정답 v3')
  assert.equal(artifactTitle({ datasetName: '숫자', datasetVersionNo: 7 }), '숫자 v7')
  assert.equal(artifactTitle({ dataType: 'weights' }), 'weights')
})

test('실행 계통은 실제 시도 입출력을 따라 선택한 결과의 선행 분기만 한 번씩 표시한다', () => {
  const { indexTrace, portTitle } = require('../src/api/trainingLineage.ts')
  const ids = ['seed', 'left', 'right', 'unrelated', 'join']
  const port = (ownerId, output, portName, artifactId) => ({ ownerType: 'ATTEMPT', ownerId, output, portName, artifactId })
  const trace = indexTrace({
    stages: ['s1', 's2'].map(runId => ({ runId, stageId: 'shared-stage' })),
    processors: ids.map(runId => ({ runId, processorId: 'shared-processor', stageRunId: runId === 'join' ? 's2' : 's1' })),
    attempts: ids.map(processorRunId => ({ processorRunId, attemptId: processorRunId + '-ok' })),
    ports: [
      ...ids.map(id => port(id + '-ok', true, 'out', id)),
      port('seed-ok', false, 'source', 'dataset'),
      port('left-ok', false, 'x', 'seed'), port('right-ok', false, 'y', 'seed'),
      port('join-ok', false, 'first', 'left'), port('join-ok', false, 'second', 'right'),
      { ownerType: 'PIPELINE', ownerId: 'pipeline', output: true, portName: 'model', artifactId: 'join' },
    ],
    artifacts: [
      { artifactId: 'dataset', originType: 'DATASET_VERSION', datasetName: '숫자', datasetVersionNo: 3 },
      { artifactId: 'left', originType: 'PROCESSOR_OUTPUT', fileName: 'features.json', dataType: 'json' },
    ],
  })
  const steps = id => trace.ancestry(id).map(step => step.output.artifactId)
  assert.deepEqual(steps('join'), ['seed', 'left', 'right', 'join'])
  assert.deepEqual(steps('right'), ['seed', 'right'])
  assert.deepEqual(steps('dataset'), [])
  assert.equal(trace.producer('join').stage.order, 2)
  assert.equal(trace.producer('left').stage.order, 1)
  assert.equal(portTitle(trace.artifacts.get('dataset')), '숫자 v3')
  assert.equal(portTitle(trace.artifacts.get('left')), 'features.json')
})
