import { useEffect, useRef, useState, type PointerEvent } from 'react'
import { inferenceImage, type ImagePrediction, type InferenceResults } from '../api/modelInference'
import DatasetFileGridScroll from './DatasetFileGridScroll'
import ClassificationMetrics from './ClassificationMetrics'

function ImageModal({ rows, index, onIndex, onClose, accessToken, runId }: { rows: ImagePrediction[]; index: number; onIndex: (index: number) => void; onClose: () => void; accessToken: string; runId: string }) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [url, setUrl] = useState('')
  const [error, setError] = useState('')
  const row = rows[index]
  useEffect(() => { dialog.current?.showModal() }, [])
  useEffect(() => {
    const controller = new AbortController(); let objectUrl = ''; setUrl(''); setError('')
    if (row.imageId) inferenceImage(accessToken, runId, row, controller.signal).then(blob => {
      if (!controller.signal.aborted) { objectUrl = URL.createObjectURL(blob); setUrl(objectUrl) }
    }).catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '이미지 조회 실패') })
    else setError('연결된 원본 이미지를 찾을 수 없습니다.')
    return () => { controller.abort(); if (objectUrl) URL.revokeObjectURL(objectUrl) }
  }, [accessToken, runId, row])
  return <dialog ref={dialog} className="dataset-detail-modal prediction-image-modal" aria-labelledby="prediction-image-title" onClose={onClose}>
    <div className="dataset-detail-heading"><h2 id="prediction-image-title">{row.imagePath}</h2><button type="button" onClick={() => dialog.current?.close()}>닫기</button></div>
    <div className="prediction-modal-content"><div>{error && <p role="alert">{error}</p>}{url ? <img className="prediction-original" src={url} alt={row.imagePath} /> : !error && <p role="status">원본 이미지를 불러오고 있습니다.</p>}</div><div className="prediction-modal-metadata">
    <dl className="model-training-summary"><dt>예측 클래스</dt><dd>{row.predictedClass ?? '-'}</dd><dt>신뢰도</dt><dd>{row.confidence == null ? '-' : (row.confidence * 100).toFixed(2) + '%'}</dd><dt>상태</dt><dd>{row.status === 'SUCCEEDED' ? '성공' : '실패'}</dd></dl>
    {row.error && <p role="alert">{row.error}</p>}
    <ul>{row.scores.map(score => <li key={score.label}>{score.label}: {(score.confidence * 100).toFixed(2)}%</li>)}</ul></div></div>
    <div className="model-training-toolbar prediction-modal-navigation"><button type="button" disabled={index === 0} onClick={() => onIndex(index - 1)}>이전 이미지</button><span>{index + 1} / {rows.length}</span><button type="button" disabled={index + 1 === rows.length} onClick={() => onIndex(index + 1)}>다음 이미지</button></div>
  </dialog>
}
export default function ImagePredictionResults({ results, accessToken, runId }: { results: InferenceResults; accessToken: string; runId: string }) {
  const [query, setQuery] = useState('')
  const [label, setLabel] = useState('')
  const [state, setState] = useState('')
  const [selected, setSelected] = useState<number | null>(null)
  const [widths, setWidths] = useState([34, 17, 12, 12, 25])
  const drag = useRef<{ index: number; start: number; sizes: number[] } | null>(null)
  const columns = ['이미지', '예측 클래스', '신뢰도', '처리 상태', '오류']
  const rows = results.images.filter(row => row.imagePath.toLowerCase().includes(query.toLowerCase()) && (!label || row.predictedClass === label) && (!state || row.status === state))
  function resize(index: number, delta: number, sizes: number[]) {
    const change = Math.max(Math.min(64, sizes[index]) - sizes[index], Math.min(delta, sizes[index + 1] - Math.min(64, sizes[index + 1])))
    const total = sizes.reduce((a, b) => a + b, 0); setWidths(sizes.map((width, i) => (width + (i === index ? change : i === index + 1 ? -change : 0)) / total * 100))
  }
  function start(event: PointerEvent<HTMLSpanElement>, index: number) {
    if (event.button !== 0) return
    event.preventDefault(); drag.current = { index, start: event.clientX, sizes: Array.from(event.currentTarget.closest('tr')!.querySelectorAll('th'), th => th.getBoundingClientRect().width) }; event.currentTarget.setPointerCapture(event.pointerId)
  }
  return <div className="prediction-results">
    {results.metrics && <ClassificationMetrics metrics={results.metrics} />}
    {!!results.images.length && <><div className="model-training-toolbar"><label>이미지 검색 <input aria-label="이미지 검색" value={query} onChange={event => setQuery(event.target.value)} /></label>
      <label>예측 클래스 <select aria-label="예측 클래스 필터" value={label} onChange={event => setLabel(event.target.value)}><option value="">전체</option>{results.classes.map(value => <option key={value}>{value}</option>)}</select></label>
      <label>처리 상태 <select aria-label="처리 상태 필터" value={state} onChange={event => setState(event.target.value)}><option value="">전체</option><option value="SUCCEEDED">성공</option><option value="FAILED">실패</option></select></label><span>{rows.length} / {results.images.length}개</span></div>
      <DatasetFileGridScroll label="이미지별 추론 결과"><table className="dataset-table"><colgroup>{widths.map((width, index) => <col key={index} style={{ width: `${width}%` }} />)}</colgroup><thead><tr>{columns.map((name, index) => <th key={name} scope="col">{name}{index < columns.length - 1 && <span role="separator" aria-label={`${name} 열 너비`} aria-orientation="vertical" tabIndex={0} className="column-resize-handle" onPointerDown={event => start(event, index)} onPointerMove={event => { if (drag.current) resize(index, event.clientX - drag.current.start, drag.current.sizes) }} onPointerUp={() => { drag.current = null }} onPointerCancel={() => { drag.current = null }} onLostPointerCapture={() => { drag.current = null }} onKeyDown={event => { if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') { event.preventDefault(); resize(index, event.key === 'ArrowLeft' ? -16 : 16, Array.from(event.currentTarget.closest('tr')!.querySelectorAll('th'), th => th.getBoundingClientRect().width)) } }} />}</th>)}</tr></thead>
        <tbody>{rows.map((row, index) => <tr className="prediction-row" key={row.imagePath} tabIndex={0} aria-label={`${row.imagePath} 추론 상세`} onClick={() => setSelected(index)} onKeyDown={event => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); setSelected(index) } }}><th scope="row"><button type="button" className="dataset-name-button" aria-haspopup="dialog" onClick={event => { event.stopPropagation(); setSelected(index) }}>{row.imagePath}</button></th><td>{row.predictedClass ?? '-'}</td><td>{row.confidence == null ? '-' : (row.confidence * 100).toFixed(2) + '%'}</td><td>{row.status === 'SUCCEEDED' ? '성공' : '실패'}</td><td>{row.error ?? '-'}</td></tr>)}{!rows.length && <tr><td colSpan={5}>필터에 맞는 이미지가 없습니다.</td></tr>}</tbody></table></DatasetFileGridScroll></>}
    {!results.images.length && !results.metrics && <p>이미지별 분류 결과가 없습니다. 실행 정보 탭에서 산출물을 확인하세요.</p>}
    {selected !== null && rows[selected] && <ImageModal rows={rows} index={selected} onIndex={setSelected} onClose={() => setSelected(null)} accessToken={accessToken} runId={runId} />}
  </div>
}
