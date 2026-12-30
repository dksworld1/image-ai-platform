import { authFetch } from '../authSession'
import { pipelineRequest, type Definition, type Detail, type Pipeline, type Stage } from './pipelines'
export type TrainingSource =
  | { source: 'artifact'; artifactId: string }
  | { source: 'dataset'; datasetId: string; versionId: string; kind: 'images' | 'files' | 'both' }
  | { source: 'labels'; datasetId: string; versionId: string; labelVersionId: string }
export type TrainingRequest = { workspaceId: string; name: string; pipelineVersionId: string; inputs: Record<string, TrainingSource>; useGpu: boolean | null }
export type TrainingRun = {
  workspaceId: string; name: string; pipelineVersionId: string | null; useGpu: boolean | null
  runId: string; labelArtifactId: string | null; pipelineRunId: string | null; stageRunId: string | null; status: 'QUEUED' | 'PREPARING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED'
  error: string | null; startedAt: string | null; finishedAt: string | null; createdAt: string
}
export type TrainingItem = { run: TrainingRun; datasetName: string | null; datasetVersionNumber: number | null; labelName: string | null; labelVersionNumber: number | null; stageName: string; stageVersionNumber: number; pipelineName: string | null; pipelineVersionNumber: number | null }

const trainingInputs = ['images', 'labels']
export function hasTrainingInputs(inputs: string[]) {
  return trainingInputs.every(name => inputs.includes(name))
}
export function isTrainingStage(stage: Stage) {
  return stage.inputs.length === trainingInputs.length && hasTrainingInputs(stage.inputs.map(p => p.portName)) && stage.outputs.some(p => p.portName === 'model')
}
export function trainingDefinition(stage?: Stage): Definition {
  return {
    schemaVersion: 1, expectedRevision: 0, viewport: { x: 0, y: 0, zoom: 1 },
    inputs: trainingInputs.map((name, i) => ({ key: name, name, description: null, position: { x: 40, y: 60 + i * 160 } })),
    stageNodes: stage ? [{ key: 'train', stageVersionId: stage.stageVersionId, label: stage.name, position: { x: 360, y: 100 } }] : [],
    stageEdges: [],
    inputBindings: stage ? trainingInputs.map(name => ({ inputKey: name, targetStageNodeKey: 'train', targetPort: name })) : [],
    outputs: stage ? stage.outputs.map(({ portName }, i) => ({
      name: portName, sourceStageNodeKey: 'train', sourcePort: portName, position: { x: 720, y: 60 + i * 150 },
    })) : [],
  }
}
export type TrainingFile = { portName: string; artifactId: string; fileId: string; name: string; sizeBytes: number }
export type TrainingDetail = { item: TrainingItem; inputs: (TrainingSource & { portName: string; artifactId: string | null })[]; execution: null | { attempts: { attemptId: string; attemptNumber: number; status: string; stdoutText: string; stderrText: string; error: string | null }[] }; files: TrainingFile[] }
export const isActiveTraining = (status: string) => status === 'QUEUED' || status === 'PREPARING' || status === 'RUNNING'
export async function publishedTrainingPipelines(token: string, workspaceId: string, signal: AbortSignal) {
  const get = <T,>(path: string) => pipelineRequest<T>(token, path, 'GET', undefined, signal)
  const list = await get<Pipeline[]>('?workspaceId=' + encodeURIComponent(workspaceId))
  const choices: Detail[] = []
  for (const pipeline of list) {
    const path = '/' + encodeURIComponent(pipeline.pipelineId)
    const latest = await get<Detail>(path)
    for (const version of latest.versions) {
      if (version.status !== 'PUBLISHED') continue
      const detail = version.pipelineVersionId === latest.version.pipelineVersionId ? latest
        : await get<Detail>(path + '/versions/' + encodeURIComponent(version.pipelineVersionId))
      if (hasTrainingInputs(detail.definition.inputs.map(i => i.name)) && detail.definition.outputs.some(o => o.name === 'model')) choices.push(detail)
    }
  }
  return choices
}
export async function trainingRequest<T>(token: string, path: string, signal?: AbortSignal, body?: TrainingRequest): Promise<T> {
  let response: Response
  try {
    response = await authFetch('/api/model-training' + path, { method: body ? 'POST' : 'GET', headers: { Authorization: `Bearer ${token}`, ...(body ? { 'Content-Type': 'application/json' } : {}) }, signal, body: body && JSON.stringify(body) })
  } catch (reason) {
    if (signal?.aborted) throw reason
    throw new Error(body ? '접수 결과를 확인할 수 없습니다. 다시 실행하기 전에 학습 이력을 확인하세요.' : '서버에 연결할 수 없습니다.')
  }
  if (response.status === 401) throw new Error('로그인이 만료되었습니다. 다시 로그인해 주세요.')
  if (response.status === 403) throw new Error('모델 학습·데이터 조회·스테이지 실행 권한과 활성 워크스페이스 멤버십을 확인해 주세요.')
  if (!response.ok) {
    const error = await response.json().catch(() => null) as { message?: string } | null
    throw new Error(error?.message ?? '학습 요청을 처리하지 못했습니다.')
  }
  return response.json() as Promise<T>
}
export async function downloadTrainingFile(token: string, runId: string, file: TrainingFile): Promise<void> {
  const response = await authFetch(`/api/model-training/runs/${encodeURIComponent(runId)}/artifacts/${encodeURIComponent(file.artifactId)}/files/${encodeURIComponent(file.fileId)}`, { headers: { Authorization: `Bearer ${token}` } })
  if (!response.ok) throw new Error('학습 산출물을 내려받지 못했습니다. 권한과 연결을 확인해 주세요.')
  const url = URL.createObjectURL(await response.blob()); const anchor = document.createElement('a')
  anchor.href = url; anchor.download = file.name; anchor.click(); setTimeout(() => URL.revokeObjectURL(url), 1000)
}
