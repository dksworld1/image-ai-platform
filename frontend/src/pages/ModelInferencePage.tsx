import { useEffect, useRef, useState, type PointerEvent, type SubmitEvent } from 'react'
import { fetchWorkspaces, type Workspace } from '../api/workspaces'
import { inferenceRequest, inferenceReady, type InferenceItem, type InferenceStage, type InputRef } from '../api/modelInference'
import { isActiveTraining } from '../api/modelTraining'
import { statusName } from './ModelTrainingPage'
import DatasetFileGridScroll from './DatasetFileGridScroll'
import InferenceInputPicker from './InferenceInputPicker'
const formatTime = (value: string) => new Date(value).toLocaleString('ko-KR')
function duration(item: InferenceItem) {
  if (!item.run.startedAt) return '-'
  const seconds = Math.max(0, Math.floor(((item.run.finishedAt ? new Date(item.run.finishedAt).getTime() : Date.now()) - new Date(item.run.startedAt).getTime()) / 1000))
  return `${Math.floor(seconds / 60)}분 ${seconds % 60}초`
}
function RunTable({ rows, workspaceId, focusId }: { rows: InferenceItem[]; workspaceId: string; focusId: string | null }) {
  const columns = ['추론 이름', '상태', '추론 스테이지', '접수 시각', '소요 시간']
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
        <td>{item.stageName}<small>v{item.stageVersionNumber}</small></td><td>{formatTime(item.run.createdAt)}</td><td>{duration(item)}</td>
      </tr>)}{!rows.length && <tr><td colSpan={columns.length}>추론 이력이 없습니다. 새 추론에서 실행을 시작하세요.</td></tr>}</tbody>
    </table>
  </DatasetFileGridScroll>
}
export default function ModelInferencePage({ accessToken }: { accessToken: string }) {
  const initial = new URLSearchParams(window.location.search)
  const [tab, setTab] = useState<'history' | 'new'>(initial.get('tab') === 'new' ? 'new' : 'history')
  const [workspaceId, setWorkspaceId] = useState(initial.get('workspaceId') ?? '')
  const [spaces, setSpaces] = useState<Workspace[]>([])
  const [stages, setStages] = useState<InferenceStage[]>([])
  const [stageId, setStageId] = useState('')
  const [inputs, setInputs] = useState<Record<string, InputRef>>({})
  const [name, setName] = useState('모델 추론')
  const [history, setHistory] = useState<{ workspaceId: string; rows: InferenceItem[] } | null>(null)
  const [loading, setLoading] = useState(false)
  const [attempt, setAttempt] = useState(0)
  const [focusId, setFocusId] = useState<string | null>(initial.get('focus'))
  const [error, setError] = useState('')
  const [pending, setPending] = useState(false)
  const submitting = useRef(false)
  const tabButtons = useRef<(HTMLButtonElement | null)[]>([])
  const selectedStage = stages.find(stage => stage.stageVersionId === stageId)
  function location(nextTab: 'history' | 'new', space = workspaceId, focus = focusId) {
    const query = new URLSearchParams({ tab: nextTab }); if (space) query.set('workspaceId', space); if (focus && nextTab === 'history') query.set('focus', focus)
    window.history.replaceState(null, '', '/model-inference?' + query.toString())
  }
  function changeTab(next: 'history' | 'new') { setTab(next); setError(''); location(next) }
  useEffect(() => {
    const controller = new AbortController()
    fetchWorkspaces(accessToken, controller.signal).then(workspaces => {
      if (controller.signal.aborted) return
      setSpaces(workspaces); setWorkspaceId(current => workspaces.some(space => space.workspaceId === current) ? current : workspaces[0]?.workspaceId ?? '')
    }).catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '워크스페이스 조회 실패') })
    return () => controller.abort()
  }, [accessToken])
  useEffect(() => {
    if (!workspaceId || tab !== 'new') return
    const controller = new AbortController(); setStages([]); setStageId(''); setInputs({}); setLoading(true)
    inferenceRequest<InferenceStage[]>(accessToken, '/stages?workspaceId=' + encodeURIComponent(workspaceId), controller.signal).then(rows => {
      if (!controller.signal.aborted) setStages(rows)
    }).catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '스테이지 조회 실패') })
      .finally(() => { if (!controller.signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [accessToken, workspaceId, tab])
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
  async function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (submitting.current || !inferenceReady(selectedStage, inputs)) return
    submitting.current = true; setPending(true); setError('')
    try {
      const item = await inferenceRequest<InferenceItem>(accessToken, '/runs', undefined, { workspaceId, name, stageVersionId: stageId, inputs })
      setFocusId(item.run.runId); setTab('history'); location('history', workspaceId, item.run.runId); setAttempt(value => value + 1)
    } catch (reason) { setError(reason instanceof Error ? reason.message : '추론 접수 실패') }
    finally { submitting.current = false; setPending(false) }
  }
  return <section className="model-training-page" aria-labelledby="model-inference-title">
    <div className="model-training-heading"><div><p className="page-location">모델 / 모델 추론</p><h1 id="model-inference-title">모델 추론</h1></div>
      <label>워크스페이스 <select aria-label="워크스페이스" value={workspaceId} disabled={pending} onChange={event => {
        setWorkspaceId(event.target.value); setStageId(''); setInputs({}); setError(''); setFocusId(null); location(tab, event.target.value, null)
      }}>{!spaces.length && <option value="">사용 가능한 워크스페이스 없음</option>}{spaces.map(space => <option key={space.workspaceId} value={space.workspaceId}>{space.name}</option>)}</select></label></div>
    <div role="tablist" aria-label="모델 추론" className="model-training-tabs">{(['history', 'new'] as const).map((value, index) => <button key={value} type="button" ref={node => { tabButtons.current[index] = node }} role="tab" id={`inference-tab-${value}`} aria-controls={`inference-panel-${value}`} aria-selected={tab === value} tabIndex={tab === value ? 0 : -1} disabled={pending}
      onClick={() => changeTab(value)} onKeyDown={event => { if (['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) { event.preventDefault(); const next = event.key === 'Home' ? 0 : event.key === 'End' ? 1 : 1 - index; changeTab(next === 0 ? 'history' : 'new'); tabButtons.current[next]?.focus() } }}>{value === 'history' ? '추론 이력' : '새 추론'}</button>)}</div>
    {error && <p role="alert">{error}</p>}
    {tab === 'history' ? <div role="tabpanel" id="inference-panel-history" aria-labelledby="inference-tab-history" className="model-training-history">
      <div className="model-training-toolbar"><p>접수한 추론 상태와 산출물을 확인하세요. 진행 중인 추론은 자동으로 갱신합니다.</p><button type="button" disabled={loading || !workspaceId} onClick={() => { setError(''); setAttempt(value => value + 1) }}>새로고침</button><button type="button" disabled={!workspaceId} onClick={() => changeTab('new')}>새 추론 시작</button></div>
      {focusId && <p role="status">추론을 접수했습니다. 목록에서 진행 상태를 확인할 수 있습니다.</p>}
      {loading && <p role="status">추론 이력을 갱신하고 있습니다.</p>}
      <RunTable rows={history?.workspaceId === workspaceId ? history.rows : []} workspaceId={workspaceId} focusId={focusId} />
    </div> : <div role="tabpanel" id="inference-panel-new" aria-labelledby="inference-tab-new" className="model-training-new">
      <form className="model-training-form" onSubmit={submit} aria-busy={pending}><fieldset disabled={pending || !workspaceId}>
        <legend>추론 입력 설정</legend>
        <label>추론 스테이지 <select required aria-label="추론 스테이지" value={stageId} onChange={event => { setStageId(event.target.value); setInputs({}); setError('') }}><option value="">먼저 스테이지를 선택하세요</option>{stages.map(stage => <option key={stage.stageVersionId} value={stage.stageVersionId}>{stage.name} · v{stage.versionNumber}</option>)}</select></label>
        <label>추론 이름 <input required aria-label="추론 이름" maxLength={200} value={name} onChange={event => setName(event.target.value)} /></label>
        {loading && <p role="status">공개 스테이지를 불러오고 있습니다.</p>}
        {!loading && !stages.length && <p>선택 가능한 공개 스테이지가 없습니다. <a href="/stages/image-processing">스테이지 편집</a>에서 추론 스테이지를 준비하세요.</p>}
        <p className="model-training-help">선택한 스테이지의 포트별 입력을 연결하세요. 모델과 입력 형식은 해당 스테이지 규약에 맞춰 선택하며, 실행 매개변수는 저장된 스테이지 설정을 사용합니다.</p>
        {selectedStage && <div className="inference-inputs">{selectedStage.inputs.map(port => <InferenceInputPicker key={`${workspaceId}:${stageId}:${port.name}`} port={port} workspaceId={workspaceId} accessToken={accessToken} onChange={(portName, value) => {
          setInputs(current => { const next = { ...current }; if (value) next[portName] = value; else delete next[portName]; return next })
        }} />)}{!selectedStage.inputs.length && <p>이 스테이지에는 외부 입력 포트가 없습니다.</p>}</div>}
        <div className="model-training-actions"><button type="submit" disabled={!inferenceReady(selectedStage, inputs)}>{pending ? '추론 접수 중…' : '추론 실행'}</button><button type="button" onClick={() => changeTab('history')}>추론 이력으로</button></div>
      </fieldset></form>
    </div>}
  </section>
}
