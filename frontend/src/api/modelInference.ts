import type { TrainingFile } from './modelTraining'
export type InputRef = { artifactId?: string; datasetId?: string; versionId?: string; kind?: 'images' | 'files' }
export type InferencePort = { name: string; description: string | null; required: boolean }
export type InferenceStage = { stageId: string; stageVersionId: string; name: string; versionNumber: number; inputs: InferencePort[] }
export type InferenceRequest = { workspaceId: string; name: string; stageVersionId: string; inputs: Record<string, InputRef> }
export type InferenceRun = { runId: string; workspaceId: string; name: string; stageVersionId: string; stageRunId: string | null; status: string; error: string | null; startedAt: string | null; finishedAt: string | null; createdAt: string }
export type InferenceItem = { run: InferenceRun; stageName: string; stageVersionNumber: number }
export type InferenceArtifact = { artifactId: string; dataType: string; description: string | null; createdAt: string }
export type InferenceDetail = { item: InferenceItem; inputs: (InputRef & { portName: string; displayName: string })[]; execution: null | { attempts: { attemptId: string; status: string; stdoutText: string; stderrText: string; error: string | null }[] }; files: TrainingFile[] }
export function inferenceReady(stage: InferenceStage | undefined, inputs: Record<string, InputRef>): boolean {
  if (!stage || Object.keys(inputs).some(name => !stage.inputs.some(port => port.name === name))) return false
  return stage.inputs.every(port => {
    const ref = inputs[port.name]
    if (!ref) return !port.required
    return ref.artifactId ? !ref.datasetId && !ref.versionId && !ref.kind : !!ref.datasetId && !!ref.versionId && (ref.kind === 'images' || ref.kind === 'files')
  })
}
export async function inferenceRequest<T>(token: string, path: string, signal?: AbortSignal, body?: InferenceRequest): Promise<T> {
  let response: Response
  try {
    response = await fetch('/api/model-inference' + path, { method: body ? 'POST' : 'GET', headers: { Authorization: `Bearer ${token}`, ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined, signal })
  } catch (reason) {
    if (signal?.aborted) throw reason
    throw new Error(body ? '접수 결과를 확인할 수 없습니다. 추론 이력을 확인한 뒤 다시 시도해 주세요.' : '서버에 연결할 수 없습니다.')
  }
  if (response.status === 401) throw new Error('로그인이 만료되었습니다. 다시 로그인해 주세요.')
  if (response.status === 403) throw new Error('모델 추론·입력 데이터 조회·스테이지 실행 권한과 활성 워크스페이스 멤버십을 확인해 주세요.')
  if (!response.ok) {
    const error = await response.json().catch(() => null) as { message?: string } | null
    throw new Error(error?.message ?? '추론 요청을 처리하지 못했습니다.')
  }
  return response.json() as Promise<T>
}
export async function downloadInferenceFile(token: string, runId: string, file: TrainingFile): Promise<void> {
  const response = await fetch(`/api/model-inference/runs/${encodeURIComponent(runId)}/artifacts/${encodeURIComponent(file.artifactId)}/files/${encodeURIComponent(file.fileId)}`, { headers: { Authorization: `Bearer ${token}` } })
  if (!response.ok) throw new Error('추론 산출물을 내려받지 못했습니다. 권한과 연결을 확인해 주세요.')
  const url = URL.createObjectURL(await response.blob()); const anchor = document.createElement('a')
  anchor.href = url; anchor.download = file.name; anchor.click(); setTimeout(() => URL.revokeObjectURL(url), 1000)
}
