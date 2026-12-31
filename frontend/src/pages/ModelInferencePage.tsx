import { useWorkspaceId } from '../layout/AppLayout'
import { lazy, Suspense, useEffect, useRef, useState, type PointerEvent } from 'react'
import { inferenceRequest, type InferenceItem } from '../api/modelInference'
import { isActiveTraining } from '../api/modelTraining'
import { statusName } from './ModelTrainingPage'
import DatasetFileGridScroll from './DatasetFileGridScroll'
import ModelPipelineRun from './ModelPipelineRun'
const formatTime = (value: string) => new Date(value).toLocaleString('ko-KR')
const PipelineEditorPage = lazy(() => import('./PipelineEditorPage'))
const tabs = [
  { key: 'history', label: '추론 이력' },
  { key: 'new', label: '새 추론' },
  { key: 'pipeline', label: '추론 파이프라인 만들기' },
] as const
type InferenceTab = typeof tabs[number]['key']

function duration(item: InferenceItem) {
  if (!item.run.startedAt) return '-'
  const seconds = Math.max(0, Math.floor(((item.run.finishedAt ? new Date(item.run.finishedAt).getTime() : Date.now()) - new Date(item.run.startedAt).getTime()) / 1000))
  return `${Math.floor(seconds / 60)}분 ${seconds % 60}초`
}
function RunTable({ rows, workspaceId, focusId }: { rows: InferenceItem[]; workspaceId: string; focusId: string | null }) {
  const columns = ['추론 이름', '상태', '파이프라인 / 스테이지', '접수 시각', '소요 시간']
  const [widths, setWidths] = useState([28, 12, 28, 22, 10])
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
  return <DatasetFileGridScroll label="추론 이력">
    <table className="dataset-table"><colgroup>{widths.map((width, index) => <col key={index} style={{ width: `${width}%` }} />)}</colgroup>
      <thead><tr>{columns.map((label, index) => <th key={label} scope="col">{label}{index < columns.length - 1 && <span className="column-resize-handle" role="separator" aria-label={`${label} 열 너비`} aria-orientation="vertical" tabIndex={0}
        onPointerDown={event => start(event, index)} onPointerMove={event => { if (drag.current) resize(index, event.clientX - drag.current.start, drag.current.widths) }}
        onPointerUp={() => { drag.current = null }} onPointerCancel={() => { drag.current = null }} onLostPointerCapture={() => { drag.current = null }}
        onKeyDown={event => { if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') { event.preventDefault(); const sizes = Array.from(event.currentTarget.closest('tr')!.querySelectorAll('th'), th => th.getBoundingClientRect().width); resize(index, event.key === 'ArrowLeft' ? -16 : 16, sizes) } }} />}</th>)}</tr></thead>
      <tbody>{rows.map(item => <tr key={item.run.runId} className={item.run.runId === focusId ? 'training-run-new' : undefined}>
        <th scope="row"><a className="dataset-name-button" href={`/model-inference/runs/${encodeURIComponent(item.run.runId)}?workspaceId=${encodeURIComponent(workspaceId)}`}>{item.run.name}</a></th>
        <td><span className={`training-status training-status-${item.run.status.toLowerCase()}`}>{statusName(item.run.status)}</span></td>
        <td>{item.pipelineName ?? item.stageName}<small>v{item.pipelineVersionNumber ?? item.stageVersionNumber}</small></td><td>{formatTime(item.run.createdAt)}</td><td>{duration(item)}</td>
      </tr>)}{!rows.length && <tr><td colSpan={columns.length}>추론 이력이 없습니다. 새 추론에서 실행을 시작하세요.</td></tr>}</tbody>
    </table>
  </DatasetFileGridScroll>
}
export default function ModelInferencePage({ accessToken }: { accessToken: string }) {
  const initial = new URLSearchParams(window.location.search)
  const [tab, setTab] = useState<InferenceTab>(() => tabs.find(t => t.key === initial.get('tab'))?.key ?? 'history')
  const pipelineEditor = useRef<{ canLeave: () => boolean }>(null)
  const workspaceId = useWorkspaceId()
  const [history, setHistory] = useState<{ workspaceId: string; rows: InferenceItem[] } | null>(null)
  const [loading, setLoading] = useState(false)
  const [attempt, setAttempt] = useState(0)
  const [focusId, setFocusId] = useState<string | null>(initial.get('focus'))
  const [error, setError] = useState('')
  const [pending, setPending] = useState(false)
  const tabButtons = useRef<(HTMLButtonElement | null)[]>([])
  function location(nextTab: InferenceTab, focus = focusId) {
    const query = new URLSearchParams({ tab: nextTab }); if (workspaceId) query.set('workspaceId', workspaceId); if (focus && nextTab === 'history') query.set('focus', focus)
    window.history.replaceState(null, '', '/model-inference?' + query.toString())
  }
  function changeTab(next: InferenceTab) {
    if (next === tab || (pipelineEditor.current && !pipelineEditor.current.canLeave())) return
    setTab(next); setError(''); location(next)
    tabButtons.current[tabs.findIndex(t => t.key === next)]?.focus()
  }
  useEffect(() => {
    if (!workspaceId || tab !== 'history') return
    const controller = new AbortController(); let timer: ReturnType<typeof setTimeout> | undefined; setLoading(true)
    inferenceRequest<InferenceItem[]>(accessToken, '/runs?workspaceId=' + encodeURIComponent(workspaceId), controller.signal).then(rows => {
      if (controller.signal.aborted) return
      setHistory({ workspaceId, rows }); setLoading(false)
      if (rows.some(item => isActiveTraining(item.run.status))) timer = setTimeout(() => setAttempt(value => value + 1), 3000)
    }).catch(reason => { if (!controller.signal.aborted) { setError(reason instanceof Error ? reason.message : '추론 이력 조회 실패'); setLoading(false) } })
    return () => { controller.abort(); clearTimeout(timer) }
  }, [accessToken, workspaceId, tab, attempt])
  return <section className="model-training-page" aria-labelledby="model-inference-title">
    <div className="model-training-heading"><div><p className="page-location">모델 / 모델 추론</p><h1 id="model-inference-title">모델 추론</h1></div></div>
    <div role="tablist" aria-label="모델 추론" className="model-inference-tabs">{tabs.map(({ key, label }, index) => <button key={key} type="button" ref={node => { tabButtons.current[index] = node }} role="tab" id={`inference-tab-${key}`} aria-controls={`inference-panel-${key}`} aria-selected={tab === key} tabIndex={tab === key ? 0 : -1} disabled={pending}
      onClick={() => changeTab(key)} onKeyDown={event => {
        if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return
        event.preventDefault()
        const next = event.key === 'Home' ? 0 : event.key === 'End' ? tabs.length - 1 : (index + (event.key === 'ArrowLeft' ? -1 : 1) + tabs.length) % tabs.length
        changeTab(tabs[next].key)
      }}>{label}</button>)}</div>
    {error && <p role="alert">{error}</p>}
    {tab === 'pipeline' ? <div role="tabpanel" id="inference-panel-pipeline" aria-labelledby="inference-tab-pipeline" className="training-pipeline">
      {workspaceId ? <Suspense fallback={<p>파이프라인 편집기를 불러오는 중입니다.</p>}>
        <PipelineEditorPage accessToken={accessToken} mode="inference" editorRef={pipelineEditor} />
      </Suspense> : <p>워크스페이스를 선택해 주세요.</p>}
    </div> : tab === 'history' ? <div role="tabpanel" id="inference-panel-history" aria-labelledby="inference-tab-history" className="model-training-history">
      <div className="model-training-toolbar"><p>접수한 추론 상태와 산출물을 확인하세요. 진행 중인 추론은 자동으로 갱신합니다.</p><button type="button" disabled={loading || !workspaceId} onClick={() => { setError(''); setAttempt(value => value + 1) }}>새로고침</button><button type="button" disabled={!workspaceId} onClick={() => changeTab('new')}>새 추론 시작</button></div>
      {focusId && <p role="status">추론을 접수했습니다. 목록에서 진행 상태를 확인할 수 있습니다.</p>}
      {loading && <p role="status">추론 이력을 갱신하고 있습니다.</p>}
      <RunTable rows={history?.workspaceId === workspaceId ? history.rows : []} workspaceId={workspaceId} focusId={focusId} />
    </div> : <div role="tabpanel" id="inference-panel-new" aria-labelledby="inference-tab-new" className="model-training-new">
      {workspaceId ? <ModelPipelineRun inference key={workspaceId} accessToken={accessToken} workspaceId={workspaceId} setPending={setPending}
        onAccepted={id => { setFocusId(id); setTab('history'); location('history', id) }} /> : <p>워크스페이스를 선택해 주세요.</p>}
    </div>}
  </section>
}
