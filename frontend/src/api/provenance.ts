import { authFetch } from '../authSession'

type Job = {
  trainingId?: string; trainingName?: string; inferenceId?: string; inferenceName?: string
  pipelineName?: string; pipelineRunId?: string; stageName?: string; processorName?: string; attemptId?: string
}
export type Summary = Job & {
  artifactId: string; dataType: string; schemaName?: string; schemaVersion?: string; description?: string
  originType: string; recordedVia?: string; creator: string; createdAt: string; submittedAt?: string; finishedAt?: string
  datasetName?: string; datasetVersionNo?: number; datasetKind?: string; labelName?: string; labelVersionNo?: number
  pipelineId?: string; stageId?: string; processorId?: string; processorRunId?: string; fileName?: string
  stageRunId?: string; stageVersion?: number; pipelineVersion?: number; processorVersionId?: string; outputPort?: string; finalPorts?: string
}
export type Edge = Job & {
  edgeId: string; artifactId?: string; dataType?: string; inputPort: string; outputPort?: string; status: string; startedAt?: string
}
export type Detail = { artifact: Summary; files: { fileCount: number; sizeBytes: number }; links: Edge[]; fileItems: { fileId: string; name: string; sizeBytes: number; algorithm: string; checksum: string }[]; nextFileCursor?: string; nextCursor?: string }
export type Page = { items: Summary[]; nextCursor?: string }
export const origins: Record<string, string> = {
  TRAINING: '학습', INFERENCE: '추론', PROCESSOR_OUTPUT: '실행 출력', DATASET_VERSION: '데이터셋', LABEL_VERSION: '라벨', IMPORT: '외부 반입', UNKNOWN: '출처 미확인',
}
export function artifactTitle(a: Summary) {
  const version = (name: string, no?: number) => no == null ? name : name + ' v' + no
  if (a.labelName) return version(a.labelName, a.labelVersionNo)
  if (a.datasetName && a.originType !== 'LABEL_VERSION') return version(a.datasetName, a.datasetVersionNo)
  return a.trainingName || a.inferenceName || a.pipelineName || a.processorName || a.description || a.dataType
}
export async function provenanceRequest<T>(accessToken: string, path: string, signal: AbortSignal): Promise<T> {
  const response = await authFetch('/api/artifacts' + path, { headers: { Authorization: 'Bearer ' + accessToken }, signal })
  if (!response.ok) throw new Error(response.status === 403 ? '아티팩트 조회 권한을 확인하세요.' : '아티팩트 정보를 불러오지 못했습니다.')
  return response.json() as Promise<T>
}
