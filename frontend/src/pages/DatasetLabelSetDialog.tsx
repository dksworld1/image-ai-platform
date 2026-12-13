import { useEffect, useRef, useState } from 'react'
import { fetchLabelSets, saveLabelSet, type LabelSet } from '../api/datasetLabels'

export default function DatasetLabelSetDialog({ datasetId, accessToken, labels, onImport, onClose }: {
  datasetId: string; accessToken: string; labels: string[]; onImport: (labels: string[]) => void; onClose: () => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const [sets, setSets] = useState<LabelSet[] | null>(null)
  const [selectedId, setSelectedId] = useState('')
  const [draft, setDraft] = useState<LabelSet | null>(null)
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
        setSelectedId(items[0]?.labelSetId ?? '')
      }).catch(reason => {
        if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '라벨셋 목록을 불러오지 못했습니다.')
      })
    return () => controller.abort()
  }, [datasetId, accessToken, attempt])

  async function save(set: LabelSet) {
    if (busy) return
    setError('')
    const names = set.labels.map(label => label.trim())
    if (!names.length || names.some(label => !label) || new Set(names).size !== names.length) {
      setError('라벨을 하나 이상 입력하고 빈 이름과 중복을 확인해 주세요.')
      return
    }
    setBusy(true)
    try {
      const saved = await saveLabelSet(datasetId, accessToken, { name: set.name.trim(), labels: names }, set.labelSetId)
      setSets(previous => [...(previous ?? []).filter(item => item.labelSetId !== saved.labelSetId), saved]
        .sort((first, second) => first.name.localeCompare(second.name, 'ko')))
      setSelectedId(saved.labelSetId)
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
      <h2 id="label-set-dialog-title">라벨셋 불러오기</h2>
      <button type="button" className="secondary-action" disabled={busy} onClick={() => dialog.current?.close()}>닫기</button>
    </div>
    {error && <p role="alert">{error}</p>}
    {!sets ? error ? <button type="button" className="secondary-action" onClick={() => {
      setError('')
      setAttempt(value => value + 1)
    }}>목록 다시 불러오기</button> : <p role="status">라벨셋을 불러오고 있습니다.</p>
      : draft ? <form className="dataset-form" onSubmit={event => { event.preventDefault(); void save(draft) }}>
        <fieldset className="dataset-fields dataset-form" disabled={busy}>
          <legend>{draft.labelSetId ? '라벨셋 편집' : '라벨셋 생성'}</legend>
          <label>라벨셋 이름<input required maxLength={200} value={draft.name}
            onChange={event => setDraft({ ...draft, name: event.target.value })} /></label>
          {draft.labels.map((label, index) => <div key={index} className="label-inline">
            <label>라벨 {index + 1}<input required maxLength={200} value={label}
              onChange={event => setDraft({ ...draft, labels: draft.labels.map((value, i) => i === index ? event.target.value : value) })} /></label>
            <button type="button" className="secondary-action" aria-label={`라벨 ${index + 1} 제거`}
              onClick={() => setDraft({ ...draft, labels: draft.labels.filter((_, i) => i !== index) })}>제거</button>
          </div>)}
          <div className="label-inline">
            <button type="button" className="secondary-action" onClick={() => setDraft({ ...draft, labels: [...draft.labels, ''] })}>라벨 추가</button>
            <button type="button" className="secondary-action" onClick={() => { setDraft(null); setError('') }}>취소</button>
            <button className="primary-action" disabled={!draft.name.trim() || !draft.labels.length}>{busy ? '저장 중…' : '라벨셋 저장'}</button>
          </div>
        </fieldset>
      </form> : <div className="dataset-form">
        {sets.length > 0 ? <label>저장된 라벨셋
          <select value={selectedId} onChange={event => setSelectedId(event.target.value)}>
            {sets.map(set => <option key={set.labelSetId} value={set.labelSetId}>{set.name}</option>)}
          </select>
        </label> : <p>저장된 라벨셋이 없습니다.</p>}
        {selected && <ul>{selected.labels.map(label => <li key={label}>{label}</li>)}</ul>}
        <div className="label-inline">
          <button type="button" className="secondary-action"
            onClick={() => setDraft({ labelSetId: '', name: '', labels: labels.length ? [...labels] : [''] })}>라벨셋 생성</button>
          {selected && <>
            <button type="button" className="secondary-action" onClick={() => setDraft(selected)}>라벨셋 편집</button>
            <button type="button" className="primary-action" onClick={() => {
              onImport(selected.labels)
              dialog.current?.close()
            }}>불러오기</button>
          </>}
        </div>
      </div>}
  </dialog>
}
