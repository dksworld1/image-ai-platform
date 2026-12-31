import { useEffect, useState, type SubmitEvent } from 'react'
import { inferenceRequest, type InferenceItem, type InputRef } from '../api/modelInference'
import { publishedModelPipelines, trainingRequest, type TrainingItem } from '../api/modelTraining'
import type { Detail } from '../api/pipelines'
import TrainingInputDialog, { type TrainingInput } from './TrainingInputDialog'

type Props = { inference?: boolean; accessToken: string; workspaceId: string; onAccepted: (id: string) => void; setPending: (value: boolean) => void }
export default function ModelPipelineRun({ inference = false, accessToken, workspaceId, setPending, onAccepted }: Props) {
  const title = inference ? '추론' : '학습'
  const [choices, setChoices] = useState<Detail[]>([])
  const [versionId, setVersionId] = useState('')
  const [inputs, setInputs] = useState<Record<string, TrainingInput>>({})
  const [editing, setEditing] = useState('')
  const [name, setName] = useState('')
  const [device, setDevice] = useState('default')
  const [reload, setReload] = useState(0)
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const choice = choices.find(c => c.version.pipelineVersionId === versionId)
  const defaultName = choice ? `${choice.pipeline.name} · v${choice.version.versionNo}` : ''
  const ports = choice?.definition.inputs ?? []
  const bindings = ports.map(port => [port.name, inputs[port.name]] as const)
  const ready = ports.length > 0 && bindings.every(([, value]) => value?.source)

  useEffect(() => {
    const controller = new AbortController()
    const signal = controller.signal
    setLoading(true); setError('')
    publishedModelPipelines(accessToken, workspaceId, signal, inference).then(rows => {
      if (signal.aborted) return
      setChoices(rows)
      if (!rows.some(c => c.version.pipelineVersionId === versionId)) { setInputs({}); setEditing('') }
      setVersionId(id => rows.some(c => c.version.pipelineVersionId === id) ? id : rows[0]?.version.pipelineVersionId ?? '')
    }).catch(e => { if (!signal.aborted) { setChoices([]); setError(e.message) } })
      .finally(() => { if (!signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [accessToken, workspaceId, reload, inference])

  async function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || loading || !choice || !ready) return
    setBusy(true); setPending(true); setError('')
    try {
      const request = {
        workspaceId, pipelineVersionId: versionId, name: name.trim() || defaultName.slice(0, 200),
        useGpu: device === 'default' ? null : device === 'gpu',
      }
      const result = inference
        ? await inferenceRequest<InferenceItem>(accessToken, '/runs', undefined, {
          ...request, inputs: Object.fromEntries(bindings.map(([key, { source, summary: _, ...ref }]): [string, InputRef] =>
            [key, source === 'labels' ? { ...ref, kind: 'labels' } : ref])),
        })
        : await trainingRequest<TrainingItem>(accessToken, '/runs', undefined, {
          ...request, inputs: Object.fromEntries(bindings.map(([key, { summary: _, ...ref }]) => [key, ref])),
        })
      onAccepted(result.run.runId)
    } catch (e) { setError(e instanceof Error ? e.message : '파이프라인 실행 요청 실패') }
    finally { setBusy(false); setPending(false) }
  }

  return <form className="model-training-form training-launch" onSubmit={submit}>
    <div className="model-training-toolbar">
      <p>공개 파이프라인과 포트별 입력을 선택하세요. 데이터셋과 라벨은 아티팩트로 변환하고 기존 아티팩트는 그대로 사용합니다.</p>
      <button type="button" disabled={loading || busy} onClick={() => setReload(n => n + 1)}>새로고침</button>
    </div>
    {error && <p role="alert">{error}</p>}
    {loading ? <p role="status">공개 파이프라인 목록을 불러오는 중입니다.</p> : !choices.length ? !error && <p>{title} 가능한 공개 버전이 없습니다. {title} 파이프라인 만들기에서 {inference ? 'images·model 입력과 predictions' : 'images·labels 입력과 model'} 출력을 구성해 공개하세요.</p> : <>
      <fieldset disabled={busy}>
        <legend>{title} 파이프라인</legend>
        <label>공개 파이프라인 버전<select required value={versionId} onChange={e => { setVersionId(e.target.value); setInputs({}); setError('') }}>
          {choices.map(({pipeline, version}) => <option key={version.pipelineVersionId} value={version.pipelineVersionId}>{pipeline.name} · v{version.versionNo}</option>)}
        </select></label>
        <label>실행 이름<input maxLength={200} value={name} placeholder={defaultName} onChange={e => setName(e.target.value)} /></label>
        <label>{title} 장치<select value={device} onChange={e => setDevice(e.target.value)}>
          <option value="default">프로세서별 기본값</option><option value="gpu">GPU 허용</option><option value="cpu">CPU 전용</option>
        </select></label>
        <p className="model-training-help">{device === 'cpu'
          ? '모든 프로세서를 CPU로 실행합니다. CUDA를 지정한 경우 스테이지 편집에서 해당 프로세서의 매개변수를 CPU에 맞게 변경하세요.'
          : 'GPU를 요청한 프로세서만 GPU를 사용합니다. 프로세서 매개변수는 자동으로 바뀌지 않습니다.'}</p>
        {choice && <>
          <p>{choice.version.description || choice.pipeline.description || '등록된 설명이 없습니다.'}</p>
          <p className="model-training-help">스테이지 {choice.definition.stageNodes.length}개 · {choice.definition.stageNodes.map(n => n.label).join(', ')}　|　출력 · {choice.definition.outputs.map(o => o.name).join(', ')}</p>
        </>}
      </fieldset>
      <fieldset disabled={busy}>
        <legend>{title} 입력 · {bindings.filter(([, value]) => value).length} / {ports.length}</legend>
        <div className="training-ports">
          {ports.map(port => <div key={port.name}>
            <strong>{port.name}</strong>
            <button type="button" aria-label={port.name + ' 입력 선택'} onClick={() => setEditing(port.name)}>선택</button>
            <span>{inputs[port.name]?.summary ?? port.description ?? '입력을 선택하세요.'}</span>
            {inputs[port.name] && <button type="button" aria-label={port.name + ' 선택 해제'} onClick={() => {
              const next = { ...inputs }; delete next[port.name]; setInputs(next)
            }}>해제</button>}
          </div>)}
        </div>
        {editing && <TrainingInputDialog accessToken={accessToken} workspaceId={workspaceId} port={editing} initial={inputs[editing]}
          onCancel={() => setEditing('')} onApply={value => {
            setInputs(previous => ({ ...previous, [editing]: value })); setEditing(''); setError('')
          }} />}
        <div className="model-training-actions"><button type="submit" disabled={!ready || busy}>{title}{busy ? ' 접수 중…' : ' 실행'}</button></div>
      </fieldset>
    </>}
  </form>
}
