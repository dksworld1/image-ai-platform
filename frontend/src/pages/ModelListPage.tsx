import { useWorkspaceId } from '../layout/AppLayout'
import { useEffect, useRef, useState, type PointerEvent } from 'react'
import { modelRequest, type ModelChoice, type ModelDetail } from '../api/models'
import DatasetFileGridScroll from './DatasetFileGridScroll'
import ClassificationMetrics from './ClassificationMetrics'
function ModelTable({ rows, onSelect }: { rows: ModelChoice[]; onSelect: (id: string) => void }) {
  const columns = ['모델 이름', '학습 데이터', '학습 스테이지', '생성 시각']
  const [widths, setWidths] = useState([28, 25, 25, 22])
  const drag = useRef<{ index: number; start: number; widths: number[] } | null>(null)
  function start(event: PointerEvent<HTMLSpanElement>, index: number) {
    if (event.button !== 0) return
    event.preventDefault(); drag.current = { index, start: event.clientX, widths: Array.from(event.currentTarget.closest('tr')!.querySelectorAll('th'), th => th.getBoundingClientRect().width) }
    event.currentTarget.setPointerCapture(event.pointerId)
  }
  function resize(index: number, delta: number, sizes: number[]) {
    const change = Math.max(Math.min(64, sizes[index]) - sizes[index], Math.min(delta, sizes[index + 1] - Math.min(64, sizes[index + 1])))
    const total = sizes.reduce((a, b) => a + b, 0)
    setWidths(sizes.map((width, i) => (width + (i === index ? change : i === index + 1 ? -change : 0)) / total * 100))
  }
  return <DatasetFileGridScroll label="학습 모델 목록">
    <table className="dataset-table"><colgroup>{widths.map((width, index) => <col key={index} style={{ width: `${width}%` }} />)}</colgroup>
      <thead><tr>{columns.map((label, index) => <th key={label} scope="col">{label}{index < columns.length - 1 && <span className="column-resize-handle" role="separator" aria-label={`${label} 열 너비`} aria-orientation="vertical" tabIndex={0}
        onPointerDown={event => start(event, index)} onPointerMove={event => { if (drag.current) resize(index, event.clientX - drag.current.start, drag.current.widths) }}
        onPointerUp={() => { drag.current = null }} onPointerCancel={() => { drag.current = null }} onLostPointerCapture={() => { drag.current = null }}
        onKeyDown={event => { if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') { event.preventDefault(); const sizes = Array.from(event.currentTarget.closest('tr')!.querySelectorAll('th'), th => th.getBoundingClientRect().width); resize(index, event.key === 'ArrowLeft' ? -16 : 16, sizes) } }} />}</th>)}</tr></thead>
      <tbody>{rows.map(item => <tr key={item.artifactId}><th scope="row"><button className="dataset-name-button" type="button" onClick={() => onSelect(item.artifactId)}>{item.name}</button></th><td>{item.datasetName ?? '기존 아티팩트'}{item.datasetVersionNumber != null && <small>v{item.datasetVersionNumber}</small>}</td><td>{item.stageName}<small>v{item.stageVersionNumber}</small></td><td>{new Date(item.createdAt).toLocaleString('ko-KR')}</td></tr>)}{!rows.length && <tr><td colSpan={4}>완료된 학습 모델이 없습니다.</td></tr>}</tbody>
    </table>
  </DatasetFileGridScroll>
}
export default function ModelListPage({ accessToken }: { accessToken: string }) {
  const workspaceId = useWorkspaceId()
  const [rows, setRows] = useState<ModelChoice[]>([])
  const [id, setId] = useState('')
  const [detail, setDetail] = useState<ModelDetail | null>(null)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    if (!workspaceId) return
    const controller = new AbortController(); setRows([]); setId(''); setDetail(null)
    modelRequest<ModelChoice[]>(accessToken, '?workspaceId=' + encodeURIComponent(workspaceId), controller.signal).then(value => { if (!controller.signal.aborted) setRows(value) }).catch(reason => { if (!controller.signal.aborted) setError(reason.message) })
    return () => controller.abort()
  }, [accessToken, workspaceId, attempt])
  useEffect(() => {
    if (!id) return
    const controller = new AbortController(); setDetail(null)
    modelRequest<ModelDetail>(accessToken, '/' + encodeURIComponent(id), controller.signal).then(value => { if (!controller.signal.aborted) setDetail(value) }).catch(reason => { if (!controller.signal.aborted) setError(reason.message) })
    return () => controller.abort()
  }, [accessToken, id])
  return <section className="model-training-page model-list-page"><div className="model-training-heading"><div><p className="page-location">모델 / 모델 목록</p><h1>모델 목록</h1></div></div>
    <div className="model-training-toolbar"><p>완료된 학습의 모델을 확인하고 추론에 활용하세요.</p><a href="/model-inference?tab=new">새 추론</a><button type="button" onClick={() => { setError(''); setAttempt(value => value + 1) }}>새로고침</button></div>
    {error && <p role="alert">{error}</p>}<div className="model-training-history"><ModelTable rows={rows} onSelect={setId} /></div>
    {detail && <div className="model-catalog-detail"><h2>{detail.item.name}</h2><p>클래스: {detail.metadata.classes?.join(', ') || '모델 자체 규약'} · 전처리: {detail.metadata.preprocessing ? `${detail.metadata.preprocessing.width} × ${detail.metadata.preprocessing.height} ${detail.metadata.preprocessing.mode}` : '별도 규약'}</p><a href={`/model-training/runs/${encodeURIComponent(detail.item.trainingRunId)}`}>원본 학습 상세</a><p>모델 아티팩트: {detail.item.artifactId}</p>{detail.metadata.metrics && <ClassificationMetrics metrics={detail.metadata.metrics} />}</div>}
  </section>
}
