import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { createPortal } from 'react-dom'
import { artifactTitle, origins, provenanceRequest, type Detail, type Edge, type Page, type Summary } from '../api/provenance'

type Context = { accessToken: string; workspaceId: string }
const date = (iso?: string) => iso ? new Date(iso).toLocaleString('ko-KR', { timeZoneName: 'short' }) : '—'
function jobLink(row: Summary | Edge, space: string) {
  const id = row.trainingId || row.inferenceId
  return id && <a href={'/model-' + (row.trainingId ? 'training' : 'inference') + '/runs/' + encodeURIComponent(id) + '?workspaceId=' + encodeURIComponent(space)}
    target="_blank" rel="noreferrer">{row.trainingName || row.inferenceName} ↗</a>
}

function FileList({ accessToken, id }: { accessToken: string; id: string }) {
  const [items, setItems] = useState<Detail['fileItems']>([])
  const [cursor, setCursor] = useState<string>()
  const [next, setNext] = useState<string>()
  const [error, setError] = useState('')
  useEffect(() => {
    if (cursor == null) return
    const controller = new AbortController()
    provenanceRequest<Detail>(accessToken, '/' + encodeURIComponent(id) + '/provenance?fileCursor=' + encodeURIComponent(cursor), controller.signal)
      .then(value => {
        if (controller.signal.aborted) return
        setItems(previous => [...previous, ...value.fileItems]); setNext(value.nextFileCursor)
      }).catch(e => { if (!controller.signal.aborted) setError(e.message) })
    return () => controller.abort()
  }, [accessToken, id, cursor])
  return <details onToggle={e => { if (e.currentTarget.open && cursor == null) setCursor('') }}>
    <summary>파일 및 등록 시점 체크섬</summary>
    {error && <p role="alert">{error}</p>}
    {items.map(file => <p key={file.fileId}>{file.name} · {file.sizeBytes.toLocaleString()} bytes
      <small>{file.algorithm} · {file.checksum}</small></p>)}
    {next && <button type="button" disabled={next === cursor} onClick={() => setCursor(next)}>파일 더 보기</button>}
  </details>
}

type TracePath = (id: string, open: (id: string) => void) => ReactNode
export function LineageDialog({ accessToken, workspaceId, id, onClose, renderPath }: Context & {
  id: string; onClose: () => void; renderPath?: TracePath
}) {
  const ref = useRef<HTMLDialogElement>(null)
  const [path, setPath] = useState([id])
  const current = path[path.length - 1]
  const [direction, setDirection] = useState('upstream')
  const [cursor, setCursor] = useState('')
  const [result, setResult] = useState<Detail>()
  const [error, setError] = useState('')
  useEffect(() => {
    const dialog = ref.current!
    dialog.showModal()
    return () => dialog.close()
  }, [])
  useEffect(() => {
    const controller = new AbortController()
    const query = new URLSearchParams({ direction })
    if (cursor) query.set('cursor', cursor)
    setError('')
    provenanceRequest<Detail>(accessToken, '/' + encodeURIComponent(current) + '/provenance?' + query, controller.signal)
      .then(value => {
        if (!controller.signal.aborted) setResult(prev => cursor && prev ? { ...value, links: [...prev.links, ...value.links] } : value)
      }).catch(e => { if (!controller.signal.aborted) setError(e.message) })
    return () => controller.abort()
  }, [current, direction, accessToken, cursor])
  function move(next: string[], side = direction) {
    if (next.at(-1) === current && side === direction) return
    setPath(next); setDirection(side); setResult(undefined); setCursor('')
    ref.current?.scrollTo(0, 0)
  }
  function follow(target: string) {
    move(path.includes(target) ? path.slice(0, path.indexOf(target) + 1) : [...path, target])
  }
  const a = result?.artifact
  const upstream = direction === 'upstream'
  return createPortal(<dialog ref={ref} className="dataset-detail-modal provenance-dialog" aria-label="아티팩트 계통" onCancel={onClose}>
    <header><strong>아티팩트 계통</strong><button type="button" onClick={onClose}>닫기</button></header>
    <nav aria-label="탐색 경로">{path.map((key, index) => <button type="button" key={key} disabled={key === current}
      onClick={() => move(path.slice(0, index + 1))}>{index ? '› ' : ''}{key.slice(0, 8)}</button>)}</nav>
    {error && <p role="alert">{error}</p>}
    {!result && !error && <p role="status">계통을 확인하고 있습니다.</p>}
    {result && a && <>
      <h2>{a.fileName || artifactTitle(a)} · {a.finalPorts || a.outputPort || a.dataType}</h2>
      <code>{a.artifactId}</code> <button type="button" onClick={() => navigator.clipboard.writeText(a.artifactId).catch(() => setError('ID를 직접 복사해 주세요.'))}>ID 복사</button>
      {upstream && renderPath?.(current, follow)}
      <dl>
        <dt>생성 원천</dt><dd>{origins[a.originType]} {a.recordedVia === 'BACKFILL' && '· 기존 이력 복원'} {jobLink(a, workspaceId)}</dd>
        <dt>생성</dt><dd>{date(a.createdAt)} · {a.creator}</dd>
        <dt>내용</dt><dd>{[a.dataType, a.schemaName, a.schemaVersion, a.description].filter(Boolean).join(' · ')} · 파일 {result.files.fileCount}개 · {result.files.sizeBytes.toLocaleString()} bytes</dd>
        {a.datasetName && <><dt>원본</dt><dd>{a.datasetName} v{a.datasetVersionNo} · {a.datasetKind || a.labelName || '라벨'}</dd></>}
        {a.submittedAt && <><dt>접수 → 종료</dt><dd>{date(a.submittedAt)} → {date(a.finishedAt)}</dd></>}
        {a.pipelineName && <><dt>파이프라인</dt><dd>{a.pipelineName} v{a.pipelineVersion}<small>ID {a.pipelineId} · 실행 {a.pipelineRunId}</small></dd></>}
        {a.stageName && <><dt>스테이지</dt><dd>{a.stageName} v{a.stageVersion}<small>ID {a.stageId} · 실행 {a.stageRunId}</small></dd></>}
        {a.attemptId && <><dt>프로세서</dt><dd>{a.processorName}<small>ID {a.processorId} · 실행 {a.processorRunId}</small><small>버전 ID {a.processorVersionId}</small></dd><dt>생성 시도</dt><dd>{a.attemptId} → {a.outputPort}</dd></>}
      </dl>
      {!!result.files.fileCount && <FileList key={a.artifactId} id={a.artifactId} accessToken={accessToken} />}
      <nav><button type="button" aria-pressed={upstream} onClick={() => move(path, 'upstream')}>생성 경로</button>
        <button type="button" aria-pressed={!upstream} onClick={() => move(path, 'downstream')}>사용 이력</button></nav>
      <p>{upstream ? '생성 시도에 전달된 입력입니다.' : '이 아티팩트를 입력받은 실행과 그 출력입니다.'}</p>
      {!result.links.length && <p>조회 가능한 연결이 없습니다.</p>}
      {result.links.map(edge => <article key={edge.edgeId}>
        <div>{jobLink(edge, workspaceId)} {edge.pipelineName} · {edge.stageName || '파이프라인 접수'} · {edge.processorName} · {edge.status}
          <small>{date(edge.startedAt)} · {edge.inputPort} → {edge.outputPort || '출력 없음'}</small></div>
        {edge.artifactId && <button type="button" onClick={() => follow(edge.artifactId!)}>{edge.dataType} · {edge.artifactId.slice(0, 8)} ›</button>}
      </article>)}
      {result.nextCursor && <button type="button" disabled={result.nextCursor === cursor} onClick={() => setCursor(result.nextCursor!)}>더 보기</button>}
    </>}
  </dialog>, document.body)
}

type Port = { portName: string; artifactId: string }
export function RunLineage({ accessToken, workspaceId, inputs, files, name }: Context & {
  inputs?: Record<string, string>; files: Port[]; name: string
}) {
  const [id, setId] = useState('')
  const [rows, setRows] = useState<Summary[]>([])
  const [error, setError] = useState('')
  const sources = Object.entries(inputs ?? {}).map(([portName, artifactId]) => ({ portName, artifactId }))
  const outputs = [...new Map(files.map(f => [f.portName, f])).values()]
  const keys = [...new Set([...sources, ...outputs].map(p => p.artifactId))].join(',')
  useEffect(() => {
    if (!keys) return
    const controller = new AbortController()
    const ids = keys.split(',')
    async function load() {
      const list: Summary[] = []
      for (let i = 0; i < ids.length; i += 100) {
        const query = new URLSearchParams({ workspaceId, ids: ids.slice(i, i + 100).join(','), limit: '100' })
        const page = await provenanceRequest<Page>(accessToken, '?' + query, controller.signal)
        list.push(...page.items)
      }
      if (!controller.signal.aborted) { setRows(list); setError('') }
    }
    load().catch(e => { if (!controller.signal.aborted) setError(e.message) })
    return () => controller.abort()
  }, [accessToken, workspaceId, keys])
  function ports(items: Port[]) {
    return <div>{items.length ? items.map(port => {
      const row = rows.find(r => r.artifactId === port.artifactId)
      return <button key={port.portName} type="button" onClick={() => setId(port.artifactId)}>
        <strong>{port.portName}</strong> · {row && artifactTitle(row)} <small>{port.artifactId.slice(0, 8)}</small>
      </button>
    }) : <span>연결 없음</span>}</div>
  }
  return <section className="run-lineage" aria-label="아티팩트 계통">
    <strong>아티팩트 계통</strong>
    <div className="run-flow">{ports(sources)}<b>→</b><strong>{name}</strong><b>→</b>{ports(outputs)}</div>
    {error && <p role="alert">{error}</p>}
    {id && <LineageDialog accessToken={accessToken} workspaceId={workspaceId} id={id} onClose={() => setId('')} />}
  </section>
}
