import { authFetch } from '../authSession'
export type ClassificationMetrics = { sampleCount: number; split: string; classes: string[]; accuracy: number; precisionMacro: number; recallMacro: number; f1Macro: number; confusionMatrix: number[][] }
export type ModelChoice = { artifactId: string; trainingRunId: string; name: string; datasetName: string | null; datasetVersionNumber: number | null; stageName: string; stageVersionNumber: number; createdAt: string }
export type ModelDetail = { item: ModelChoice; metadata: { format?: string; algorithm?: string; classes?: string[]; preprocessing?: { width: number; height: number; mode: string }; metrics?: ClassificationMetrics } }
export async function modelRequest<T>(token: string, path: string, signal?: AbortSignal): Promise<T> {
  const response = await authFetch('/api/models' + path, { headers: { Authorization: `Bearer ${token}` }, signal })
  if (!response.ok) throw new Error(response.status === 403 ? '모델 조회 권한과 워크스페이스 멤버십을 확인하세요.' : '모델 정보를 불러오지 못했습니다.')
  return response.json() as Promise<T>
}
