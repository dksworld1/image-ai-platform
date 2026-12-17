import { useWorkspaceId } from '../layout/AppLayout'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import { fetchDatasetVersions, fetchVersionEntries, fetchVersionTargets, type DatasetVersion, type DatasetVersionEntry } from '../api/datasetVersions'
import { createLabelSnapshot, fetchLabelSnapshot, fetchLabelVersions, overwriteLabelSnapshot, type LabelImage, type LabelSnapshot, type LabelVersion } from '../api/datasetLabels'
import type { ImageDatasetTarget } from '../api/images'
import { VersionTable, VersionThumbnail } from './DatasetVersionPanel'
import DatasetLabelSetDialog from './DatasetLabelSetDialog'
import ImageDetailModal from './ImageDetailModal'
import { downloadLabels, parseAttributes, uploadLabels } from './labelWorkbook'

type Target = { datasetId: string; versionId: string; accessToken: string }
const emptyImage = (imageId: string): LabelImage => ({ imageId, attributesJson: null, labels: [] })
const errorMessage = (error: unknown) => error instanceof Error ? error.message : '라벨 요청을 완료하지 못했습니다.'

export default function DatasetLabelPage({ accessToken, sample = false }: { accessToken: string; sample?: boolean }) {
  const workspaceId = useWorkspaceId()
  const [target] = useState(() => {
    const query = new URLSearchParams(location.search)
    return { datasetId: query.get('datasetId') ?? '', versionId: query.get('versionId') ?? '' }
  })
  const [choices, setChoices] = useState<ImageDatasetTarget[] | null>(null)
  const [datasetId, setDatasetId] = useState('')
  const [preferredVersion, setPreferredVersion] = useState(target.versionId)
  const [versions, setVersions] = useState<DatasetVersion[] | null>(null)
  const [choicesError, setChoicesError] = useState('')
  const [versionError, setVersionError] = useState('')
  const [attempt, setAttempt] = useState(0)
  const [versionAttempt, setVersionAttempt] = useState(0)
  const [busy, setBusy] = useState(false)
  const versionId = versions?.find(version => version.versionId === preferredVersion)?.versionId
    ?? versions?.[0]?.versionId ?? ''
  const query = new URLSearchParams()
  if (datasetId) query.set('datasetId', datasetId)
  if (versionId) query.set('versionId', versionId)
  const search = query.size ? `?${query}` : ''

  useEffect(() => {
    if (!workspaceId) return
    const controller = new AbortController()
    const signal = controller.signal
    fetchVersionTargets(accessToken, signal)
      .then(rows => {
        if (signal.aborted) return
        const datasets = rows.filter(dataset => dataset.workspaceId === workspaceId)
        const initial = datasets.find(dataset => dataset.datasetId === target.datasetId) ?? (sample ? datasets[0] : undefined)
        setDatasetId(initial?.datasetId ?? '')
        setChoices(datasets)
      }).catch(reason => { if (!signal.aborted) setChoicesError(errorMessage(reason)) })
    return () => controller.abort()
  }, [accessToken, attempt, sample, target, workspaceId])

  useEffect(() => {
    if (!datasetId) return
    const controller = new AbortController()
    fetchDatasetVersions(datasetId, accessToken, controller.signal)
      .then(items => {
        if (!controller.signal.aborted) setVersions(items.sort((a, b) => b.versionNumber - a.versionNumber))
      }).catch(reason => { if (!controller.signal.aborted) setVersionError(errorMessage(reason)) })
    return () => controller.abort()
  }, [datasetId, accessToken, versionAttempt])

  useEffect(() => {
    if (choices && (!datasetId || versions)) window.history.replaceState(window.history.state, '', `/datasets/labels${search}`)
  }, [choices, datasetId, search, versions])

  function chooseDataset(id: string) {
    if (id === datasetId) return
    setVersions(null)
    setPreferredVersion('')
    setVersionError('')
    setDatasetId(id)
  }

  const datasets = choices ?? []
  return <section className="dataset-list" aria-labelledby="dataset-label-title">
    <p className="page-location">데이터셋 / 라벨 관리</p>
    <div className="dataset-list-heading">
      <h1 id="dataset-label-title">라벨 관리</h1>
      <a className="secondary-action" href={`/datasets/manage${search}`} aria-disabled={busy}
        onClick={event => { if (busy) event.preventDefault() }}>데이터셋 관리로</a>
    </div>
    <div className="image-list-filters">
      <label>데이터셋
        <select value={datasetId} disabled={!workspaceId || !datasets.length || busy} onChange={event => chooseDataset(event.target.value)}>
          <option value="">데이터셋 선택</option>
          {datasets.map(dataset => <option key={dataset.datasetId} value={dataset.datasetId}>
            {dataset.name} · {dataset.datasetId.slice(-8)}
          </option>)}
        </select>
      </label>
      <label>영구 버전
        <select value={versionId} disabled={!versions?.length || busy} onChange={event => setPreferredVersion(event.target.value)}>
          {!versions?.length && <option value="">영구 버전 선택</option>}
          {versions?.map(version => <option key={version.versionId} value={version.versionId}>
            버전 {version.versionNumber}
          </option>)}
        </select>
      </label>
    </div>
    {choicesError ? <div role="alert"><p>{choicesError}</p>
      <button type="button" className="secondary-action" onClick={() => { setChoicesError(''); setAttempt(value => value + 1) }}>선택 목록 다시 불러오기</button>
    </div> : versionError ? <div role="alert"><p>{versionError}</p>
      <button type="button" className="secondary-action" onClick={() => { setVersionError(''); setVersionAttempt(value => value + 1) }}>영구 버전 다시 불러오기</button>
    </div> : !choices ? <p role="status">선택 목록을 불러오고 있습니다.</p>
      : !datasetId ? <p>{datasets.length ? '라벨을 관리할 데이터셋을 선택해 주세요.' : '이 워크스페이스에 선택할 수 있는 데이터셋이 없습니다.'}</p>
      : !versions ? <p role="status">영구 버전을 불러오고 있습니다.</p>
      : !versionId ? <p>이 데이터셋에 영구 버전이 없습니다.</p>
      : <LabelVersions key={versionId} datasetId={datasetId} versionId={versionId} accessToken={accessToken} busy={busy} setBusy={setBusy} sample={sample} />}
  </section>
}

function LabelVersions({ datasetId, versionId, accessToken, busy, setBusy, sample }: Target & Pick<EditorProps, 'busy' | 'setBusy' | 'sample'>) {
  const [loaded, setLoaded] = useState<{ entries: DatasetVersionEntry[]; versions: LabelVersion[] } | null>(null)
  const [source, setSource] = useState('')
  const [attempt, setAttempt] = useState(0)
  const [error, setError] = useState('')
  useEffect(() => {
    const controller = new AbortController()
    const signal = controller.signal
    Promise.all([
      fetchVersionEntries(datasetId, versionId, accessToken, signal),
      fetchLabelVersions(datasetId, versionId, accessToken, signal),
    ]).then(([entries, versions]) => {
      if (signal.aborted) return
      setLoaded({ entries: entries.filter(entry => entry.kind === 'images'), versions })
      setSource(sample ? '' : versions[0]?.labelVersionId ?? '')
    }).catch(reason => { if (!signal.aborted) setError(errorMessage(reason)) })
    return () => controller.abort()
  }, [datasetId, versionId, accessToken, attempt, sample])

  if (error) return <div role="alert"><p>{error}</p>
    <button type="button" className="secondary-action" onClick={() => { setError(''); setAttempt(attempt + 1) }}>다시 불러오기</button>
  </div>
  if (!loaded) return <p role="status">라벨 버전을 불러오고 있습니다.</p>

  const sourceControl = <div className="dataset-form label-version-controls">
      <label>기준 라벨 버전
        <select value={source} disabled={busy} onChange={event => setSource(event.target.value)}>
          <option value="">빈 스냅샷</option>
          {loaded.versions.map(version => <option key={version.labelVersionId} value={version.labelVersionId}>
            v{version.versionNumber} · {version.name}
          </option>)}
        </select>
      </label>
    </div>
  return <LabelSource key={source} datasetId={datasetId} versionId={versionId} accessToken={accessToken}
      source={source} sourceControl={sourceControl} entries={loaded.entries} busy={busy} setBusy={setBusy} sample={sample && !source} onSaved={saved => {
        setLoaded({ ...loaded, versions: [saved, ...loaded.versions] })
        setSource(saved.labelVersionId)
      }} />
}

type EditorProps = Target & {
  entries: DatasetVersionEntry[]
  busy: boolean
  sample: boolean
  sourceControl: ReactNode
  setBusy: (busy: boolean) => void
  onSaved: (version: LabelVersion) => void
}

function LabelSource({ source, ...props }: EditorProps & { source: string }) {
  const { datasetId, versionId, accessToken } = props
  const [snapshot, setSnapshot] = useState<LabelSnapshot | null>(null)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    if (!source) return
    const controller = new AbortController()
    fetchLabelSnapshot(datasetId, versionId, source, accessToken, controller.signal)
      .then(value => { if (!controller.signal.aborted) setSnapshot(value) })
      .catch(reason => { if (!controller.signal.aborted) setError(errorMessage(reason)) })
    return () => controller.abort()
  }, [source, datasetId, versionId, accessToken, attempt])
  if (error) return <>{props.sourceControl}<div role="alert"><p>{error}</p>
    <button type="button" className="secondary-action" onClick={() => { setError(''); setAttempt(attempt + 1) }}>다시 불러오기</button>
  </div></>
  if (source && !snapshot) return <>{props.sourceControl}<p role="status">이미지별 라벨을 불러오고 있습니다.</p></>
  return <LabelEditor {...props} snapshot={snapshot} />
}

function LabelEditor({ datasetId, versionId, accessToken, entries, snapshot, busy, setBusy, sample, sourceControl, onSaved }: EditorProps & { snapshot: LabelSnapshot | null }) {
  const [names, setNames] = useState(snapshot?.labels ?? (sample ? ['스크래치', '찍힘', '오염'] : []))
  const [images, setImages] = useState(() => {
    const values = new Map(snapshot?.images.map(image => [image.imageId, image]))
    const first = entries[0]
    if (sample && first) values.set(first.entryId, {
      imageId: first.entryId, attributesJson: '{"촬영각도":"측면"}',
      labels: [{ name: '스크래치', attributesJson: '{"심각도":"높음"}' }],
    })
    return values
  })
  const [picked, setPicked] = useState(entries[0]?.entryId ?? '')
  const [detailImage, setDetailImage] = useState<DatasetVersionEntry | null>(null)
  const [checkedImages, setCheckedImages] = useState<Set<string>>(() => new Set())
  const allImagesChecked = entries.length > 0 && checkedImages.size === entries.length
  const [bulkAttributes, setBulkAttributes] = useState('')
  const [bulkLabels, setBulkLabels] = useState(() => new Map<string, string>())
  const [bulkFeedback, setBulkFeedback] = useState<{ message: string; invalid: boolean } | null>(null)
  const [name, setName] = useState(sample ? '샘플 라벨 버전' : '')
  const [newLabel, setNewLabel] = useState('')
  const [labelSetsOpen, setLabelSetsOpen] = useState(false)
  const [error, setError] = useState('')
  const entry = entries.find(item => item.entryId === picked)
  const [saveMessage, setSaveMessage] = useState('')
  const workbookInput = useRef<HTMLInputElement>(null)
  const image = images.get(picked) ?? emptyImage(picked)

  function updateImage(value: LabelImage) {
    setImages(previous => new Map(previous).set(value.imageId, value))
  }

  function removeLabel(label: string) {
    setNames(names.filter(item => item !== label))
    setBulkLabels(previous => {
      const next = new Map(previous)
      next.delete(label)
      return next
    })
    setImages(previous => new Map(Array.from(previous, ([id, value]) => [
      id, { ...value, labels: value.labels.filter(item => item.name !== label) },
    ])))
  }

  function toggleImage(imageId: string, checked: boolean) {
    const next = new Set(checkedImages)
    if (checked) next.add(imageId)
    else next.delete(imageId)
    updateCheckedImages(next)
  }

  function updateCheckedImages(next: Set<string>) {
    setCheckedImages(next)
    if (next.size === 1) setPicked(next.values().next().value ?? '')
    setBulkFeedback(null)
  }

  function applyImageAttributes() {
    if (busy || !checkedImages.size) return
    const attributes = parseAttributes(bulkAttributes)
    if (!attributes || !Object.keys(attributes).length) {
      setBulkFeedback({ message: '적용할 이미지 속성을 JSON 객체로 입력해 주세요.', invalid: true })
      return
    }
    const updated = new Map(images)
    for (const imageId of checkedImages) {
      const current = images.get(imageId) ?? emptyImage(imageId)
      const existing = current.attributesJson === null ? {} : parseAttributes(current.attributesJson)
      if (!existing) {
        setPicked(imageId)
        setBulkFeedback({ message: '선택한 이미지의 기존 속성을 올바른 JSON 객체로 수정해 주세요.', invalid: true })
        return
      }
      updated.set(imageId, { ...current, attributesJson: JSON.stringify({ ...existing, ...attributes }) })
    }
    setImages(updated)
    setBulkFeedback({ message: `${checkedImages.size}개 이미지에 적용했습니다. 저장하면 반영됩니다.`, invalid: false })
  }

  function applyImageLabels(action: 'add' | 'remove') {
    if (busy || !checkedImages.size || !bulkLabels.size) return
    const attributes = new Map<string, string | null>()
    if (action === 'add') {
      for (const [label, text] of bulkLabels) {
        const value = text.trim()
        if (value && !parseAttributes(value)) {
          setBulkFeedback({ message: `‘${label}’ 속성을 JSON 객체로 입력해 주세요.`, invalid: true })
          return
        }
        attributes.set(label, value || null)
      }
    }
    const updated = new Map(images)
    let changed = 0
    for (const imageId of checkedImages) {
      const current = images.get(imageId) ?? emptyImage(imageId)
      const assigned = new Set(current.labels.map(label => label.name))
      const labels = action === 'remove'
        ? current.labels.filter(label => !bulkLabels.has(label.name))
        : [
          ...current.labels.map(label => {
            const value = attributes.get(label.name)
            return value && value !== label.attributesJson ? { ...label, attributesJson: value } : label
          }),
          ...Array.from(attributes, ([name, attributesJson]) => ({ name, attributesJson }))
            .filter(label => !assigned.has(label.name)),
        ]
      if (labels.length !== current.labels.length || labels.some((label, index) => label !== current.labels[index])) {
        updated.set(imageId, { ...current, labels })
        changed += 1
      }
    }
    if (changed) setImages(updated)
    const verb = action === 'remove' ? '삭제' : '적용'
    setBulkFeedback({
      message: changed ? `${changed}개 이미지의 라벨을 ${verb}했습니다. 저장하면 반영됩니다.`
        : `선택한 이미지에 ${verb}할 라벨이 없습니다.`,
      invalid: false,
    })
  }

  async function handleWorkbook(file?: File) {
    if (busy) return
    setBusy(true)
    setError('')
    setSaveMessage('')
    setBulkFeedback(null)
    try {
      if (!file) {
        await downloadLabels(versionId, entries, images)
        setSaveMessage('B열에 라벨, C열에 라벨 속성, D열에 이미지 속성을 입력하세요. 속성은 JSON 객체로 입력하며 빈칸은 기존 값을 유지합니다.')
        return
      }
      const result = await uploadLabels(file, versionId, entries, images, names)
      setNames(result.names)
      setImages(result.images)
      setSaveMessage(`이미지 ${result.count}장에 엑셀 입력값을 적용했습니다. 확인 후 라벨 버전을 저장해 주세요.`)
    } catch (reason) {
      setError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  async function save(mode: 'new' | 'current') {
    if (busy || (mode === 'current' && !snapshot)) return
    setError('')
    setSaveMessage('')
    for (const value of images.values()) {
      const attributes = [value.attributesJson, ...value.labels.map(label => label.attributesJson)]
      if (attributes.some(item => item !== null && !parseAttributes(item))) {
        setPicked(value.imageId)
        setError('속성에는 JSON 객체를 입력해 주세요. 예: {"심각도":"높음"}')
        return
      }
    }
    setBusy(true)
    try {
      const content = { labels: names, images: Array.from(images.values()) }
      if (mode === 'current' && snapshot) {
        const saved = await overwriteLabelSnapshot(datasetId, versionId, snapshot.version.labelVersionId, accessToken, content)
        setSaveMessage(`라벨 버전 v${saved.versionNumber}에 저장했습니다.`)
      } else {
        onSaved(await createLabelSnapshot(datasetId, versionId, accessToken, { ...content, name: name.trim() }))
      }
    } catch (reason) {
      setError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  return <div className="label-workspace">
    <div className="label-inline">
      {sourceControl}
      <button type="button" className="secondary-action" disabled={busy || !entries.length}
        onClick={() => { void handleWorkbook() }}>엑셀 다운로드</button>
      <button type="button" className="secondary-action" disabled={busy || !entries.length}
        onClick={() => workbookInput.current?.click()}>엑셀 업로드</button>
      <input hidden ref={workbookInput} type="file" accept=".xlsx" aria-label="라벨 엑셀 파일" onChange={event => {
        const file = event.currentTarget.files?.[0]
        event.currentTarget.value = ''
        if (file) void handleWorkbook(file)
      }} />
    </div>
    <form className="dataset-form label-inline" onSubmit={event => { event.preventDefault(); void save('new') }}>
      <label>새 라벨 버전 이름<input value={name} maxLength={200} required disabled={busy}
        onChange={event => setName(event.target.value)} /></label>
      <button className="primary-action" disabled={busy || !name.trim()}>{busy ? '처리 중…' : '새 라벨 버전 저장'}</button>
      {snapshot && <button type="button" className="secondary-action" disabled={busy}
        onClick={() => { void save('current') }}>현재 버전 저장 (v{snapshot.version.versionNumber})</button>}
    </form>
    {error && <p role="alert">{error}</p>}
    {saveMessage && <p role="status">{saveMessage}</p>}
    <fieldset className="dataset-form label-controls" disabled={busy}>
      <legend>라벨 정의</legend>
      <form className="label-inline" onSubmit={event => {
        event.preventDefault()
        const label = newLabel.trim()
        if (!label || names.includes(label)) return
        setNames([...names, label])
        setNewLabel('')
      }}>
        <label>새 라벨 이름<input value={newLabel} maxLength={200} onChange={event => setNewLabel(event.target.value)} /></label>
        <button type="submit" className="secondary-action" disabled={!newLabel.trim() || names.includes(newLabel.trim())}>추가</button>
        <button type="button" className="secondary-action" onClick={() => setLabelSetsOpen(true)}>라벨셋 불러오기</button>
      </form>
      {!!names.length && <ul className="label-inline label-definitions">
        {names.map(label => <li key={label}>{label} <button type="button" className="secondary-action"
          aria-label={`${label} 정의와 매핑 제거`} onClick={() => removeLabel(label)}>제거</button></li>)}
      </ul>}
    </fieldset>
    {labelSetsOpen && <DatasetLabelSetDialog datasetId={datasetId} accessToken={accessToken} labels={names}
      onImport={labels => setNames(previous => [...new Set([...previous, ...labels])])}
      onClose={() => setLabelSetsOpen(false)} />}

    <div className="label-images">
      {entries.length ? <VersionTable labels={['선택', '썸네일', '이미지', '라벨']} caption={`스냅샷 이미지 ${entries.length}개`}
        selectionHeader={<input type="checkbox" aria-label="모든 이미지 선택" checked={allImagesChecked} disabled={busy}
          ref={checkbox => { if (checkbox) checkbox.indeterminate = checkedImages.size > 0 && !allImagesChecked }}
          onChange={event => updateCheckedImages(new Set(event.target.checked ? entries.map(item => item.entryId) : []))} />}>
        {entries.map(item => <tr key={item.entryId} className={(checkedImages.size > 0 ? checkedImages.has(item.entryId) : item.entryId === picked) ? 'dataset-version-selected' : undefined}>
          <td className="selection-column">
            <input type="checkbox" aria-label={`${item.originalFilename} 일괄 적용 대상으로 선택`}
              checked={checkedImages.has(item.entryId)} disabled={busy}
              onChange={event => toggleImage(item.entryId, event.target.checked)} />
          </td>
          <td><button className="image-thumbnail-button" type="button" aria-label={`${item.originalFilename} 원본 보기`}
            onClick={() => setDetailImage(item)}>
            <VersionThumbnail datasetId={datasetId} versionId={versionId} entry={item} accessToken={accessToken} />
          </button></td>
          <th scope="row">
            <button className="dataset-name-button" type="button" aria-pressed={item.entryId === picked}
              onClick={() => setPicked(item.entryId)}>{item.originalFilename}</button>
          </th>
          <td>{images.get(item.entryId)?.labels.map(label => label.name).join(', ') || '라벨 없음'}</td>
        </tr>)}
      </VersionTable> : <p>이 데이터셋 버전에 이미지가 없습니다.</p>}

      {checkedImages.size > 0 ? <fieldset className="dataset-form label-controls label-image-editor label-bulk-editor" disabled={busy}>
        <legend>이미지 {checkedImages.size}장 일괄 편집</legend>
        <section className="label-bulk-section" aria-labelledby="bulk-label-title">
          <h2 id="bulk-label-title">라벨</h2>
          {!names.length && <p>라벨 정의에서 라벨을 추가해 주세요.</p>}
          {names.map(label => <div key={label} className="label-assignment">
            <label className="label-check">
              <input type="checkbox" checked={bulkLabels.has(label)} onChange={event => {
                const next = new Map(bulkLabels)
                if (event.target.checked) next.set(label, '')
                else next.delete(label)
                setBulkLabels(next)
                setBulkFeedback(null)
              }} />
              {label}
            </label>
            {bulkLabels.has(label) && <label>{label} 속성 (JSON)
              <textarea rows={2} value={bulkLabels.get(label) ?? ''} placeholder="비우면 기존 속성 유지"
                onChange={event => {
                  setBulkLabels(new Map(bulkLabels).set(label, event.target.value))
                  setBulkFeedback(null)
                }} />
            </label>}
          </div>)}
          <div className="label-inline">
            <button type="button" className="primary-action" disabled={!bulkLabels.size}
              onClick={() => applyImageLabels('add')}>라벨 일괄 추가</button>
            <button type="button" className="secondary-action" disabled={!bulkLabels.size}
              onClick={() => applyImageLabels('remove')}>라벨 일괄 삭제</button>
          </div>
        </section>
        <form className="label-bulk-section" onSubmit={event => {
          event.preventDefault()
          applyImageAttributes()
        }}>
          <h2>이미지 속성</h2>
          <label>공통 속성 (JSON)
            <textarea rows={2} value={bulkAttributes} placeholder={'{"촬영각도":"측면"}'}
              onChange={event => { setBulkAttributes(event.target.value); setBulkFeedback(null) }} />
          </label>
          <button type="submit" className="secondary-action" disabled={!bulkAttributes.trim()}>속성 일괄 적용</button>
        </form>
        {bulkFeedback && <div role={bulkFeedback.invalid ? 'alert' : 'status'}>{bulkFeedback.message}</div>}
      </fieldset> : entry && <fieldset className="dataset-form label-controls label-image-editor" disabled={busy}>
        <legend>{entry.originalFilename}</legend>
        <button className="image-thumbnail-button" type="button" aria-label={`${entry.originalFilename} 원본 보기`}
          onClick={() => setDetailImage(entry)}>
          <VersionThumbnail key={entry.entryId} datasetId={datasetId} versionId={versionId} entry={entry} accessToken={accessToken} />
        </button>
        {!names.length && <p>이미지에 붙일 라벨을 먼저 추가해 주세요.</p>}
        {names.map(label => {
          const assigned = image.labels.find(item => item.name === label)
          return <div key={label} className="label-assignment">
            <label className="label-check">
              <input type="checkbox" checked={!!assigned} onChange={event => updateImage({
                ...image, labels: event.target.checked ? [...image.labels, { name: label, attributesJson: null }]
                  : image.labels.filter(item => item.name !== label),
              })} />
              {label}
            </label>
            {assigned && <details open={assigned.attributesJson !== null || undefined}>
              <summary>{label} 속성</summary>
              <label>{label} 속성 (JSON)
                <textarea rows={2} value={assigned.attributesJson ?? ''} onChange={event => updateImage({
                  ...image, labels: image.labels.map(item => item.name === label
                    ? { ...item, attributesJson: event.target.value || null } : item),
                })} />
              </label>
            </details>}
          </div>
        })}
        <details open={image.attributesJson !== null || undefined}>
          <summary>이미지 속성</summary>
          <label>이미지 속성 (JSON)<textarea rows={3} value={image.attributesJson ?? ''}
            onChange={event => updateImage({ ...image, attributesJson: event.target.value || null })} /></label>
        </details>
      </fieldset>}
    </div>
    {detailImage && <ImageDetailModal image={detailImage} version={{ datasetId, versionId }} accessToken={accessToken}
      onClose={() => setDetailImage(null)} />}

  </div>
}
