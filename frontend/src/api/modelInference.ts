import { modelDefinition, type Stage } from './pipelines'
import { authFetch } from '../authSession'
import type { TrainingFile } from './modelTraining'
export type InputRef = { artifactId?: string; datasetId?: string; versionId?: string; kind?: 'images' | 'files' | 'both' | 'labels'; labelVersionId?: string }
export type InferencePort = { name: string; description: string | null; required: boolean }
export type InferenceStage = { stageId: string; stageVersionId: string; name: string; versionNumber: number; inputs: InferencePort[] }
export type InferenceRequest = { workspaceId: string; name: string; pipelineVersionId: string; useGpu: boolean | null; inputs: Record<string, InputRef> }
export type InferenceRun = { runId: string; workspaceId: string; name: string; pipelineVersionId: string | null; pipelineRunId: string | null; useGpu: boolean | null; stageVersionId: string; stageRunId: string | null; status: string; error: string | null; startedAt: string | null; finishedAt: string | null; createdAt: string }
export type InferenceItem = { run: InferenceRun; pipelineName: string | null; pipelineVersionNumber: number | null; stageName: string; stageVersionNumber: number }
export type InferenceArtifact = { artifactId: string; dataType: string; description: string | null; createdAt: string }
export type InferenceDetail = { inputArtifacts?: Record<string, string>; item: InferenceItem; inputs: (InputRef & { portName: string; displayName: string })[]; execution: null | { attempts: { attemptId: string; status: string; stdoutText: string; stderrText: string; error: string | null }[] }; files: TrainingFile[] }
export function inferenceReady(stage: InferenceStage | undefined, inputs: Record<string, InputRef>): boolean {
  if (!stage || Object.keys(inputs).some(name => !stage.inputs.some(port => port.name === name))) return false
  return stage.inputs.every(port => {
    const ref = inputs[port.name]
    if (!ref) return !port.required
    return ref.artifactId ? !ref.datasetId && !ref.versionId && !ref.kind && !ref.labelVersionId : !!ref.datasetId && !!ref.versionId && (ref.kind === 'labels' ? !!ref.labelVersionId : !ref.labelVersionId && (ref.kind === 'images' || ref.kind === 'files'))
  })
}
export async function inferenceRequest<T>(token: string, path: string, signal?: AbortSignal, body?: InferenceRequest): Promise<T> {
  let response: Response
  try {
    response = await authFetch('/api/model-inference' + path, { method: body ? 'POST' : 'GET', headers: { Authorization: `Bearer ${token}`, ...(body ? { 'Content-Type': 'application/json' } : {}) }, body: body ? JSON.stringify(body) : undefined, signal })
  } catch (reason) {
    if (signal?.aborted) throw reason
    throw new Error(body ? '접수 결과를 확인할 수 없습니다. 추론 이력을 확인한 뒤 다시 시도해 주세요.' : '서버에 연결할 수 없습니다.')
  }
  if (response.status === 401) throw new Error('로그인이 만료되었습니다. 다시 로그인해 주세요.')
  if (response.status === 403) throw new Error('모델 추론·파이프라인 조회·입력 데이터 조회·스테이지 실행 권한과 활성 워크스페이스 멤버십을 확인해 주세요.')
  if (!response.ok) {
    const error = await response.json().catch(() => null) as { message?: string } | null
    throw new Error(error?.message ?? '추론 요청을 처리하지 못했습니다.')
  }
  return response.json() as Promise<T>
}
export async function downloadInferenceFile(token: string, runId: string, file: TrainingFile): Promise<void> {
  const response = await authFetch(`/api/model-inference/runs/${encodeURIComponent(runId)}/artifacts/${encodeURIComponent(file.artifactId)}/files/${encodeURIComponent(file.fileId)}`, { headers: { Authorization: `Bearer ${token}` } })
  if (!response.ok) throw new Error('추론 산출물을 내려받지 못했습니다. 권한과 연결을 확인해 주세요.')
  const url = URL.createObjectURL(await response.blob()); const anchor = document.createElement('a')
  anchor.href = url; anchor.download = file.name; anchor.click(); setTimeout(() => URL.revokeObjectURL(url), 1000)
}

export type PredictionScore = { label: string; confidence: number }
export type ImagePrediction = { imagePort: string; imageId: string | null; imagePath: string; status: string; predictedClass: string | null; confidence: number | null; scores: PredictionScore[]; error: string | null }
export type InferenceResults = { classes: string[]; images: ImagePrediction[]; metrics: import('./models').ClassificationMetrics | null }
export async function inferenceImage(token: string, runId: string, image: ImagePrediction, signal: AbortSignal): Promise<Blob> {
  const response = await authFetch(`/api/model-inference/runs/${encodeURIComponent(runId)}/images/${encodeURIComponent(image.imagePort)}/${encodeURIComponent(image.imageId ?? '')}`, { headers: { Authorization: `Bearer ${token}` }, signal })
  if (!response.ok) throw new Error('원본 이미지를 불러오지 못했습니다. 이미지 조회 권한과 입력 파일 상태를 확인하세요.')
  return response.blob()
}

const inferenceInputs = ['images', 'model']
export function isInferenceStage(stage: Stage) {
  return stage.inputs.length === inferenceInputs.length && inferenceInputs.every(name => stage.inputs.some(p => p.portName === name))
    && stage.outputs.some(p => p.portName === 'predictions')
}
export const inferenceDefinition = (stage?: Stage) => modelDefinition('infer', inferenceInputs, stage)
