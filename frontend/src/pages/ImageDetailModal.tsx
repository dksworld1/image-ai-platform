import { useCallback, useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react'
import { fetchImageContent, type DatasetImage } from '../api/images'
import { fetchVersionContent, type DatasetVersionEntry } from '../api/datasetVersions'

type Props = { accessToken: string; onClose: () => void; children?: ReactNode } & (
  { image: DatasetImage; version?: never } |
  { image: DatasetVersionEntry; version: { datasetId: string; versionId: string } }
)

const zoomLevels = [50, 75, 100, 125, 150, 200, 300, 400, 600, 800]
const fitIndex = zoomLevels.indexOf(100)

function ImageViewer({ url, filename, onError }: { url: string; filename: string; onError: () => void }) {
  const canvas = useRef<HTMLDivElement>(null)
  const image = useRef<HTMLImageElement>(null)
  const [ratio, setRatio] = useState(1)
  const [index, setIndex] = useState(fitIndex)
  const zoom = zoomLevels[index]
  const drag = useRef<{ x: number; y: number } | null>(null)
  const focus = useRef<{ x: number; y: number; left: number; top: number } | null>(null)

  const changeZoom = useCallback((next: number, wheel?: WheelEvent) => {
    if (next < 0 || next >= zoomLevels.length || !canvas.current || !image.current) return
    const frame = canvas.current.getBoundingClientRect()
    const bounds = image.current.getBoundingClientRect()
    const x = wheel?.clientX ?? frame.left + frame.width / 2
    const y = wheel?.clientY ?? frame.top + frame.height / 2
    focus.current = {
      x: (x - bounds.left) / bounds.width, y: (y - bounds.top) / bounds.height,
      left: x - frame.left, top: y - frame.top,
    }
    setIndex(next)
  }, [])

  useLayoutEffect(() => {
    const point = focus.current
    if (!point || !canvas.current || !image.current) return
    canvas.current.scrollLeft = image.current.width * point.x - point.left
    canvas.current.scrollTop = image.current.height * point.y - point.top
    focus.current = null
  }, [index])

  useEffect(() => {
    const frame = canvas.current!
    function wheel(event: WheelEvent) {
      if (event.ctrlKey || !event.deltaY) return
      event.preventDefault()
      changeZoom(index - Math.sign(event.deltaY), event)
    }
    frame.addEventListener('wheel', wheel, { passive: false })
    return () => frame.removeEventListener('wheel', wheel)
  }, [index, changeZoom])

  return <>
    <div className="image-zoom-controls">
      <button type="button" className="secondary-action" aria-label="축소" disabled={index === 0} onClick={() => changeZoom(index - 1)}>−</button>
      <output aria-label="확대 배율">{zoom}%</output>
      <button type="button" className="secondary-action" aria-label="확대" disabled={index === zoomLevels.length - 1} onClick={() => changeZoom(index + 1)}>+</button>
      <button type="button" className="secondary-action" disabled={index === fitIndex} onClick={() => changeZoom(fitIndex)}>화면 맞춤</button>
      <span>휠로 확대·축소하고 확대 후 드래그해 이동하세요.</span>
    </div>
    <div ref={canvas} className="image-detail-canvas" data-zoomed={zoom > 100}
      onPointerDown={event => {
        if (zoom <= 100 || event.button !== 0 || !event.isPrimary) return
        const frame = event.currentTarget
        frame.setPointerCapture(event.pointerId)
        drag.current = { x: event.clientX + frame.scrollLeft, y: event.clientY + frame.scrollTop }
      }}
      onPointerMove={event => {
        const frame = event.currentTarget
        if (!drag.current || !frame.hasPointerCapture(event.pointerId)) return
        frame.scrollLeft = drag.current.x - event.clientX
        frame.scrollTop = drag.current.y - event.clientY
      }}
      onLostPointerCapture={() => { drag.current = null }}>
      <img ref={image} src={url} alt={filename} draggable={false} onError={onError}
        style={{ width: `min(${zoom}%, ${zoom * ratio}cqh)` }}
        onLoad={({ currentTarget }) => setRatio(currentTarget.naturalWidth / currentTarget.naturalHeight)} />
    </div>
  </>
}

export default function ImageDetailModal({ image, version, accessToken, onClose, children }: Props) {
  const datasetId = version ? version.datasetId : image.datasetId
  const imageId = version ? image.entryId : image.imageId
  const versionId = version?.versionId
  const mediaType = image.mediaType
  const dialog = useRef<HTMLDialogElement>(null)
  const [url, setUrl] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    if (dialog.current && !dialog.current.open) dialog.current.showModal()
  }, [])
  useEffect(() => {
    const controller = new AbortController()
    let objectUrl: string | undefined
    setUrl(null)
    setError(null)
    const content = versionId
      ? fetchVersionContent(datasetId, versionId, { kind: 'images', entryId: imageId }, accessToken, controller.signal)
      : fetchImageContent(datasetId, imageId, accessToken, controller.signal)
    content.then(blob => {
      if (controller.signal.aborted) return
      objectUrl = URL.createObjectURL(versionId ? blob.slice(0, blob.size, mediaType) : blob)
      setUrl(objectUrl)
    }).catch((reason: unknown) => {
      if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '원본 이미지를 불러오지 못했습니다. 연결을 확인해 주세요.')
    })
    return () => { controller.abort(); if (objectUrl) URL.revokeObjectURL(objectUrl) }
  }, [datasetId, imageId, versionId, mediaType, accessToken, attempt])
  return <dialog ref={dialog} className="dataset-detail-modal image-detail-modal" aria-labelledby="image-detail-title" onClose={onClose}
    onClick={event => {
      if (event.target !== event.currentTarget) return
      const bounds = event.currentTarget.getBoundingClientRect()
      if (event.clientX < bounds.left || event.clientX > bounds.right || event.clientY < bounds.top || event.clientY > bounds.bottom) dialog.current?.close()
    }}>
    <div className="dataset-detail-heading"><h2 id="image-detail-title">이미지 상세</h2>
      <button className="secondary-action" type="button" onClick={() => dialog.current?.close()}>닫기</button></div>
    <p className="image-detail-filename">{image.originalFilename}</p>
    <p className="field-description">원본 이미지 · 버전 {image.versionCount} · {image.mediaType} · {new Intl.NumberFormat('ko-KR', { maximumFractionDigits: 1 }).format(image.sizeBytes / 1024)} KB</p>
    {version && <p className="version-description">당시 설명: {image.description ?? '-'}</p>}
    {children}
    {error ? <div role="alert"><p>{error}</p><button type="button" className="secondary-action" onClick={() => setAttempt(value => value + 1)}>다시 시도</button></div>
      : url ? <ImageViewer key={url} url={url} filename={image.originalFilename} onError={() => setError('이 이미지를 화면에 표시하지 못했습니다.')} />
      : <p role="status">원본 이미지를 불러오고 있습니다.</p>}
  </dialog>
}
