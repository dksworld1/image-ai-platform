import './TrainingLineage.css'
import { useEffect, useMemo, useState } from 'react'
import { isActiveTraining, trainingRequest, type TrainingDetail } from '../api/modelTraining'
import { indexTrace, portTitle, type Binding, type TrainingTrace } from '../api/trainingLineage'
import { LineageDialog, RunLineage } from './ArtifactLineage'

const statuses: Record<string, string> = {
  WAITING: '대기', QUEUED: '접수', PREPARING: '준비 중', RESERVED: '예약', STARTING: '시작 중',
  RUNNING: '실행 중', FINALIZING: '출력 확정 중', SUCCEEDED: '성공', FAILED: '실패',
  SKIPPED: '건너뜀', TIMED_OUT: '시간 초과', CANCELLED: '취소',
}
function Status({ value }: { value: string }) {
  return <span className={'training-status training-status-' + value.toLowerCase()}>{statuses[value] || value}</span>
}
function timestamp(value: string) {
  return new Date(value).toLocaleString('ko-KR', { month: '2-digit', day: '2-digit', hour: '2-digit',
    minute: '2-digit', second: '2-digit', fractionalSecondDigits: 3, hour12: false })
}
function interval(run: { startedAt: string; finishedAt: string | null }) {
  return <small>{timestamp(run.startedAt)} – {run.finishedAt ? timestamp(run.finishedAt) : '진행 중'}</small>
}

type Props = { accessToken: string; detail: TrainingDetail; refresh: number }
export default function TrainingLineage({ accessToken, detail, refresh }: Props) {
  const { run, pipelineName, stageName } = detail.item
  const [trace, setTrace] = useState<TrainingTrace>()
  const [error, setError] = useState('')
  const linked = !!(run.pipelineRunId || run.stageRunId)
  const active = isActiveTraining(run.status)
  useEffect(() => {
    if (!linked) return
    const controller = new AbortController()
    setError('')
    trainingRequest<TrainingTrace>(accessToken, '/runs/' + encodeURIComponent(run.runId) + '/lineage', controller.signal)
      .then(data => { if (!controller.signal.aborted) setTrace(data) })
      .catch(e => { if (!controller.signal.aborted) { setTrace(undefined); setError(e.message) } })
    return () => controller.abort()
  }, [accessToken, run.runId, linked, active, refresh])
  if (!linked) return <p>실행 계통 · {active ? '입력을 준비하고 있습니다.' : '연결된 실행이 없습니다.'}</p>
  if (error) return <>
    <p role="alert">실행 계통 조회 실패 · {error}</p>
    <RunLineage accessToken={accessToken} workspaceId={run.workspaceId} inputs={detail.inputArtifacts}
      files={detail.files} name={pipelineName || stageName} />
  </>
  if (!trace) return <p role="status">실행 계통을 불러오는 중입니다.</p>
  return <TraceView trace={trace} accessToken={accessToken} workspaceId={run.workspaceId} trainingId={run.runId} />
}

export function TraceView({ trace, accessToken, workspaceId, trainingId }: {
  trace: TrainingTrace; accessToken: string; workspaceId: string; trainingId: string
}) {
  const [selected, setSelected] = useState('')
  const { bindings, artifacts, producer, ancestry } = useMemo(() => indexTrace(trace), [trace])
  const { pipeline, stages, processors, attempts } = trace
  function chip(port: Binding, open: (id: string) => void = setSelected, current?: string) {
    const row = artifacts.get(port.artifactId)
    const source = !port.output && producer(port.artifactId)
    const origin = !port.output && !source && row?.originType === 'PROCESSOR_OUTPUT' && (row.trainingName || row.inferenceName || row.pipelineName)
    return <button type="button" className="trace-chip" key={port.portName} title={port.artifactId}
      disabled={current === port.artifactId} onClick={() => open(port.artifactId)}>
      <span>{port.portName}</span>
      <strong>{row ? portTitle(row) : '이름 미확인'}</strong>
      <span className="trace-kind">{row?.dataType || '종류 미확인'}</span>
      <code>{port.artifactId.slice(0, 8)}</code>
      {origin && <small>← {origin}</small>}
      {source && <small>← {source.stage.order}단계 · {source.processor.label || source.processor.name} / {source.output.portName}</small>}
    </button>
  }
  function ports(type: Binding['ownerType'], id: string, output: boolean, label: string) {
    const rows = bindings(type, id, output)
    return <div className="trace-ports"><b>{label}</b><div>
      {rows.length ? rows.map(port => chip(port)) : <small>기록 없음</small>}
    </div></div>
  }
  function creationPath(id: string, open: (id: string) => void) {
    const path = ancestry(id)
    if (!path.length) return null
    return <section className="trace-path" aria-label="선택한 아티팩트의 생성 경로">
      <h3>이 학습에서의 생성 경로</h3>
      <p>각 시도에 전달된 입력과 선택한 결과로 이어진 출력을 표시합니다.</p>
      <ol>{path.map(({ output, inputs, attempt, processor, stage }) =>
        <li key={output.artifactId}>
          <div>{inputs.length ? inputs.map(input => chip(input, open, id)) : <small>입력 없음</small>}</div>
          <div><b>{stage.order}단계 · {stage.label || stage.name}</b> → {processor.label || processor.name}
            <small>시도 {attempt.attemptNumber} · {attempt.attemptId}</small></div>
          <div>{chip(output, open, id)}</div>
        </li>)}</ol>
    </section>
  }
  return <section className="training-trace" aria-label="학습 실행 계통">
    <header><h2>실행 계통</h2><span>스테이지 {stages.length} · 프로세서 {processors.length} · 시도 {attempts.length}</span></header>
    <div className="trace-head">
      <div className="trace-title"><strong>{pipeline ? pipeline.name + ' · v' + pipeline.versionNo : '단일 스테이지 실행'}</strong>
        {pipeline && <><Status value={pipeline.status} />{interval(pipeline)}</>}</div>
      <dl className="trace-ids">
        <div><dt>학습 실행 ID</dt><dd>{trainingId}</dd></div>
        {pipeline && <>
          <div><dt>파이프라인 ID</dt><dd>{pipeline.pipelineId}</dd></div>
          <div><dt>파이프라인 버전 ID</dt><dd>{pipeline.versionId}</dd></div>
          <div><dt>파이프라인 실행 ID</dt><dd>{pipeline.runId}</dd></div>
        </>}
      </dl>
      {pipeline && ports('PIPELINE', pipeline.runId, false, '전체 입력')}
    </div>
    <p>시작 시각 순으로 표시합니다. 아티팩트를 선택하면 생성 경로를 확인할 수 있습니다.</p>
    {!stages.length && <p>아직 실행된 스테이지가 없습니다.</p>}
    {stages.map((stage, index) => {
      const children = processors.filter(p => p.stageRunId === stage.runId)
      return <details className="trace-stage" open key={stage.runId}>
        <summary><span className="trace-number">{index + 1}</span>
          <strong>{stage.name} · v{stage.versionNo}</strong>
          {stage.label && stage.label !== stage.name && <span>{stage.label}</span>}
          <Status value={stage.status} />{interval(stage)}
        </summary>
        <div className="trace-body">
          <dl className="trace-ids">
            <div><dt>스테이지 ID</dt><dd>{stage.stageId}</dd></div>
            <div><dt>버전 ID</dt><dd>{stage.versionId}</dd></div>
            <div><dt>스테이지 실행 ID</dt><dd>{stage.runId}</dd></div>
            {stage.nodeId && <div><dt>스테이지 노드 ID</dt><dd>{stage.nodeId}</dd></div>}
          </dl>
          {ports('STAGE', stage.runId, false, '단계 입력')}
          {children.map((processor, position) => {
            const runs = attempts.filter(a => a.processorRunId === processor.runId)
            return <article key={processor.runId}>
              <div className="trace-title"><b>프로세서 {index + 1}.{position + 1}</b>
                <strong>{processor.name} · v{processor.versionNo}</strong>
                {processor.label && processor.label !== processor.name && <span>{processor.label}</span>}
                <Status value={processor.status} />
                {processor.useGpu != null && <small>{processor.useGpu ? 'GPU' : 'CPU'}</small>}
              </div>
              <dl className="trace-ids">
                <div><dt>프로세서 ID</dt><dd>{processor.processorId}</dd></div>
                <div><dt>버전 ID</dt><dd>{processor.versionId}</dd></div>
                <div><dt>프로세서 실행 ID</dt><dd>{processor.runId}</dd></div>
                <div><dt>프로세서 노드 ID</dt><dd>{processor.nodeId}</dd></div>
              </dl>
              {!runs.length && <small>실행 시도 없음</small>}
              {runs.map(attempt => <div key={attempt.attemptId} className="trace-attempt">
                <div className="trace-title"><strong>시도 {attempt.attemptNumber}</strong>
                  <code>Attempt ID · {attempt.attemptId}</code>
                  <Status value={attempt.status} />{interval(attempt)}
                  {attempt.exitCode != null && <small>종료 코드 {attempt.exitCode}</small>}
                </div>
                {ports('ATTEMPT', attempt.attemptId, false, '시도 입력')}
                {ports('ATTEMPT', attempt.attemptId, true, '시도 출력')}
              </div>)}
            </article>
          })}
          {ports('STAGE', stage.runId, true, '단계 출력')}
        </div>
      </details>
    })}
    {pipeline && <footer>{ports('PIPELINE', pipeline.runId, true, '최종 출력')}</footer>}
    {selected && <LineageDialog id={selected} workspaceId={workspaceId} accessToken={accessToken}
      renderPath={creationPath} onClose={() => setSelected('')} />}
  </section>
}
