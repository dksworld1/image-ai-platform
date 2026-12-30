import type { TrainingSource } from '../api/modelTraining'
import { useEffect, useRef, useState } from 'react'
import { createPortal } from 'react-dom'
import { fetchDatasetVersions, fetchVersionTargets, type DatasetVersion } from '../api/datasetVersions'
import { fetchLabelVersions, type LabelVersion } from '../api/datasetLabels'
import type { ImageDatasetTarget } from '../api/images'
import type { InferenceArtifact } from '../api/modelInference'

const sources = { artifact: '아티팩트', dataset: '데이터셋', labels: '라벨' }
const scopes = { images: '이미지만', files: '데이터 파일만', both: '이미지와 데이터 파일 모두' }
type Source = keyof typeof sources
type Scope = keyof typeof scopes
export type TrainingInput = { summary: string } & TrainingSource
type Props = {
  accessToken: string; workspaceId: string; port: string; initial?: TrainingInput
  artifacts: InferenceArtifact[]; artifactError: string
  onApply: (value: TrainingInput) => void; onCancel: () => void
}

export default function TrainingInputDialog({ accessToken, workspaceId, port, initial, artifacts, artifactError, onApply, onCancel }: Props) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [source, setSource] = useState<Source>(initial?.source ?? 'artifact')
  const [artifactId, setArtifactId] = useState(initial?.source === 'artifact' ? initial.artifactId : '')
  const [manual, setManual] = useState(!artifacts.length || (!!artifactId && !artifacts.some(a => a.artifactId === artifactId)))
  const [datasetId, setDatasetId] = useState(initial && initial.source !== 'artifact' ? initial.datasetId : '')
  const [versionId, setVersionId] = useState(initial && initial.source !== 'artifact' ? initial.versionId : '')
  const [kind, setKind] = useState<Scope>(initial?.source === 'dataset' ? initial.kind : 'images')
  const [labelId, setLabelId] = useState(initial?.source === 'labels' ? initial.labelVersionId : '')
  const [targets, setTargets] = useState<ImageDatasetTarget[]>([])
  const [versions, setVersions] = useState<DatasetVersion[]>([])
  const [labels, setLabels] = useState<LabelVersion[]>([])
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)
  const dataset = targets.find(t => t.datasetId === datasetId)
  const version = versions.find(v => v.versionId === versionId)
  const label = labels.find(l => l.labelVersionId === labelId)
  const artifact = artifacts.find(a => a.artifactId === artifactId)

  useEffect(() => {
    const element = dialog.current!
    element.showModal()
    return () => element.close()
  }, [])
  useEffect(() => {
    if (source === 'artifact') return
    const controller = new AbortController()
    const { signal } = controller
    setError(''); setLoading(true)
    async function load() {
      if (!targets.length) {
        const rows = await fetchVersionTargets(accessToken, signal)
        if (signal.aborted) return
        setTargets(rows.filter(t => t.workspaceId === workspaceId))
      }
      if (datasetId && !versions.length) {
        const rows = await fetchDatasetVersions(datasetId, accessToken, signal)
        if (signal.aborted) return
        setVersions(rows.filter(v => v.imageCount || (source === 'dataset' && v.fileCount)))
      }
      if (source === 'labels' && versionId) {
        const rows = await fetchLabelVersions(datasetId, versionId, accessToken, signal)
        if (!signal.aborted) setLabels(rows)
      }
    }
    load().catch(e => { if (!signal.aborted) setError(e.message) }).finally(() => { if (!signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [source, datasetId, versionId, accessToken, workspaceId])

  function selection(): TrainingInput | undefined {
    if (source === 'artifact') {
      if (!artifactId.trim()) return
      return { source, artifactId: artifactId.trim(), summary: `아티팩트 · ${artifact?.description || artifact?.dataType || '직접 입력'} · ${artifactId.trim()}` }
    }
    if (!dataset || !version || loading || error) return
    const base = `${dataset.name} · v${version.versionNumber} ${version.name}`
    if (source === 'dataset') return { source, datasetId, versionId, kind, summary: `데이터셋 · ${base} · ${scopes[kind]}` }
    if (label) return { source, datasetId, versionId, labelVersionId: labelId, summary: `라벨 · ${base} → v${label.versionNumber} ${label.name}` }
  }
  const value = selection()
  return createPortal(<dialog ref={dialog} className="dataset-detail-modal training-input-dialog" aria-labelledby="training-input-title" onCancel={onCancel}>
    <form className="model-training-form" onSubmit={e => { e.preventDefault(); if (value) onApply(value) }}>
      <h2 id="training-input-title">{port} 입력 선택</h2>
      <div className="training-source-options" role="group" aria-label="입력 원본">
        {(Object.keys(sources) as Source[]).map(key => <button key={key} type="button" aria-pressed={source === key} onClick={() => {
          if (key === source) return
          setSource(key); setDatasetId(''); setVersions([]); setVersionId(''); setLabels([]); setLabelId(''); setError('')
        }}>{sources[key]}</button>)}
      </div>
      {source === 'artifact' ? <>
        {artifactError && <p role="alert">{artifactError}</p>}
        {manual ? <label>아티팩트 ID<input required value={artifactId} onChange={e => setArtifactId(e.target.value)} /></label>
          : <label>사용 가능한 아티팩트<select required value={artifactId} onChange={e => setArtifactId(e.target.value)}>
            <option value="">아티팩트 선택</option>
            {artifacts.map(a => <option key={a.artifactId} value={a.artifactId}>{a.dataType} · {a.description} · {new Date(a.createdAt).toLocaleString('ko-KR')} · {a.artifactId.slice(0, 8)}</option>)}
          </select></label>}
        {!!artifacts.length && <button type="button" onClick={() => { setManual(!manual); setArtifactId('') }}>{manual ? '목록에서 선택' : 'ID 직접 입력'}</button>}
      </> : <>
        {source === 'labels' && <p>먼저 데이터셋과 이미지 버전을 선택하세요. 해당 버전에 연결된 라벨만 표시됩니다.</p>}
        <label>데이터셋<select required value={datasetId} onChange={e => {
          setDatasetId(e.target.value); setVersions([]); setVersionId(''); setLabels([]); setLabelId('')
        }}>
          <option value="">{!loading && !targets.length ? '선택 가능한 데이터셋 없음' : '데이터셋 선택'}</option>
          {targets.map(t => <option key={t.datasetId} value={t.datasetId}>{t.name}</option>)}
        </select></label>
        <label>{source === 'labels' ? '이미지 버전' : '데이터셋 버전'}<select required disabled={!datasetId} value={versionId} onChange={e => {
          const row = versions.find(v => v.versionId === e.target.value)
          setVersionId(e.target.value); setKind(row?.imageCount ? 'images' : 'files'); setLabels([]); setLabelId('')
        }}>
          <option value="">{datasetId && !loading && !versions.length ? '사용 가능한 버전 없음' : '버전 선택'}</option>
          {versions.map(v => <option key={v.versionId} value={v.versionId}>v{v.versionNumber} · {v.name} · 이미지 {v.imageCount}개 / 파일 {v.fileCount}개</option>)}
        </select></label>
        {source === 'labels' ? <label>연관 라벨 버전<select required disabled={!version} value={labelId} onChange={e => setLabelId(e.target.value)}>
          <option value="">{version && !loading && !labels.length ? '연관 라벨 버전 없음' : '라벨 버전 선택'}</option>
          {labels.map(l => <option key={l.labelVersionId} value={l.labelVersionId}>v{l.versionNumber} · {l.name}</option>)}
        </select></label> : <label>입력 범위<select required disabled={!version} value={kind} onChange={e => setKind(e.target.value as Scope)}>
          <option value="images" disabled={!version?.imageCount}>{scopes.images}</option>
          <option value="files" disabled={!version?.fileCount}>{scopes.files}</option>
          <option value="both" disabled={!version?.imageCount || !version?.fileCount}>{scopes.both}</option>
        </select></label>}
        {loading && <p role="status">목록을 불러오는 중입니다.</p>}
        {error && <p role="alert">{error}</p>}
      </>}
      {value && <p className="model-training-help">{value.summary}</p>}
      <div className="model-training-actions"><button type="button" onClick={onCancel}>취소</button><button type="submit" disabled={!value}>적용</button></div>
    </form>
  </dialog>, document.body)
}
