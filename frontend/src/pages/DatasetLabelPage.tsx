import { useWorkspaceId } from '../layout/AppLayout'
import { useEffect, useRef, useState, type Dispatch, type ReactNode, type SetStateAction } from 'react'
import { fetchDatasetVersions, fetchVersionContent, fetchVersionEntries, fetchVersionTargets, type DatasetVersion, type DatasetVersionEntry } from '../api/datasetVersions'
import { createLabelSnapshot, deleteLabelSnapshot, fetchLabelSets, fetchLabelSnapshot, fetchLabelVersions, overwriteLabelSnapshot, type LabelImage, type LabelSet, type LabelSettings, type LabelSnapshot, type LabelVersion } from '../api/datasetLabels'
import type { ImageDatasetTarget } from '../api/images'
import { VersionTable, VersionThumbnail } from './DatasetVersionPanel'
import DatasetLabelSetDialog from './DatasetLabelSetDialog'
import { checkedAttributes, labelAttributeTypes, LabelValues } from './LabelAttributes'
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
  const [source, setSource] = useState(() => new URLSearchParams(location.search).get('labelVersionId') ?? '')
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
  const labelSearch = versionId && source ? `${search}&labelVersionId=${encodeURIComponent(source)}` : search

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
    if (choices && (!datasetId || versions)) window.history.replaceState(window.history.state, '', `/datasets/labels${labelSearch}`)
  }, [choices, datasetId, labelSearch, versions])

  function chooseDataset(id: string) {
    if (id === datasetId) return
    setVersions(null)
    setPreferredVersion('')
    setSource('')
    setVersionError('')
    setDatasetId(id)
  }

  const datasets = choices ?? []
  return <section className="dataset-list label-list-page" aria-labelledby="dataset-label-title">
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
        <select value={versionId} disabled={!versions?.length || busy} onChange={event => { setPreferredVersion(event.target.value); setSource('') }}>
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
      : <LabelVersions key={versionId} datasetId={datasetId} versionId={versionId} accessToken={accessToken}
          source={source} setSource={setSource} busy={busy} setBusy={setBusy} sample={sample} />}
  </section>
}

function LabelVersions({ datasetId, versionId, accessToken, busy, setBusy, sample, source, setSource }:
  Target & Pick<EditorProps, 'busy' | 'setBusy' | 'sample'> & { source: string; setSource: Dispatch<SetStateAction<string>> }) {
  const [loaded, setLoaded] = useState<{ entries: DatasetVersionEntry[]; versions: LabelVersion[] } | null>(null)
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
      setSource(id => sample ? '' : versions.find(version => version.labelVersionId === id)?.labelVersionId ?? versions[0]?.labelVersionId ?? '')
    }).catch(reason => { if (!signal.aborted) setError(errorMessage(reason)) })
    return () => controller.abort()
  }, [datasetId, versionId, accessToken, attempt, sample, setSource])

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
      }} onDeleted={id => {
        const remaining = loaded.versions.filter(version => version.labelVersionId !== id)
        setLoaded({ ...loaded, versions: remaining })
        setSource(remaining[0]?.labelVersionId ?? '')
      }} />
}

type EditorProps = Target & {
  entries: DatasetVersionEntry[]
  busy: boolean
  sample: boolean
  sourceControl: ReactNode
  setBusy: (busy: boolean) => void
  onSaved: (version: LabelVersion) => void
  onDeleted: (id: string) => void
}

async function loadLabelSet(datasetId: string, accessToken: string, id: string, signal?: AbortSignal) {
  const sets = await fetchLabelSets(datasetId, accessToken, signal)
  const latest = sets.find(set => set.labelSetId === id)
  if (!latest) throw new Error('현재 라벨셋을 찾을 수 없습니다. 라벨셋을 다시 불러와 주세요.')
  return latest
}

function mergeSettings(settings: Map<string, LabelSettings>, set: LabelSet) {
  const next = new Map(settings)
  for (const label of set.labels) next.delete(label)
  for (const [label, info] of Object.entries(set.settings ?? {})) next.set(label, info)
  return next
}

function LabelSource({ source, ...props }: EditorProps & { source: string }) {
  const { datasetId, versionId, accessToken } = props
  const [snapshot, setSnapshot] = useState<LabelSnapshot | null>(null)
  const [initialSet, setInitialSet] = useState<LabelSet | null>(null)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    if (!source) return
    const controller = new AbortController()
    fetchLabelSnapshot(datasetId, versionId, source, accessToken, controller.signal)
      .then(async value => {
        const set = value.labelSetId ? await loadLabelSet(datasetId, accessToken, value.labelSetId, controller.signal) : null
        if (controller.signal.aborted) return
        setInitialSet(set)
        setSnapshot(value)
      })
      .catch(reason => { if (!controller.signal.aborted) setError(errorMessage(reason)) })
    return () => controller.abort()
  }, [source, datasetId, versionId, accessToken, attempt])
  if (error) return <>{props.sourceControl}<div role="alert"><p>{error}</p>
    <button type="button" className="secondary-action" onClick={() => { setError(''); setAttempt(attempt + 1) }}>다시 불러오기</button>
  </div></>
  if (source && !snapshot) return <>{props.sourceControl}<p role="status">이미지별 라벨을 불러오고 있습니다.</p></>
  return <LabelEditor {...props} snapshot={snapshot} initialSet={initialSet} />
}

function LabelImagePreview({ datasetId, versionId, entry, accessToken, onOpen }: Target & {
  entry: DatasetVersionEntry; onOpen: () => void
}) {
  const [url, setUrl] = useState<string | null>(null)
  const [size, setSize] = useState<{ width: number; height: number } | null>(null)
  const [unavailable, setUnavailable] = useState(false)

  useEffect(() => {
    const controller = new AbortController()
    let objectUrl: string | undefined
    setUrl(null)
    setSize(null)
    setUnavailable(false)
    fetchVersionContent(datasetId, versionId, { kind: 'images', entryId: entry.entryId }, accessToken, controller.signal)
      .then(blob => {
        if (controller.signal.aborted) return
        objectUrl = URL.createObjectURL(blob.slice(0, blob.size, entry.mediaType))
        setUrl(objectUrl)
      }).catch(() => { if (!controller.signal.aborted) setUnavailable(true) })
    return () => {
      controller.abort()
      if (objectUrl) URL.revokeObjectURL(objectUrl)
    }
  }, [datasetId, versionId, entry.entryId, entry.mediaType, accessToken])

  return <div className="label-image-preview">
    <button className="image-thumbnail-button" type="button" aria-label={`${entry.originalFilename} 원본 보기`} onClick={onOpen}>
      {unavailable ? <span className="thumbnail-state">원본 미리보기 없음</span>
        : url ? <img className="image-thumbnail" src={url} alt={`${entry.originalFilename} 미리보기`}
          onLoad={event => setSize({ width: event.currentTarget.naturalWidth, height: event.currentTarget.naturalHeight })}
          onError={() => { setUnavailable(true); setSize(null) }} />
          : <span className="thumbnail-state">불러오는 중…</span>}
    </button>
    {size && <span className="label-preview-size">{size.width} x {size.height} px</span>}
  </div>
}

function LabelSetOverview({ set, images }: { set: LabelSet; images: Map<string, LabelImage> }) {
  const counts = new Map<string, number>()
  for (const image of images.values()) {
    for (const label of new Set(image.labels.map(label => label.name))) {
      counts.set(label, (counts.get(label) ?? 0) + 1)
    }
  }
  return <fieldset className="label-controls label-set-overview">
    <legend>라벨셋 · {set.name}</legend>
    <VersionTable labels={['라벨명', '표시 이름', '색상', '설명', '지정 이미지 수', '속성명', '타입', '선택지', '기본값', '필수']}
      initialWidths={[10, 11, 9, 14, 8, 11, 9, 13, 9, 6]} caption={`라벨 ${set.labels.length}개`}>
      {set.labels.flatMap(label => {
        const info = set.settings && Object.hasOwn(set.settings, label) ? set.settings[label] : undefined
        const fields = info?.attributes.length ? info.attributes : [null]
        return fields.map((field, index) => <tr key={JSON.stringify([label, index])}>
          {index === 0 && <>
            <th scope="row" rowSpan={fields.length}>{label}</th>
            <td rowSpan={fields.length}>{info?.displayName || label}</td>
            <td rowSpan={fields.length}>{info?.color ? <><span className="label-swatch" style={{ backgroundColor: info.color }} />{info.color}</> : '—'}</td>
            <td rowSpan={fields.length}>{info?.description || '—'}</td>
            <td rowSpan={fields.length} className="label-image-count">{counts.get(label) ?? 0}</td>
          </>}
          {field ? <>
            <td>{field.name}</td><td>{labelAttributeTypes[field.type]}</td>
            <td>{field.type === 'SELECT' ? field.options.join(', ') : '—'}</td>
            <td>{field.defaultValue == null ? '—' : field.type === 'BOOLEAN' ? (field.defaultValue === 'true' ? '예' : '아니요') : field.defaultValue}</td>
            <td>{field.required ? '필수' : '선택'}</td>
          </> : <td colSpan={5}>속성 정의 없음</td>}
        </tr>)
      })}
    </VersionTable>
  </fieldset>
}

function LabelEditor({ datasetId, versionId, accessToken, entries, snapshot, busy, setBusy, sample, sourceControl, onSaved, onDeleted,
  initialSet }: EditorProps & { snapshot: LabelSnapshot | null; initialSet: LabelSet | null }) {
  const [activeSet, setActiveSet] = useState(initialSet)
  const [savedSetId, setSavedSetId] = useState(snapshot?.labelSetId ?? null)
  const names = activeSet?.labels ?? []
  const versionLabels = activeSet?.labels ?? snapshot?.labels ?? (sample ? ['스크래치', '찍힘', '오염'] : [])
  const [settings, setSettings] = useState(() => {
    const saved = new Map(Object.entries(snapshot?.settings ?? {}))
    return initialSet ? mergeSettings(saved, initialSet) : saved
  })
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
  const [outsideToRemove, setOutsideToRemove] = useState(() => new Set<string>())
  const [bulkFeedback, setBulkFeedback] = useState<{ message: string; invalid: boolean } | null>(null)
  const [name, setName] = useState(sample ? '샘플 라벨 버전' : '')
  const [labelSetsOpen, setLabelSetsOpen] = useState(false)
  const [error, setError] = useState('')
  const entry = entries.find(item => item.entryId === picked)
  const [saveMessage, setSaveMessage] = useState('')
  const workbookInput = useRef<HTMLInputElement>(null)
  const image = images.get(picked) ?? emptyImage(picked)
  const selectable = new Set(names)
  const outside = new Set<string>()
  for (const id of checkedImages.size ? checkedImages : [picked]) {
    for (const label of images.get(id)?.labels ?? []) {
      if (!selectable.has(label.name)) outside.add(label.name)
    }
  }

  function updateImage(value: LabelImage) {
    setImages(previous => new Map(previous).set(value.imageId, value))
  }

  function labelTitle(label: string) {
    const info = settings.get(label)
    return info ? <span className="label-title" title={info.description}>
      <span className="label-swatch" style={{ backgroundColor: info.color }} />
      {info.displayName && info.displayName !== label ? `${info.displayName} (${label})` : label}
    </span> : label
  }

  function applyLabelSet(set: LabelSet) {
    setSettings(mergeSettings(settings, set))
    setBulkLabels(previous => new Map([...previous].filter(([label]) => set.labels.includes(label))))
    setOutsideToRemove(new Set())
    setActiveSet(set)
    setError('')
    setBulkFeedback(null)
    setSaveMessage('')
  }

  async function refreshLabelSet() {
    if (busy || !activeSet) return
    setBusy(true)
    setSaveMessage('')
    try {
      const latest = await loadLabelSet(datasetId, accessToken, activeSet.labelSetId)
      applyLabelSet(latest)
      setSaveMessage(`‘${latest.name}’ 라벨셋을 새로고침했습니다.`)
    } catch (reason) {
      setError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  function toggleImage(imageId: string, checked: boolean) {
    const next = new Set(checkedImages)
    if (checked) next.add(imageId)
    else next.delete(imageId)
    updateCheckedImages(next)
  }

  function updateCheckedImages(next: Set<string>) {
    setCheckedImages(next)
    setOutsideToRemove(new Set())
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
    if (busy || !checkedImages.size || (!bulkLabels.size && (action === 'add' || !outsideToRemove.size))) return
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
        ? current.labels.filter(label => !bulkLabels.has(label.name) && !outsideToRemove.has(label.name))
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
    if (action === 'remove') setOutsideToRemove(new Set())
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
    const prepared: LabelImage[] = []
    const definitions = new Set(versionLabels)
    for (const value of images.values()) {
      try {
        if (value.attributesJson !== null && !parseAttributes(value.attributesJson)) {
          throw new Error('이미지 속성을 JSON 객체로 입력해 주세요.')
        }
        const labels = value.labels.map(label => {
          definitions.add(label.name)
          if (!selectable.has(label.name)) return label
          try {
            return { ...label, attributesJson: checkedAttributes(settings.get(label.name)?.attributes ?? [], label.attributesJson) }
          } catch (reason) {
            throw new Error(`라벨 ‘${label.name}’ · ${errorMessage(reason)}`)
          }
        })
        prepared.push({ ...value, labels })
      } catch (reason) {
        updateCheckedImages(new Set())
        setPicked(value.imageId)
        setError(`${entries.find(item => item.entryId === value.imageId)?.originalFilename} · ${errorMessage(reason)}`)
        return
      }
    }
    setBusy(true)
    try {
      const content = {
        labelSetId: activeSet?.labelSetId ?? null,
        labels: [...definitions], images: prepared,
        settings: Object.fromEntries([...settings].filter(([label]) => definitions.has(label))),
      }
      if (mode === 'current' && snapshot) {
        const saved = await overwriteLabelSnapshot(datasetId, versionId, snapshot.version.labelVersionId, accessToken, content)
        setImages(new Map(prepared.map(image => [image.imageId, image])))
        setSavedSetId(content.labelSetId ?? savedSetId)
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

  async function deleteCurrentVersion() {
    if (busy || !snapshot) return
    const { labelVersionId, versionNumber, name } = snapshot.version
    if (!window.confirm(`라벨 버전 v${versionNumber} · ${name}을 삭제하시겠습니까?`)) return
    setBusy(true)
    setError('')
    setSaveMessage('')
    try {
      await deleteLabelSnapshot(datasetId, versionId, labelVersionId, accessToken)
      onDeleted(labelVersionId)
    } catch (reason) {
      setError(errorMessage(reason))
    } finally {
      setBusy(false)
    }
  }

  return <div className="label-workspace">
    <div className="label-inline">
      {sourceControl}
      <div className="label-set-actions">
        <span>{activeSet ? `${activeSet.name} · ${names.length}개` : '라벨셋 미선택'}</span>
        {activeSet && activeSet.labelSetId !== savedSetId && <span>라벨셋 연결 미저장</span>}
        <button type="button" className="secondary-action" disabled={busy}
          onClick={() => setLabelSetsOpen(true)}>라벨셋 불러오기</button>
        <button type="button" className="secondary-action" disabled={busy || !activeSet}
          onClick={() => void refreshLabelSet()}>새로고침</button>
      </div>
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
      {snapshot && <button type="button" className="danger-action" disabled={busy}
        onClick={() => void deleteCurrentVersion()}>현재 버전 삭제 (v{snapshot.version.versionNumber})</button>}
    </form>
    {error && <p role="alert">{error}</p>}
    {saveMessage && <p role="status">{saveMessage}</p>}
    {labelSetsOpen && <DatasetLabelSetDialog datasetId={datasetId} accessToken={accessToken}
      current={{ labels: versionLabels, settings: Object.fromEntries(settings) }}
      activeId={activeSet?.labelSetId} onImport={applyLabelSet}
      onClose={() => setLabelSetsOpen(false)} />}

    {activeSet && <LabelSetOverview set={activeSet} images={images} />}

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
          <td>{images.get(item.entryId)?.labels.length ? images.get(item.entryId)?.labels.map((label, index) =>
            <span key={label.name}>{index > 0 && ', '}{labelTitle(label.name)}</span>) : '라벨 없음'}</td>
        </tr>)}
      </VersionTable> : <p>이 데이터셋 버전에 이미지가 없습니다.</p>}

      {checkedImages.size > 0 ? <fieldset className="dataset-form label-controls label-image-editor label-bulk-editor" disabled={busy}>
        <legend>이미지 {checkedImages.size}장 일괄 편집</legend>
        <section className="label-bulk-section" aria-labelledby="bulk-label-title">
          <h2 id="bulk-label-title">라벨</h2>
          {!activeSet && <p>라벨을 추가하려면 라벨셋을 불러와 주세요.</p>}
          {names.map(label => <div key={label} className="label-assignment">
            <label className="label-check">
              <input type="checkbox" checked={bulkLabels.has(label)} onChange={event => {
                const next = new Map(bulkLabels)
                if (event.target.checked) next.set(label, '')
                else next.delete(label)
                setBulkLabels(next)
                setBulkFeedback(null)
              }} />
              {labelTitle(label)}
            </label>
            {bulkLabels.has(label) && <LabelValues fields={settings.get(label)?.attributes ?? []}
              text={bulkLabels.get(label) ?? ''} onChange={value => {
                setBulkLabels(new Map(bulkLabels).set(label, value))
                setBulkFeedback(null)
              }} />}
            {bulkLabels.has(label) && <label>{label} 속성 (JSON)
              <textarea rows={2} value={bulkLabels.get(label) ?? ''} placeholder="비우면 기존 속성 유지"
                onChange={event => {
                  setBulkLabels(new Map(bulkLabels).set(label, event.target.value))
                  setBulkFeedback(null)
                }} />
            </label>}
          </div>)}
          {outside.size > 0 && <section className="label-bulk-section" aria-labelledby="outside-label-title">
            <h2 id="outside-label-title">{activeSet ? '라벨셋에 없는 기존 라벨' : '기존 라벨'}</h2>
            {[...outside].map(label => <label className="label-check" key={label}>
              <input type="checkbox" checked={outsideToRemove.has(label)} onChange={event => {
                const next = new Set(outsideToRemove)
                if (event.target.checked) next.add(label)
                else next.delete(label)
                setOutsideToRemove(next)
                setBulkFeedback(null)
              }} />
              {labelTitle(label)}
            </label>)}
          </section>}
          <div className="label-inline">
            <button type="button" className="primary-action" disabled={!bulkLabels.size}
              onClick={() => applyImageLabels('add')}>라벨 일괄 추가</button>
            <button type="button" className="secondary-action" disabled={!bulkLabels.size && !outsideToRemove.size}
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
        <LabelImagePreview key={entry.entryId} datasetId={datasetId} versionId={versionId} entry={entry}
          accessToken={accessToken} onOpen={() => setDetailImage(entry)} />
        {!activeSet && <p>라벨을 선택하려면 라벨셋을 불러와 주세요.</p>}
        {names.map(label => {
          const assigned = image.labels.find(item => item.name === label)
          const fields = settings.get(label)?.attributes ?? []
          const changeAttributes = (text: string) => updateImage({
            ...image, labels: image.labels.map(item => item.name === label ? { ...item, attributesJson: text || null } : item),
          })
          return <div key={label} className="label-assignment">
            <label className="label-check">
              <input type="checkbox" checked={!!assigned} onChange={event => updateImage({
                ...image, labels: event.target.checked ? [...image.labels, { name: label, attributesJson: null }]
                  : image.labels.filter(item => item.name !== label),
              })} />
              {labelTitle(label)}
            </label>
            {assigned && <details open={fields.length > 0 || assigned.attributesJson !== null || undefined}>
              <summary>{label} 속성</summary>
              <LabelValues fields={fields} text={assigned.attributesJson ?? ''} onChange={changeAttributes} />
              <label>{label} 속성 (JSON)
                <textarea rows={2} value={assigned.attributesJson ?? ''} onChange={event => changeAttributes(event.target.value)} />
              </label>
            </details>}
          </div>
        })}
        {outside.size > 0 && <section className="label-bulk-section">
          <h2>{activeSet ? '라벨셋에 없는 기존 라벨' : '기존 라벨'}</h2>
          {[...outside].map(label => <div className="label-inline" key={label}>
            {labelTitle(label)}
            <button type="button" className="secondary-action" aria-label={`${label} 라벨 해제`}
              onClick={() => updateImage({ ...image, labels: image.labels.filter(item => item.name !== label) })}>해제</button>
          </div>)}
        </section>}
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
