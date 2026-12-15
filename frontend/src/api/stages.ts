import { authFetch } from '../authSession'
export type Position = { x: number; y: number }
export type Stage = { stageId: string; workspaceId: string; name: string; description: string | null }
export type Version = { stageVersionId: string; versionNo: number; status: 'DRAFT' | 'PUBLISHED'; revision: number }
export type Processor = {
  processorVersionId: string; processorId: string; name: string; versionNo: number; parameterDefaults: Record<string, unknown>
  inputs: { portId: string; portName: string; required: boolean }[]
  outputs: { portId: string; portName: string; required: boolean }[]
}
export type Definition = {
  schemaVersion: number; expectedRevision: number; viewport: Position & { zoom: number }
  inputs: { key: string; name: string; description: string | null; position: Position }[]
  processorNodes: { key: string; processorVersionId: string; label: string; position: Position; parameters: Record<string, unknown> }[]
  processorEdges: { sourceProcessorNodeKey: string; sourcePort: string; targetProcessorNodeKey: string; targetPort: string }[]
  inputBindings: { inputKey: string; targetProcessorNodeKey: string; targetPort: string }[]
  outputs: { name: string; sourceProcessorNodeKey: string; sourcePort: string; position: Position }[]
}
export type Detail = { stage: Stage; version: Version; versions: Version[]; canManage: boolean; definition: Definition }
export async function stageRequest<T>(token: string, path: string, method = 'GET', body?: unknown, signal?: AbortSignal): Promise<T> {
  let response: Response
  try {
    response = await authFetch('/api/stages' + path, { method, headers: { Authorization: `Bearer ${token}`, ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}) }, body: body !== undefined ? JSON.stringify(body) : undefined, signal })
  } catch (reason) {
    if (signal?.aborted) throw reason
    throw new Error(method === 'GET' ? '서버에 연결할 수 없습니다.' : '저장 결과를 확인할 수 없습니다. 다시 저장하기 전에 서버 내용을 불러와 확인해 주세요.')
  }
  if (response.status === 401) throw new Error('로그인이 만료되었습니다. 다시 로그인해 주세요.')
  if (response.status === 403) throw new Error('필요한 권한 또는 활성 워크스페이스 멤버십·관리 권한이 없습니다.')
  if (!response.ok) {
    const error = await response.json().catch(() => null) as { message?: string } | null
    throw new Error(error?.message ?? (response.status === 404 ? '스테이지 또는 버전을 찾을 수 없습니다.' : '요청을 처리하지 못했습니다. 다시 불러와 확인해 주세요.'))
  }
  return response.json() as Promise<T>
}
