import { useEffect, useState } from 'react'
import { fetchVersionTargets, fetchDatasetVersions, type DatasetVersion } from '../api/datasetVersions'
import type { ImageDatasetTarget } from '../api/images'
import { inferenceRequest, type InferenceArtifact, type InferencePort, type InputRef } from '../api/modelInference'

export default function InferenceInputPicker({ port, workspaceId, accessToken, onChange }: {
  port: InferencePort; workspaceId: string; accessToken: string; onChange: (name: string, value?: InputRef) => void
}) {
  const [source, setSource] = useState('')
  const [targets, setTargets] = useState<ImageDatasetTarget[]>([])
  const [artifacts, setArtifacts] = useState<InferenceArtifact[]>([])
  const [datasetId, setDatasetId] = useState('')
  const [versions, setVersions] = useState<DatasetVersion[]>([])
  const [versionId, setVersionId] = useState('')
  const [artifactId, setArtifactId] = useState('')
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)
  useEffect(() => {
    if (!source) return
    const controller = new AbortController(); setLoading(true)
    const request = source === 'artifact'
      ? inferenceRequest<InferenceArtifact[]>(accessToken, '/artifacts?workspaceId=' + encodeURIComponent(workspaceId), controller.signal).then(setArtifacts)
      : fetchVersionTargets(accessToken, controller.signal).then(rows => { if (!controller.signal.aborted) setTargets(rows.filter(row => row.workspaceId === workspaceId)) })
    request.catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '입력 조회 실패') })
      .finally(() => { if (!controller.signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [source, workspaceId, accessToken])
  useEffect(() => {
    if (!datasetId || source === 'artifact' || !source) return
    const controller = new AbortController(); setLoading(true)
    fetchDatasetVersions(datasetId, accessToken, controller.signal).then(rows => {
      if (!controller.signal.aborted) setVersions(rows.filter(row => source === 'images' ? row.imageCount > 0 : row.fileCount > 0))
    }).catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '입력 버전 조회 실패') })
      .finally(() => { if (!controller.signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [datasetId, source, accessToken])
  return <fieldset className="inference-input-port"><legend>{port.name} · {port.required ? '필수' : '선택'}</legend>
    {port.description && <p>{port.description}</p>}
    <label>입력 종류 <select aria-label={`${port.name} 입력 종류`} required={port.required} value={source} onChange={event => {
      setSource(event.target.value); setDatasetId(''); setVersions([]); setVersionId(''); setArtifactId(''); setTargets([]); setArtifacts([]); setError(''); onChange(port.name)
    }}><option value="">{port.required ? '선택' : '입력하지 않음'}</option><option value="images">데이터셋 이미지</option><option value="files">데이터셋 파일</option><option value="artifact">아티팩트 (학습 모델·이전 실행 결과 등)</option></select></label>
    {source === 'artifact' ? <label>아티팩트 <select aria-label={`${port.name} 아티팩트`} required value={artifactId} onChange={event => {
      setArtifactId(event.target.value); onChange(port.name, event.target.value ? { artifactId: event.target.value } : undefined)
    }}><option value="">선택</option>{artifacts.map(value => <option key={value.artifactId} value={value.artifactId}>{value.dataType} · {value.description || value.artifactId} · {new Date(value.createdAt).toLocaleString('ko-KR')} · {value.artifactId}</option>)}</select></label>
      : source && <>
        <label>데이터셋 <select aria-label={`${port.name} 데이터셋`} required value={datasetId} onChange={event => { setDatasetId(event.target.value); setVersions([]); setVersionId(''); setError(''); onChange(port.name) }}><option value="">선택</option>{targets.map(target => <option key={target.datasetId} value={target.datasetId}>{target.name}</option>)}</select></label>
        <label>고정 버전 <select aria-label={`${port.name} 버전`} required disabled={!datasetId} value={versionId} onChange={event => {
          setVersionId(event.target.value); onChange(port.name, event.target.value ? { datasetId, versionId: event.target.value, kind: source as 'images' | 'files' } : undefined)
        }}><option value="">선택</option>{versions.map(version => <option key={version.versionId} value={version.versionId}>v{version.versionNumber} · {version.name} · {source === 'images' ? `이미지 ${version.imageCount}개` : `파일 ${version.fileCount}개`}</option>)}</select></label>
      </>}
    {loading && <p role="status">선택 목록을 불러오고 있습니다.</p>}
    {!loading && source === 'artifact' && !artifacts.length && !error && <p>사용 가능한 아티팩트가 없습니다. 학습 결과 등 확정된 아티팩트가 필요합니다.</p>}
    {!loading && datasetId && !versions.length && !error && <p>선택한 종류의 파일이 있는 고정 버전이 없습니다.</p>}
    {error && <p role="alert">{error}</p>}
  </fieldset>
}
