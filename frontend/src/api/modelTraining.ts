import { authFetch } from '../authSession'
import type { LabelSnapshot } from './datasetLabels'
export type TrainingRequest = { workspaceId: string; name: string; datasetId: string; datasetVersionId: string; labelVersionId: string; stageVersionId: string; useGpu?: boolean | null }
export type TrainingRun = TrainingRequest & {
  runId: string; labelArtifactId: string; pipelineRunId: string | null; stageRunId: string | null; status: 'QUEUED' | 'PREPARING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED'
  error: string | null; startedAt: string | null; finishedAt: string | null; createdAt: string
}
export type TrainingItem = { run: TrainingRun; datasetName: string; datasetVersionNumber: number; labelName: string; labelVersionNumber: number; stageName: string; stageVersionNumber: number }
export type TrainingStage = { stageId: string; stageVersionId: string; name: string; versionNumber: number }
export type TrainingFile = { portName: string; artifactId: string; fileId: string; name: string; sizeBytes: number }
export type TrainingDetail = { item: TrainingItem; execution: null | { attempts: { attemptId: string; attemptNumber: number; status: string; stdoutText: string; stderrText: string; error: string | null }[] }; files: TrainingFile[] }
export const isActiveTraining = (status: string) => status === 'QUEUED' || status === 'PREPARING' || status === 'RUNNING'
export function labelsComplete(snapshot: LabelSnapshot | null, imageCount: number): boolean {
  return !!snapshot && imageCount > 0 && snapshot.images.length === imageCount && snapshot.images.every(image => image.labels.length > 0)
}
export async function trainingRequest<T>(token: string, path: string, signal?: AbortSignal, body?: TrainingRequest): Promise<T> {
  let response: Response
  try {
    response = await authFetch('/api/model-training' + path, { method: body ? 'POST' : 'GET', headers: { Authorization: `Bearer ${token}`, ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined, signal })
  } catch (reason) {
    if (signal?.aborted) throw reason
    throw new Error(body ? '접수 결과를 확인할 수 없습니다. 학습 이력을 확인한 뒤 다시 시도해 주세요.' : '서버에 연결할 수 없습니다.')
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
