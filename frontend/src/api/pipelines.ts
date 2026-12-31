import { authFetch } from '../authSession'
export type Position = { x: number; y: number }
export type Pipeline = { pipelineId: string; workspaceId: string; name: string; description: string | null }
export type Version = { pipelineVersionId: string; versionNo: number; description: string | null; status: 'DRAFT' | 'PUBLISHED'; revision: number }
export type Stage = {
  stageVersionId: string; stageId: string; name: string; versionNo: number
  inputs: { portId: string; portName: string; required: boolean }[]
  outputs: { portId: string; portName: string; required: boolean }[]
}
export type Definition = {
  schemaVersion: number; versionDescription?: string | null; expectedRevision: number; viewport: Position & { zoom: number }
  inputs: { key: string; name: string; description: string | null; position: Position }[]
  stageNodes: { key: string; stageVersionId: string; label: string; position: Position }[]
  stageEdges: { sourceStageNodeKey: string; sourcePort: string; targetStageNodeKey: string; targetPort: string }[]
  inputBindings: { inputKey: string; targetStageNodeKey: string; targetPort: string }[]
  outputs: { name: string; sourceStageNodeKey: string; sourcePort: string; position: Position }[]
}
export type Detail = { pipeline: Pipeline; version: Version; versions: Version[]; canManage: boolean; definition: Definition }
export type PipelineRunDetail = {
  run: { pipelineRunId: string; useGpu: boolean | null; pipelineVersionId: string; workspaceId: string; status: 'RUNNING' | 'SUCCEEDED' | 'FAILED'; error: string | null; startedAt: string; finishedAt: string | null }
  inputs: { pipelineRunInputId: string; pipelineInputId: string; artifactId: string }[]
  stages: { stageNodeId: string; runId: string; status: 'RUNNING' | 'SUCCEEDED' | 'FAILED'; error: string | null }[]
  outputs: { pipelineRunOutputId: string; pipelineOutputId: string; artifactId: string }[]
}
export function startPipelineRun(token: string, pipelineId: string, versionId: string, inputs: Record<string, string>, useGpu?: boolean | null) {
  return pipelineRequest<PipelineRunDetail>(token, `/${encodeURIComponent(pipelineId)}/versions/${encodeURIComponent(versionId)}/runs`, 'POST', { inputs, useGpu })
}
export function getPipelineRun(token: string, runId: string, signal?: AbortSignal) {
  return pipelineRequest<PipelineRunDetail>(token, `/runs/${encodeURIComponent(runId)}`, 'GET', undefined, signal)
}
export async function pipelineRequest<T>(token: string, path: string, method = 'GET', body?: unknown, signal?: AbortSignal): Promise<T> {
  let response: Response
  try {
    response = await authFetch('/api/pipelines' + path, { method, headers: { Authorization: `Bearer ${token}`, ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}) }, body: body !== undefined ? JSON.stringify(body) : undefined, signal })
  } catch (reason) {
    if (signal?.aborted) throw reason
    throw new Error(method === 'GET' ? '서버에 연결할 수 없습니다.' : '저장 결과를 확인할 수 없습니다. 다시 저장하기 전에 서버 내용을 불러와 확인해 주세요.')
  }
  if (response.status === 401) throw new Error('로그인이 만료되었습니다. 다시 로그인해 주세요.')
  if (response.status === 403) throw new Error('필요한 권한 또는 활성 워크스페이스 멤버십·관리 권한이 없습니다.')
  if (!response.ok) {
    const error = await response.json().catch(() => null) as { message?: string } | null
    throw new Error(error?.message ?? (response.status === 404 ? '파이프라인 또는 버전을 찾을 수 없습니다.' : '요청을 처리하지 못했습니다. 다시 불러와 확인해 주세요.'))
  }
  return response.json() as Promise<T>
}

export function modelDefinition(key: 'train' | 'infer', inputs: string[], stage?: Stage): Definition {
  return {
    schemaVersion: 1, expectedRevision: 0, viewport: { x: 0, y: 0, zoom: 1 },
    inputs: inputs.map((name, i) => ({ key: name, name, description: null, position: { x: 40, y: 60 + i * 160 } })),
    stageNodes: stage ? [{ key, stageVersionId: stage.stageVersionId, label: stage.name, position: { x: 360, y: 100 } }] : [],
    stageEdges: [],
    inputBindings: stage ? inputs.map(name => ({ inputKey: name, targetStageNodeKey: key, targetPort: name })) : [],
    outputs: stage ? stage.outputs.map(({ portName }, i) => ({
      name: portName, sourceStageNodeKey: key, sourcePort: portName, position: { x: 720, y: 60 + i * 150 },
    })) : [],
  }
}
