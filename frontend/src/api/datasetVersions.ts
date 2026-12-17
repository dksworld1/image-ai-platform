import { authFetch } from '../authSession'
import type { ImageDatasetTarget } from './images'

export type VersionDescription = { additionalDescription: string | null; updatedAt: string; updatedBy: string }
export type DatasetVersion = VersionDescription & {
  versionId: string; datasetId: string; versionNumber: number; name: string; description: string | null; changeNote: string | null
  imageCount: number; fileCount: number; createdAt: string; createdBy: string
  creatorUserId: string | null; creatorUsername: string | null
}
export type DatasetVersionEntry = VersionDescription & {
  kind: 'images' | 'files'; entryId: string; originalFilename: string; description: string | null
  mediaType: string; sizeBytes: number; versionCount: number; sourceCreatedAt: string; sourceCreatedBy: string
}
export type DatasetVersionDraft = {
  draftId: string; datasetId: string; workingDatasetId: string; baseVersionId: string | null; name: string; changeNote: string | null
  createdAt: string; updatedAt: string; createdBy: string; updatedBy: string
  imageCount: number; fileCount: number; creatorUserId: string | null; creatorUsername: string | null
  baseVersionNumber: number | null
}
async function request(path: string, token: string, signal?: AbortSignal, changeNote?: string): Promise<Response> {
  const creating = changeNote !== undefined
  let response: Response
  try {
    response = await authFetch(path, {
      method: creating ? 'POST' : 'GET', headers: { Authorization: `Bearer ${token}`, ...(creating ? { 'Content-Type': 'application/json' } : {}) },
      body: creating ? JSON.stringify({ changeNote }) : undefined, signal,
    })
  } catch (reason) {
    if (signal?.aborted) throw reason
    throw new Error(creating ? '생성 결과를 확인할 수 없습니다. 편집본을 다시 만들기 전에 목록을 새로고침해 확인해 주세요.' : '서버에 연결할 수 없습니다. 다시 시도해 주세요.')
  }
  if (response.status === 400) throw new Error('변경 설명은 2,000자 이내로 입력해 주세요.')
  if (response.status === 401) throw new Error('로그인이 만료되었습니다. 다시 로그인해 주세요.')
  if (response.status === 403) throw new Error(creating ? '버전 생성 권한이 없거나 이 데이터셋의 관리자가 아닙니다. 활성 워크스페이스 멤버십도 확인해 주세요.' : '버전 조회 권한이 없거나 활성 워크스페이스 멤버가 아닙니다.')
  if (response.status === 409 && creating) throw new Error('이미 버전이나 편집본이 있습니다. 목록을 새로고침해 주세요.')
  if (response.status === 404) throw new Error('이 버전 또는 버전에 포함된 파일을 찾을 수 없습니다.')
  if (!response.ok) throw new Error(creating ? '생성 결과를 확인할 수 없습니다. 목록을 새로고침해 확인해 주세요.' : '버전 정보를 불러오지 못했습니다. 다시 시도해 주세요.')
  return response
}
const base = (datasetId: string) => `/api/datasets/${encodeURIComponent(datasetId)}/versions`
export async function deleteDatasetVersion(datasetId: string, id: string, draft: boolean, token: string, signal: AbortSignal): Promise<void> {
  const path = `${base(datasetId)}${draft ? '/drafts' : ''}/${encodeURIComponent(id)}`
  const response = await authFetch(path, { method: 'DELETE', headers: { Authorization: `Bearer ${token}` }, signal })
  if (response.status === 401) throw new Error('로그인이 만료되었습니다. 다시 로그인해 주세요.')
  if (response.status === 403) throw new Error('버전을 삭제할 권한이 없습니다.')
  if (response.status === 404) throw new Error('삭제 대상을 찾을 수 없습니다. 목록을 새로고침해 주세요.')
  if (!response.ok) throw new Error('삭제 결과를 확인할 수 없습니다. 목록을 새로고침해 주세요.')
}
export async function fetchVersionTargets(token: string, signal?: AbortSignal): Promise<ImageDatasetTarget[]> {
  return (await request('/api/datasets/version-targets', token, signal)).json()
}
export async function fetchDatasetVersions(datasetId: string, token: string, signal?: AbortSignal): Promise<DatasetVersion[]> {
  return (await request(base(datasetId), token, signal)).json()
}
export async function fetchDatasetVersionDrafts(datasetId: string, token: string, signal: AbortSignal): Promise<DatasetVersionDraft[]> {
  return (await request(`${base(datasetId)}/drafts`, token, signal)).json()
}
async function writeDraft<T>(path: string, method: 'POST' | 'PUT', body: object, token: string, signal: AbortSignal): Promise<T> {
  const response = await authFetch(path, {
    method, headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(body), signal,
  })
  if (response.status === 409) throw new Error('기준 버전의 파일을 확인할 수 없습니다.')
  if (!response.ok) throw new Error('편집본 요청을 완료하지 못했습니다. 권한과 편집본 상태를 확인해 주세요.')
  return response.json()
}
export function startDatasetVersionDraft(datasetId: string, versionId: string, token: string, signal: AbortSignal): Promise<DatasetVersionDraft> {
  return writeDraft(`${base(datasetId)}/${encodeURIComponent(versionId)}/drafts`, 'POST', {}, token, signal)
}
export function saveDatasetVersionDraft(datasetId: string, draftId: string, name: string, changeNote: string, token: string, signal: AbortSignal): Promise<DatasetVersionDraft> {
  return writeDraft(`${base(datasetId)}/drafts/${encodeURIComponent(draftId)}`, 'PUT', { name, changeNote }, token, signal)
}
export function publishDatasetVersionDraft(datasetId: string, draftId: string, changeNote: string, token: string, signal: AbortSignal): Promise<DatasetVersion> {
  return writeDraft(`${base(datasetId)}/drafts/${encodeURIComponent(draftId)}/publish`, 'POST', { changeNote }, token, signal)
}

export async function startInitialDatasetDraft(datasetId: string, changeNote: string, token: string, signal?: AbortSignal): Promise<DatasetVersionDraft> {
  return (await request(base(datasetId) + '/drafts', token, signal, changeNote)).json()
}
export async function fetchVersionEntries(datasetId: string, versionId: string, token: string, signal?: AbortSignal): Promise<DatasetVersionEntry[]> {
  return (await request(`${base(datasetId)}/${encodeURIComponent(versionId)}/entries`, token, signal)).json()
}
export async function saveVersionDescription(datasetId: string, versionId: string, entry: DatasetVersionEntry | undefined,
  additionalDescription: string, updatedAt: string, token: string): Promise<VersionDescription | null> {
  const item = entry ? `/${entry.kind}/${encodeURIComponent(entry.entryId)}` : ''
  const response = await authFetch(`${base(datasetId)}/${encodeURIComponent(versionId)}${item}/additional-description`, {
    method: 'PUT', headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify({ additionalDescription, updatedAt }),
  })
  if (response.status === 409) return null
  if (response.status === 403) throw new Error('추가 설명을 수정할 권한이 없습니다.')
  if (response.status === 404) throw new Error('버전 또는 파일을 찾을 수 없습니다. 새로고침해 주세요.')
  if (!response.ok) throw new Error('추가 설명을 저장하지 못했습니다. 다시 시도해 주세요.')
  return response.json()
}
export async function fetchVersionContent(datasetId: string, versionId: string, entry: Pick<DatasetVersionEntry, 'kind' | 'entryId'>, token: string, signal?: AbortSignal): Promise<Blob> {
  return (await request(`${base(datasetId)}/${encodeURIComponent(versionId)}/${entry.kind}/${encodeURIComponent(entry.entryId)}/content`, token, signal)).blob()
}
export async function fetchVersionThumbnail(datasetId: string, versionId: string, imageId: string, token: string, signal: AbortSignal): Promise<Blob> {
  return (await request(`${base(datasetId)}/${encodeURIComponent(versionId)}/images/${encodeURIComponent(imageId)}/thumbnail`, token, signal)).blob()
}
