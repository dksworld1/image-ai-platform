import { useEffect, useRef, useState, type PointerEvent, type SubmitEvent } from 'react'
import { fetchWorkspaces, type Workspace } from '../api/workspaces'
import { fetchVersionTargets, fetchDatasetVersions, type DatasetVersion } from '../api/datasetVersions'
import type { ImageDatasetTarget } from '../api/images'
import { fetchLabelVersions, fetchLabelSnapshot, type LabelVersion, type LabelSnapshot } from '../api/datasetLabels'
import { trainingRequest, isActiveTraining, labelsComplete, type TrainingItem, type TrainingStage } from '../api/modelTraining'
import DatasetFileGridScroll from './DatasetFileGridScroll'

export const statusName = (status: string) => ({ QUEUED: '대기', RUNNING: '실행 중', SUCCEEDED: '성공', FAILED: '실패' })[status] ?? status
const formatTime = (value: string) => new Date(value).toLocaleString('ko-KR')
function duration(item: TrainingItem) {
  if (!item.run.startedAt) return '-'
  const seconds = Math.max(0, Math.floor(((item.run.finishedAt ? new Date(item.run.finishedAt).getTime() : Date.now()) - new Date(item.run.startedAt).getTime()) / 1000))
  return `${Math.floor(seconds / 60)}분 ${seconds % 60}초`
}
function RunTable({ rows, workspaceId, focusId }: { rows: TrainingItem[]; workspaceId: string; focusId: string | null }) {
  const columns = ['학습 이름', '상태', '이미지 데이터', '연관 라벨', '학습 스테이지', '접수 시각', '소요 시간']
  const [widths, setWidths] = useState([18, 8, 18, 15, 18, 15, 8])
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
  return <DatasetFileGridScroll label="학습 이력">
    <table className="dataset-table"><colgroup>{widths.map((width, index) => <col key={index} style={{ width: `${width}%` }} />)}</colgroup>
      <thead><tr>{columns.map((label, index) => <th key={label} scope="col">{label}{index < columns.length - 1 && <span className="column-resize-handle" role="separator" aria-label={`${label} 열 너비`} aria-orientation="vertical" tabIndex={0}
        onPointerDown={event => start(event, index)} onPointerMove={event => { if (drag.current) resize(index, event.clientX - drag.current.start, drag.current.widths) }}
        onPointerUp={() => { drag.current = null }} onPointerCancel={() => { drag.current = null }} onLostPointerCapture={() => { drag.current = null }}
        onKeyDown={event => { if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') { event.preventDefault(); const sizes = Array.from(event.currentTarget.closest('tr')!.querySelectorAll('th'), th => th.getBoundingClientRect().width); resize(index, event.key === 'ArrowLeft' ? -16 : 16, sizes) } }} />}</th>)}</tr></thead>
      <tbody>{rows.map(item => <tr key={item.run.runId} className={item.run.runId === focusId ? 'training-run-new' : undefined}>
        <th scope="row"><a className="dataset-name-button" href={`/model-training/runs/${encodeURIComponent(item.run.runId)}?workspaceId=${encodeURIComponent(workspaceId)}`}>{item.run.name}</a></th>
        <td><span className={`training-status training-status-${item.run.status.toLowerCase()}`}>{statusName(item.run.status)}</span></td>
        <td>{item.datasetName}<small>이미지 v{item.datasetVersionNumber}</small></td><td>{item.labelName}<small>라벨 v{item.labelVersionNumber}</small></td>
        <td>{item.stageName}<small>v{item.stageVersionNumber}</small></td><td>{formatTime(item.run.createdAt)}</td><td>{duration(item)}</td>
      </tr>)}{!rows.length && <tr><td colSpan={columns.length}>학습 이력이 없습니다. 새 학습에서 실행을 시작하세요.</td></tr>}</tbody>
    </table>
  </DatasetFileGridScroll>
}
export default function ModelTrainingPage({ accessToken }: { accessToken: string }) {
  const initial = new URLSearchParams(window.location.search)
  const [tab, setTab] = useState<'history' | 'new'>(initial.get('tab') === 'new' ? 'new' : 'history')
  const [workspaceId, setWorkspaceId] = useState(initial.get('workspaceId') ?? '')
  const [spaces, setSpaces] = useState<Workspace[]>([])
  const [targets, setTargets] = useState<ImageDatasetTarget[]>([])
  const [stages, setStages] = useState<TrainingStage[]>([])
  const [history, setHistory] = useState<{ workspaceId: string; rows: TrainingItem[] } | null>(null)
  const [loading, setLoading] = useState(false)
  const [attempt, setAttempt] = useState(0)
  const [focusId, setFocusId] = useState<string | null>(initial.get('focus'))
  const [error, setError] = useState('')
  const [datasetId, setDatasetId] = useState('')
  const [versions, setVersions] = useState<DatasetVersion[]>([])
  const [versionId, setVersionId] = useState('')
  const [labelVersions, setLabelVersions] = useState<LabelVersion[]>([])
  const [labelId, setLabelId] = useState('')
  const [snapshot, setSnapshot] = useState<LabelSnapshot | null>(null)
  const [stageId, setStageId] = useState('')
  const [name, setName] = useState('모델 학습')
  const [pending, setPending] = useState(false)
  const submitting = useRef(false)
  const tabButtons = useRef<(HTMLButtonElement | null)[]>([])
  function location(nextTab: 'history' | 'new', space = workspaceId, focus = focusId) {
    const query = new URLSearchParams({ tab: nextTab }); if (space) query.set('workspaceId', space); if (focus && nextTab === 'history') query.set('focus', focus)
    window.history.replaceState(null, '', '/model-training?' + query.toString())
  }
  function changeTab(next: 'history' | 'new') { setTab(next); setError(''); location(next) }
  function resetDataset() { setDatasetId(''); setVersions([]); setVersionId(''); setLabelVersions([]); setLabelId(''); setSnapshot(null) }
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
    const controller = new AbortController(); setStages([]); setStageId('')
    Promise.all([trainingRequest<TrainingStage[]>(accessToken, '/stages?workspaceId=' + encodeURIComponent(workspaceId), controller.signal), fetchVersionTargets(accessToken, controller.signal)]).then(([rows, datasets]) => {
      if (!controller.signal.aborted) { setStages(rows); setTargets(datasets); setStageId(rows[0]?.stageVersionId ?? '') }
    }).catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '학습 스테이지 조회 실패') })
    return () => controller.abort()
  }, [accessToken, workspaceId, tab])
  useEffect(() => {
    if (!workspaceId || tab !== 'history') return
    const controller = new AbortController(); let timer: ReturnType<typeof setTimeout> | undefined; setLoading(true)
    trainingRequest<TrainingItem[]>(accessToken, '/runs?workspaceId=' + encodeURIComponent(workspaceId), controller.signal).then(rows => {
      if (controller.signal.aborted) return
      setHistory({ workspaceId, rows }); setLoading(false)
      if (rows.some(item => isActiveTraining(item.run.status))) timer = setTimeout(() => setAttempt(value => value + 1), 3000)
    }).catch(reason => { if (!controller.signal.aborted) { setError(reason instanceof Error ? reason.message : '학습 이력 조회 실패'); setLoading(false) } })
    return () => { controller.abort(); clearTimeout(timer) }
  }, [accessToken, workspaceId, tab, attempt])
  useEffect(() => {
    if (!datasetId) return
    const controller = new AbortController()
    fetchDatasetVersions(datasetId, accessToken, controller.signal).then(rows => { if (!controller.signal.aborted) setVersions(rows.filter(version => version.imageCount > 0)) })
      .catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '이미지 버전 조회 실패') })
    return () => controller.abort()
  }, [accessToken, datasetId])
  useEffect(() => {
    if (!datasetId || !versionId) return
    const controller = new AbortController()
    fetchLabelVersions(datasetId, versionId, accessToken, controller.signal).then(rows => { if (!controller.signal.aborted) setLabelVersions(rows) })
      .catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '연관 라벨 조회 실패') })
    return () => controller.abort()
  }, [accessToken, datasetId, versionId])
  useEffect(() => {
    if (!labelId || !datasetId || !versionId) return
    const controller = new AbortController()
    fetchLabelSnapshot(datasetId, versionId, labelId, accessToken, controller.signal).then(value => { if (!controller.signal.aborted) setSnapshot(value) })
      .catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '라벨 상태 조회 실패') })
    return () => controller.abort()
  }, [accessToken, datasetId, versionId, labelId])
  const imageCount = versions.find(version => version.versionId === versionId)?.imageCount ?? 0
  const ready = snapshot?.version.labelVersionId === labelId && labelsComplete(snapshot, imageCount)
  async function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (submitting.current || !ready || !stageId) return
    submitting.current = true; setPending(true); setError('')
    try {
      const item = await trainingRequest<TrainingItem>(accessToken, '/runs', undefined, { workspaceId, name, datasetId, datasetVersionId: versionId, labelVersionId: labelId, stageVersionId: stageId })
      setFocusId(item.run.runId); setTab('history'); location('history', workspaceId, item.run.runId); setAttempt(value => value + 1)
    } catch (reason) { setError(reason instanceof Error ? reason.message : '학습 접수 실패') }
    finally { submitting.current = false; setPending(false) }
  }
  return <section className="model-training-page" aria-labelledby="model-training-title">
    <div className="model-training-heading"><div><p className="page-location">모델 / 모델 학습</p><h1 id="model-training-title">모델 학습</h1></div>
      <label>워크스페이스 <select aria-label="워크스페이스" value={workspaceId} disabled={pending} onChange={event => { setWorkspaceId(event.target.value); resetDataset(); setError(''); setFocusId(null); location(tab, event.target.value, null) }}>
        {!spaces.length && <option value="">사용 가능한 워크스페이스 없음</option>}{spaces.map(space => <option key={space.workspaceId} value={space.workspaceId}>{space.name}</option>)}
      </select></label></div>
    <div role="tablist" aria-label="모델 학습" className="model-training-tabs">{(['history', 'new'] as const).map((value, index) => <button key={value} type="button" ref={node => { tabButtons.current[index] = node }} role="tab" id={`training-tab-${value}`} aria-controls={`training-panel-${value}`} aria-selected={tab === value} tabIndex={tab === value ? 0 : -1} disabled={pending}
      onClick={() => changeTab(value)} onKeyDown={event => { if (['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) { event.preventDefault(); const next = event.key === 'Home' ? 0 : event.key === 'End' ? 1 : 1 - index; changeTab(next === 0 ? 'history' : 'new'); tabButtons.current[next]?.focus() } }}>{value === 'history' ? '학습 이력' : '새 학습'}</button>)}</div>
    {error && <p role="alert">{error}</p>}
    {tab === 'history' ? <div role="tabpanel" id="training-panel-history" aria-labelledby="training-tab-history" className="model-training-history">
      <div className="model-training-toolbar"><p>접수한 학습 상태와 산출물을 확인하세요. 진행 중인 학습은 자동으로 갱신합니다.</p><button type="button" disabled={loading || !workspaceId} onClick={() => { setError(''); setAttempt(value => value + 1) }}>새로고침</button><button type="button" disabled={!workspaceId} onClick={() => changeTab('new')}>새 학습 시작</button></div>
      {focusId && <p role="status">학습을 접수했습니다. 목록에서 진행 상태를 확인할 수 있습니다.</p>}
      {loading && <p role="status">학습 이력을 갱신하고 있습니다.</p>}
      <RunTable rows={history?.workspaceId === workspaceId ? history.rows : []} workspaceId={workspaceId} focusId={focusId} />
    </div> : <div role="tabpanel" id="training-panel-new" aria-labelledby="training-tab-new" className="model-training-new">
      <form className="model-training-form" onSubmit={submit} aria-busy={pending}><fieldset disabled={pending || !workspaceId}>
        <legend>학습 입력 설정</legend><label>학습 이름 <input required aria-label="학습 이름" maxLength={200} value={name} onChange={event => setName(event.target.value)} /></label>
        <label>이미지 데이터셋 <select required aria-label="이미지 데이터셋" value={datasetId} onChange={event => { resetDataset(); setDatasetId(event.target.value); setError('') }}><option value="">선택</option>{targets.filter(target => target.workspaceId === workspaceId).map(target => <option key={target.datasetId} value={target.datasetId}>{target.name}</option>)}</select></label>
        <label>이미지 버전 <select required aria-label="이미지 버전" value={versionId} disabled={!datasetId || !versions.length} onChange={event => { setVersionId(event.target.value); setLabelVersions([]); setLabelId(''); setSnapshot(null); setError('') }}><option value="">선택</option>{versions.map(version => <option key={version.versionId} value={version.versionId}>v{version.versionNumber} · {version.name} · 이미지 {version.imageCount}개</option>)}</select></label>
        <label>연관 라벨 버전 <select required aria-label="연관 라벨 버전" value={labelId} disabled={!versionId || !labelVersions.length} onChange={event => { setLabelId(event.target.value); setSnapshot(null); setError('') }}><option value="">선택</option>{labelVersions.map(version => <option key={version.labelVersionId} value={version.labelVersionId}>v{version.versionNumber} · {version.name}</option>)}</select></label>
        <p className="model-training-help">이미지 버전에 연결된 라벨만 선택할 수 있습니다. 이미지 버전을 변경하면 라벨 선택이 해제됩니다.</p>
        {versionId && <p><a href={`/datasets/labels?datasetId=${encodeURIComponent(datasetId)}&versionId=${encodeURIComponent(versionId)}`}>이 이미지 버전의 라벨 관리</a></p>}
        {snapshot && <p role="status" className={ready ? 'training-label-ready' : 'training-label-incomplete'}>라벨 입력 {snapshot.images.filter(image => image.labels.length > 0).length} / {imageCount}개 · 클래스 {snapshot.labels.length}개{!ready && ' · 미입력 라벨을 완성한 뒤 실행하세요.'}</p>}
        <label>학습 스테이지 <select required aria-label="학습 스테이지" value={stageId} onChange={event => setStageId(event.target.value)}><option value="">선택</option>{stages.map(stage => <option key={stage.stageVersionId} value={stage.stageVersionId}>{stage.name} · v{stage.versionNumber}</option>)}</select></label>
        <p className="model-training-help">images·labels 입력과 model 출력이 있는 공개 스테이지를 사용합니다. 학습 매개변수는 선택한 스테이지 버전에 저장된 설정을 따릅니다.</p>
        {!stages.length && <p>선택 가능한 학습 스테이지가 없습니다. <a href="/stages/image-processing">스테이지 편집</a>에서 학습 스테이지를 준비하세요.</p>}
        <div className="model-training-actions"><button type="submit" disabled={!ready || !stageId}>{pending ? '학습 접수 중…' : '학습 실행'}</button><button type="button" onClick={() => changeTab('history')}>학습 이력으로</button></div>
      </fieldset></form>
    </div>}
  </section>
}
