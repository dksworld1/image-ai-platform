import { useEffect, useRef, useState } from 'react'
import { artifactTitle, origins, provenanceRequest, type Page, type Summary } from '../api/provenance'
import DatasetFileGridScroll from './DatasetFileGridScroll'
import { LineageDialog } from './ArtifactLineage'

const columns = ['이름 / 출력 포트', '종류', '생성 원천', '파이프라인', '생성 시각', '생성자', 'ID / 계통']
type Props = { accessToken: string; workspaceId: string; selected: string; onSelect: (value: Summary) => void }

export default function ArtifactGrid({ accessToken, workspaceId, selected, onSelect }: Props) {
  const [filters, setFilters] = useState<Record<string, string>>({})
  const [page, setPage] = useState<Page>({ items: [] })
  const [cursors, setCursors] = useState<string[]>([])
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(true)
  const [inspect, setInspect] = useState('')
  const [widths, setWidths] = useState([22, 10, 10, 17, 17, 11, 13])
  const drag = useRef<{ x: number; sizes: number[] } | null>(null)
  function resize(i: number, delta: number, sizes: number[]) {
    const change = Math.max(72 - sizes[i], Math.min(delta, sizes[i + 1] - 72))
    const sum = sizes.reduce((a, b) => a + b)
    setWidths(sizes.map((size, j) => 100 * (size + (j === i ? change : j === i + 1 ? -change : 0)) / sum))
  }
  function filter(key: string, value: string) {
    setFilters(prev => ({ ...prev, [key]: value })); setCursors([])
  }
  useEffect(() => {
    const controller = new AbortController()
    setBusy(true); setError('')
    const query = new URLSearchParams({ workspaceId, limit: '25' })
    if (cursors.length) query.set('cursor', cursors[cursors.length - 1])
    for (const [key, value] of Object.entries(filters)) {
      if (!value.trim()) continue
      if (key === 'from' || key === 'until') {
        const date = new Date(value + 'T00:00:00')
        if (key === 'until') date.setDate(date.getDate() + 1)
        query.set(key, date.toISOString())
      } else query.set(key, value.trim())
    }
    const timer = setTimeout(() => {
      provenanceRequest<Page>(accessToken, '?' + query, controller.signal)
        .then(data => { if (!controller.signal.aborted) setPage(data) })
        .catch(e => { if (!controller.signal.aborted) setError(e.message) })
        .finally(() => { if (!controller.signal.aborted) setBusy(false) })
    }, 250)
    return () => { controller.abort(); clearTimeout(timer) }
  }, [accessToken, workspaceId, filters, cursors])
  return <div className="artifact-grid" onKeyDown={e => { if (e.key === 'Enter' && e.target instanceof HTMLInputElement) e.preventDefault() }}>
    <div className="artifact-filters">
      <input type="search" aria-label="아티팩트 검색" placeholder="학습·추론명, 원본명, 설명, ID 검색" value={filters.q || ''} onChange={e => filter('q', e.target.value)} />
      <select aria-label="생성 원천" value={filters.originType || ''} onChange={e => filter('originType', e.target.value)}>
        <option value="">모든 원천</option>{Object.entries(origins).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
      </select>
      <input aria-label="종류" placeholder="종류 (model 등)" value={filters.dataType || ''} onChange={e => filter('dataType', e.target.value)} />
      <input aria-label="스키마" placeholder="스키마" value={filters.schemaName || ''} onChange={e => filter('schemaName', e.target.value)} />
      <input aria-label="생성자" placeholder="생성자" value={filters.creator || ''} onChange={e => filter('creator', e.target.value)} />
      <label>생성일 <input type="date" aria-label="시작일" value={filters.from || ''} onChange={e => filter('from', e.target.value)} /></label>
      <label>~ <input type="date" aria-label="종료일" value={filters.until || ''} onChange={e => filter('until', e.target.value)} /></label>
      <label><input type="checkbox" checked={!!filters.finalOnly} onChange={e => filter('finalOnly', e.target.checked ? 'true' : '')} /> 최종 출력만</label>
      <button type="button" onClick={() => { setFilters({}); setCursors([]) }}>필터 초기화</button>
    </div>
    {error ? <p role="alert">{error}</p> : <DatasetFileGridScroll label="사용 가능한 아티팩트">
      <table className="dataset-table" aria-busy={busy}>
        <colgroup>{widths.map((width, i) => <col key={i} style={{ width: width + '%' }} />)}</colgroup>
        <thead><tr>{columns.map((label, i) => <th key={label} scope="col">{label}
          {i < columns.length - 1 && <span className="column-resize-handle" role="separator" aria-label={label + ' 열 너비'} aria-orientation="vertical" tabIndex={0}
            onPointerDown={e => {
              if (e.button !== 0) return
              e.preventDefault(); e.currentTarget.setPointerCapture(e.pointerId)
              drag.current = { x: e.clientX, sizes: Array.from(e.currentTarget.closest('tr')!.cells, c => c.getBoundingClientRect().width) }
            }}
            onPointerMove={e => { if (drag.current) resize(i, e.clientX - drag.current.x, drag.current.sizes) }}
            onLostPointerCapture={() => { drag.current = null }}
            onKeyDown={e => {
              if (!['ArrowLeft','ArrowRight'].includes(e.key)) return
              e.preventDefault()
              resize(i, e.key === 'ArrowLeft' ? -16 : 16, Array.from(e.currentTarget.closest('tr')!.cells, c => c.getBoundingClientRect().width))
            }} />}
        </th>)}</tr></thead>
        <tbody>{!busy && page.items.map(a => <tr key={a.artifactId} aria-selected={selected === a.artifactId} onClick={() => onSelect(a)}>
          <th scope="row"><button type="button" aria-pressed={selected === a.artifactId}>{artifactTitle(a)}</button>
            <small>{a.finalPorts || a.outputPort || a.datasetKind}</small></th>
          <td>{a.dataType}<small>{a.schemaName}</small></td>
          <td>{a.trainingId ? '학습' : a.inferenceId ? '추론' : origins[a.originType]}</td>
          <td>{a.pipelineName ? a.pipelineName + ' v' + a.pipelineVersion : a.stageName || '—'}</td>
          <td>{new Date(a.createdAt).toLocaleString('ko-KR', { timeZoneName: 'short' })}</td>
          <td>{a.creator}</td>
          <td><code title={a.artifactId}>{a.artifactId.slice(0, 8)}</code> <button type="button" onClick={e => { e.stopPropagation(); setInspect(a.artifactId) }}>계통</button></td>
        </tr>)}
        {(busy || !page.items.length) && <tr><td colSpan={columns.length}>{busy ? '조회 중…' : '조건에 맞는 아티팩트가 없습니다.'}</td></tr>}</tbody>
      </table>
    </DatasetFileGridScroll>}
    <nav><button type="button" disabled={busy || !cursors.length} onClick={() => setCursors(cursors.slice(0, -1))}>이전</button>
      {cursors.length + 1} 페이지
      <button type="button" disabled={busy || !!error || !page.nextCursor} onClick={() => setCursors([...cursors, page.nextCursor!])}>다음</button>
    </nav>
    {inspect && <LineageDialog accessToken={accessToken} workspaceId={workspaceId} id={inspect} onClose={() => setInspect('')} />}
  </div>
}
