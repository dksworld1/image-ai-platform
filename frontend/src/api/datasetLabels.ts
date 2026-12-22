import { authFetch } from '../authSession'
export type LabelVersion = {
  labelVersionId: string
  versionNumber: number
  name: string
  createdAt: string
}

export type LabelAssignment = { name: string; attributesJson: string | null }
export type LabelImage = { imageId: string; attributesJson: string | null; labels: LabelAssignment[] }
export type LabelAttribute = {
  name: string
  type: 'TEXT' | 'NUMBER' | 'SELECT' | 'BOOLEAN'
  options: string[]
  defaultValue: string | null
  required: boolean
}
export type LabelSettings = { displayName: string; color: string; description: string; attributes: LabelAttribute[] }
export type LabelDefinitions = { labels: string[]; settings?: Record<string, LabelSettings> }
export type LabelSnapshot = LabelDefinitions & { version: LabelVersion; images: LabelImage[]; labelSetId?: string | null }
type SnapshotFields = Omit<LabelSnapshot, 'version'>
type NewSnapshot = SnapshotFields & { name: string }
export type LabelSet = LabelDefinitions & { labelSetId: string; name: string }
type LabelSetFields = Omit<LabelSet, 'labelSetId'>

async function request<T>(path: string, token: string, signal?: AbortSignal, body?: SnapshotFields | NewSnapshot | LabelSetFields, method = body ? 'POST' : 'GET'): Promise<T> {
  const response = await authFetch(path, {
    method,
    headers: { Authorization: `Bearer ${token}`, ...(body ? { 'Content-Type': 'application/json' } : {}) },
    signal,
    body: body ? JSON.stringify(body) : undefined,
  })
  if (response.status === 400) throw new Error('라벨 이름, 이미지 매핑 또는 속성값을 확인해 주세요.')
  if (response.status === 401) throw new Error('로그인이 만료되었습니다. 다시 로그인해 주세요.')
  if (response.status === 403) throw new Error('라벨 버전에 대한 권한이 없습니다.')
  if (response.status === 404) throw new Error('데이터셋 버전 또는 라벨 버전을 찾을 수 없습니다.')
  if (response.status === 409) throw new Error('이 데이터셋에 같은 이름의 라벨셋이 있습니다.')
  if (!response.ok) throw new Error('라벨 버전 요청 결과를 확인할 수 없습니다.')
  return response.json()
}

const base = (datasetId: string, versionId: string) =>
  `/api/datasets/${encodeURIComponent(datasetId)}/versions/${encodeURIComponent(versionId)}/label-versions`

export function fetchLabelVersions(datasetId: string, versionId: string, token: string, signal: AbortSignal) {
  return request<LabelVersion[]>(base(datasetId, versionId), token, signal)
}

export function fetchLabelSnapshot(datasetId: string, versionId: string, labelVersionId: string, token: string, signal: AbortSignal) {
  return request<LabelSnapshot>(`${base(datasetId, versionId)}/${encodeURIComponent(labelVersionId)}`, token, signal)
}

export function createLabelSnapshot(datasetId: string, versionId: string, token: string, body: NewSnapshot) {
  return request<LabelVersion>(base(datasetId, versionId), token, undefined, body)
}

export function overwriteLabelSnapshot(datasetId: string, versionId: string, labelVersionId: string, token: string, body: SnapshotFields) {
  return request<LabelVersion>(`${base(datasetId, versionId)}/${encodeURIComponent(labelVersionId)}`, token, undefined, body, 'PUT')
}

export async function deleteLabelSnapshot(datasetId: string, versionId: string, labelVersionId: string, token: string): Promise<void> {
  const response = await authFetch(`${base(datasetId, versionId)}/${encodeURIComponent(labelVersionId)}`, {
    method: 'DELETE', headers: { Authorization: `Bearer ${token}` },
  })
  if (response.status === 401) throw new Error('로그인이 만료되었습니다. 다시 로그인해 주세요.')
  if (response.status === 403) throw new Error('라벨 버전을 삭제할 권한이 없습니다.')
  if (response.status === 404) throw new Error('삭제할 라벨 버전을 찾을 수 없습니다.')
  if (!response.ok) throw new Error('라벨 버전을 삭제하지 못했습니다.')
}

const labelSetsPath = (datasetId: string) => `/api/datasets/${encodeURIComponent(datasetId)}/label-sets`

export function fetchLabelSets(datasetId: string, token: string, signal?: AbortSignal) {
  return request<LabelSet[]>(labelSetsPath(datasetId), token, signal)
}

export function saveLabelSet(datasetId: string, token: string, body: LabelSetFields, id: string) {
  const path = labelSetsPath(datasetId)
  return id ? request<LabelSet>(`${path}/${encodeURIComponent(id)}`, token, undefined, body, 'PUT')
    : request<LabelSet>(path, token, undefined, body)
}
