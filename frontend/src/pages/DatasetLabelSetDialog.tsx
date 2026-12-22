import { useEffect, useRef, useState } from 'react'
import { fetchLabelSets, saveLabelSet, type LabelSet, type LabelDefinitions, type LabelSettings } from '../api/datasetLabels'
import { VersionTable } from './DatasetVersionPanel'
import { LabelAttributesDialog } from './LabelAttributes'

type Row = LabelSettings & { name: string }
type Draft = { labelSetId: string; name: string; rows: Row[] }
const blankRow = (name = ''): Row => ({ name, displayName: '', color: '#4976d6', description: '', attributes: [] })
const columns = ['라벨명', '표시 이름', '색상 선택', '설명', '라벨 속성 정의']

function rowsOf({ labels, settings }: LabelDefinitions): Row[] {
  return labels.map(name => {
    const info = settings && Object.hasOwn(settings, name) ? settings[name] : null
    return info ? { ...info, name, displayName: info.displayName ?? '', description: info.description ?? '' } : blankRow(name)
  })
}

export default function DatasetLabelSetDialog({ datasetId, accessToken, current, activeId, onImport, onClose }: {
  datasetId: string; accessToken: string; current: LabelDefinitions; activeId?: string
  onImport: (set: LabelSet) => void; onClose: () => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [sets, setSets] = useState<LabelSet[] | null>(null)
  const [selectedId, setSelectedId] = useState('')
  const [draft, setDraft] = useState<Draft | null>(null)
  const [editing, setEditing] = useState<number | null>(null)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)
  const selected = sets?.find(set => set.labelSetId === selectedId)

  useEffect(() => {
    if (dialog.current && !dialog.current.open) dialog.current.showModal()
  }, [])

  useEffect(() => {
    const controller = new AbortController()
    fetchLabelSets(datasetId, accessToken, controller.signal)
      .then(items => {
        if (controller.signal.aborted) return
        setSets(items)
        setSelectedId(items.find(item => item.labelSetId === activeId)?.labelSetId ?? items[0]?.labelSetId ?? '')
      }).catch(reason => {
        if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '라벨셋 목록을 불러오지 못했습니다.')
      })
    return () => controller.abort()
  }, [datasetId, accessToken, activeId, attempt])

  function updateRow(index: number, patch: Partial<Row>) {
    if (!draft) return
    setDraft({ ...draft, rows: draft.rows.map((row, i) => i === index ? { ...row, ...patch } : row) })
  }

  async function save(set: Draft) {
    if (busy) return
    setError('')
    const names = set.rows.map(row => row.name.trim())
    if (!names.length || names.some(label => !label) || new Set(names).size !== names.length) {
      setError('라벨을 하나 이상 입력하고 빈 이름과 중복을 확인해 주세요.')
      return
    }
    setBusy(true)
    try {
      const settings = Object.fromEntries(set.rows.map(({ name, displayName, description, ...rest }) =>
        [name.trim(), { ...rest, displayName: displayName.trim(), description: description.trim() }]))
      const saved = await saveLabelSet(datasetId, accessToken, { name: set.name.trim(), labels: names, settings }, set.labelSetId)
      setSets(previous => [...(previous ?? []).filter(item => item.labelSetId !== saved.labelSetId), saved]
        .sort((first, second) => first.name.localeCompare(second.name, 'ko')))
      setSelectedId(saved.labelSetId)
      if (saved.labelSetId === activeId) onImport(saved)
      setDraft(null)
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : '라벨셋을 저장하지 못했습니다.')
    } finally {
      setBusy(false)
    }
  }

  return <dialog className="dataset-detail-modal label-set-dialog" ref={dialog}
    aria-labelledby="label-set-dialog-title" onClose={onClose} onCancel={event => { if (busy) event.preventDefault() }}>
    <div className="dataset-detail-heading">
      <h2 id="label-set-dialog-title">{draft ? draft.labelSetId ? '라벨셋 편집' : '라벨셋 생성' : '라벨셋 불러오기'}</h2>
      <button type="button" className="secondary-action" disabled={busy} onClick={() => dialog.current?.close()}>닫기</button>
    </div>
    {error && <p role="alert">{error}</p>}
    {!sets ? error ? <button type="button" className="secondary-action" onClick={() => {
      setError('')
      setAttempt(value => value + 1)
    }}>목록 다시 불러오기</button> : <p role="status">라벨셋을 불러오고 있습니다.</p>
      : draft ? <form className="dataset-form" onSubmit={event => { event.preventDefault(); void save(draft) }}>
        <div className="label-inline">
          <label>라벨셋 이름<input required maxLength={200} value={draft.name}
            disabled={busy} onChange={event => setDraft({ ...draft, name: event.target.value })} /></label>
          <button type="button" className="secondary-action" disabled={busy} onClick={() => {
            setDraft({ ...draft, rows: [...draft.rows, blankRow()] })
            requestAnimationFrame(() => dialog.current?.querySelector<HTMLInputElement>('tbody tr:last-child input')?.focus())
          }}>라벨 추가</button>
        </div>
        <VersionTable key="edit" labels={[...columns, '삭제']} initialWidths={[18, 18, 12, 25, 17, 10]}
          caption={`라벨 ${draft.rows.length}개`}>
          {!draft.rows.length && <tr><td colSpan={6}>라벨 추가를 눌러 첫 행을 입력하세요.</td></tr>}
          {draft.rows.map((row, i) => <tr key={i}>
            <td><input aria-label={`라벨명 ${i + 1}`} required maxLength={200} disabled={busy} value={row.name}
              onChange={event => updateRow(i, { name: event.target.value })} /></td>
            <td><input aria-label={`표시 이름 ${i + 1}`} maxLength={200} disabled={busy} value={row.displayName}
              placeholder={row.name} onChange={event => updateRow(i, { displayName: event.target.value })} /></td>
            <td><input aria-label={`색상 선택 ${i + 1}`} type="color" disabled={busy} value={row.color}
              onChange={event => updateRow(i, { color: event.target.value })} /></td>
            <td><input aria-label={`설명 ${i + 1}`} disabled={busy} value={row.description}
              onChange={event => updateRow(i, { description: event.target.value })} /></td>
            <td><button type="button" className="secondary-action" disabled={busy}
              onClick={() => setEditing(i)}>{row.attributes.length ? `속성 ${row.attributes.length}개` : '속성 정의'}</button></td>
            <td><button type="button" className="secondary-action" disabled={busy} aria-label={`라벨 ${i + 1} 제거`}
              onClick={() => setDraft({ ...draft, rows: draft.rows.filter((_, index) => index !== i) })}>제거</button></td>
          </tr>)}
        </VersionTable>
        <div className="label-inline">
          <button type="button" className="secondary-action" disabled={busy} onClick={() => { setDraft(null); setError('') }}>취소</button>
          <button className="primary-action" disabled={busy || !draft.name.trim() || !draft.rows.length}>{busy ? '저장 중…' : '라벨셋 저장'}</button>
        </div>
      </form> : <div className="dataset-form">
        {sets.length > 0 ? <label>저장된 라벨셋
          <select value={selectedId} onChange={event => setSelectedId(event.target.value)}>
            {sets.map(set => <option key={set.labelSetId} value={set.labelSetId}>{set.name}</option>)}
          </select>
        </label> : <p>저장된 라벨셋이 없습니다.</p>}
        {selected && <VersionTable key="preview" labels={columns} initialWidths={[18, 18, 12, 28, 24]}
          caption={`라벨 ${selected.labels.length}개`}>
          {rowsOf(selected).map(row => <tr key={row.name}>
            <th scope="row">{row.name}</th><td>{row.displayName || row.name}</td>
            <td><span className="label-swatch" style={{ backgroundColor: row.color }} /> {row.color}</td>
            <td>{row.description || '—'}</td><td>{row.attributes.map(field => field.name).join(', ') || '—'}</td>
          </tr>)}
        </VersionTable>}
        <div className="label-inline">
          <button type="button" className="secondary-action"
            onClick={() => setDraft({ labelSetId: '', name: '', rows: [] })}>빈 라벨셋 생성</button>
          <button type="button" className="secondary-action" disabled={!current.labels.length}
            title={current.labels.length ? '현재 화면의 라벨과 설정을 복사해 새 라벨셋을 만듭니다.' : '현재 화면에 복사할 라벨이 없습니다.'}
            onClick={() => setDraft({ labelSetId: '', name: '', rows: rowsOf(current) })}>현재 버전으로 생성</button>
          {selected && <>
            <button type="button" className="secondary-action"
              onClick={() => setDraft({ ...selected, rows: rowsOf(selected) })}>라벨셋 편집</button>
            <button type="button" className="primary-action" onClick={() => {
              onImport(selected)
              dialog.current?.close()
            }}>불러오기</button>
          </>}
        </div>
      </div>}
    {draft && editing !== null && <LabelAttributesDialog name={draft.rows[editing].name || `라벨 ${editing + 1}`}
      attributes={draft.rows[editing].attributes} onClose={() => setEditing(null)}
      onApply={attributes => { updateRow(editing, { attributes }); setEditing(null) }} />}
  </dialog>
}
