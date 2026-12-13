import { useCallback, useEffect, useRef, useState } from 'react'
import { ReactFlow, ReactFlowProvider, Background, Controls, MiniMap, Handle, Position, addEdge, applyNodeChanges, applyEdgeChanges, useReactFlow } from '@xyflow/react'
import type { Node, Edge, NodeProps, Connection, NodeChange, EdgeChange } from '@xyflow/react'
import '@xyflow/react/dist/style.css'
import { fetchWorkspaces } from '../api/workspaces'
import type { Workspace } from '../api/workspaces'
import { pipelineRequest } from '../api/pipelines'
import type { Definition, Detail, Stage, Pipeline } from '../api/pipelines'

type CanvasData = { label: string; kind: 'stage' | 'input' | 'output'; stage?: Stage; description?: string | null }
type CanvasNode = Node<CanvasData, 'flowItem'>
function FlowItem({ data, selected }: NodeProps<CanvasNode>) {
  return <div className={`stage-flow-node ${selected ? 'selected' : ''} ${data.kind}`}>
    <div className="stage-node-kind">{data.kind === 'stage' ? `스테이지 · v${data.stage?.versionNo}` : data.kind === 'input' ? '파이프라인 입력' : '파이프라인 출력'}</div>
    <strong>{data.label}</strong>
    {data.kind === 'input' ? <Handle type="source" position={Position.Right} id="value" /> : data.kind === 'output' ? <Handle type="target" position={Position.Left} id="value" /> : <div className="stage-port-columns">
      <div>{data.stage?.inputs.map(p => <div className="stage-port" key={p.portName}><Handle type="target" position={Position.Left} id={p.portName} />{p.portName}{p.required ? ' *' : ''}</div>)}</div>
      <div>{data.stage?.outputs.map(p => <div className="stage-port output-port" key={p.portName}>{p.portName}<Handle type="source" position={Position.Right} id={p.portName} /></div>)}</div>
    </div>}
  </div>
}
const nodeTypes = { flowItem: FlowItem }
const point = (p: { x: number; y: number }) => ({ x: Number(p.x.toFixed(4)), y: Number(p.y.toFixed(4)) })
const nodeId = (kind: string, key: string) => `${kind}:${key}`
const keyOf = (id: string) => id.slice(id.indexOf(':') + 1)

export default function PipelineEditorPage({ accessToken, sample = false }: { accessToken: string; sample?: boolean }) {
  return <ReactFlowProvider><PipelineEditor accessToken={accessToken} sample={sample} /></ReactFlowProvider>
}
function PipelineEditor({ accessToken, sample }: { accessToken: string; sample: boolean }) {
  const flow = useReactFlow<CanvasNode>()
  const [workspaces, setWorkspaces] = useState<Workspace[]>([])
  const [workspaceId, setWorkspaceId] = useState('')
  const [pipelines, setPipelines] = useState<Pipeline[]>([])
  const [stages, setStages] = useState<Stage[]>([])
  const [detail, setDetail] = useState<Detail | null>(null)
  const [nodes, setNodes] = useState<CanvasNode[]>([])
  const [edges, setEdges] = useState<Edge[]>([])
  const [name, setName] = useState(sample ? '샘플 외관 검사 파이프라인' : '')
  const [description, setDescription] = useState(sample ? '이미지 검사 스테이지를 연결하는 개발용 파이프라인입니다.' : '')
  const [busy, setBusy] = useState(false)
  const [dirty, setDirty] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const [selected, setSelected] = useState<string | null>(null)
  const [nodeLabel, setNodeLabel] = useState('')
  const [propertiesDirty, setPropertiesDirty] = useState(false)
  const [inputName, setInputName] = useState('')
  const [outputName, setOutputName] = useState('')
  const generation = useRef(0)
  const autoOpened = useRef(false)
  const readonly = detail?.version.status !== 'DRAFT' || !detail.canManage
  const selectedNode = nodes.find(n => n.id === selected)
  const pending = dirty || propertiesDirty
  const canLeave = () => !pending || window.confirm('저장하지 않은 변경을 버리고 이동할까요?')

  useEffect(() => {
    const controller = new AbortController()
    fetchWorkspaces(accessToken, controller.signal).then(rows => { setWorkspaces(rows); setWorkspaceId(rows[0]?.workspaceId ?? '') }).catch(e => { if (!controller.signal.aborted) setError(String(e.message)) })
    return () => controller.abort()
  }, [accessToken])
  useEffect(() => {
    if (!workspaceId) return
    const controller = new AbortController(); generation.current++
    setDetail(null); setNodes([]); setEdges([]); setSelected(null); setDirty(false); setPropertiesDirty(false); setError(''); setBusy(true)
    Promise.all([pipelineRequest<Pipeline[]>(accessToken, `?workspaceId=${encodeURIComponent(workspaceId)}`, 'GET', undefined, controller.signal), pipelineRequest<Stage[]>(accessToken, `/stages?workspaceId=${encodeURIComponent(workspaceId)}`, 'GET', undefined, controller.signal)])
      .then(([s, p]) => { if (!controller.signal.aborted) { setPipelines(s); setStages(p) } })
      .catch(e => { if (!controller.signal.aborted) setError(e.message) }).finally(() => { if (!controller.signal.aborted) setBusy(false) })
    return () => controller.abort()
  }, [accessToken, workspaceId])
  useEffect(() => {
    if (!pending) return
    const leave = (e: BeforeUnloadEvent) => { e.preventDefault(); e.returnValue = '' }
    window.addEventListener('beforeunload', leave); return () => window.removeEventListener('beforeunload', leave)
  }, [pending])

  function install(d: Detail) {
    autoOpened.current = true
    const def = d.definition
    const ns: CanvasNode[] = def.stageNodes.map(n => {
      const stage = stages.find(p => p.stageVersionId === n.stageVersionId)
      if (!stage) throw new Error('참조된 스테이지 카탈로그를 찾을 수 없습니다.')
      return { id: nodeId('stage', n.key), type: 'flowItem', position: n.position, data: { kind: 'stage', label: n.label, stage } }
    })
    ns.push(...def.inputs.map(i => ({ id: nodeId('input', i.key), type: 'flowItem' as const, position: i.position, data: { kind: 'input' as const, label: i.name, description: i.description } })))
    ns.push(...def.outputs.map(o => ({ id: nodeId('output', o.name), type: 'flowItem' as const, position: o.position, data: { kind: 'output' as const, label: o.name } })))
    const es: Edge[] = def.stageEdges.map((e, i) => ({ id: `edge-${i}`, source: nodeId('stage', e.sourceStageNodeKey), sourceHandle: e.sourcePort, target: nodeId('stage', e.targetStageNodeKey), targetHandle: e.targetPort }))
    es.push(...def.inputBindings.map((b, i) => ({ id: `binding-${i}`, source: nodeId('input', b.inputKey), sourceHandle: 'value', target: nodeId('stage', b.targetStageNodeKey), targetHandle: b.targetPort })))
    es.push(...def.outputs.map((o, i) => ({ id: `output-${i}`, source: nodeId('stage', o.sourceStageNodeKey), sourceHandle: o.sourcePort, target: nodeId('output', o.name), targetHandle: 'value' })))
    setDetail(d); setNodes(ns); setEdges(es); setDirty(false); setPropertiesDirty(false); setSelected(null)
    void flow.setViewport(def.viewport)
    window.history.replaceState(null, '', `/pipelines?pipelineId=${encodeURIComponent(d.pipeline.pipelineId)}&versionId=${encodeURIComponent(d.version.pipelineVersionId)}`)
  }
  async function perform(action: () => Promise<void>) {
    setBusy(true); setError(''); setMessage('')
    try { await action() } catch (e) { setError(e instanceof Error ? e.message : '요청에 실패했습니다.') } finally { setBusy(false) }
  }
  async function open(pipelineId: string, versionId?: string) {
    if (!canLeave()) return
    const requestGeneration = generation.current
    await perform(async () => {
      const d = await pipelineRequest<Detail>(accessToken, `/${encodeURIComponent(pipelineId)}${versionId ? `/versions/${encodeURIComponent(versionId)}` : ''}`)
      if (requestGeneration === generation.current) install(d)
    })
  }
  useEffect(() => {
    if (autoOpened.current || busy || pipelines.length === 0) return
    autoOpened.current = true
    const q = new URLSearchParams(window.location.search); const id = q.get('pipelineId')
    if (id && pipelines.some(s => s.pipelineId === id)) void open(id, q.get('versionId') ?? undefined)
  })
  function freshPosition() {
    const p = flow.screenToFlowPosition({ x: window.innerWidth / 2, y: window.innerHeight / 2 })
    return point({ x: p.x + (nodes.length % 4) * 35, y: p.y + (nodes.length % 4) * 35 })
  }
  function addStage(p: Stage) {
    if (readonly || busy) return
    setNodes(ns => [...ns, { id: nodeId('stage', crypto.randomUUID()), type: 'flowItem', position: freshPosition(), data: { kind: 'stage', label: p.name, stage: p } }]); setDirty(true)
  }
  function addBoundary(kind: 'input' | 'output', value: string) {
    const label = value.trim()
    if (!label || label.length > 100 || nodes.some(n => n.data.kind === kind && n.data.label === label)) { setError('입출력 이름은 1~100자로 고유하게 입력해 주세요.'); return }
    setNodes(ns => [...ns, { id: nodeId(kind, label), type: 'flowItem', position: freshPosition(), data: { kind, label } }]); setDirty(true)
    if (kind === 'input') setInputName(''); else setOutputName('')
  }
  const validConnection = useCallback((c: Connection | Edge) => {
    const source = nodes.find(n => n.id === c.source), target = nodes.find(n => n.id === c.target)
    if (!source || !target || source === target || !c.sourceHandle || !c.targetHandle) return false
    if (source.data.kind === 'output' || target.data.kind === 'input' || (source.data.kind === 'input' && target.data.kind === 'output')) return false
    if (edges.some(e => e.id !== ('id' in c ? c.id : undefined) && e.target === c.target && e.targetHandle === c.targetHandle)) return false
    const seen = new Set<string>(); const todo = [c.target]
    while (todo.length) { const id = todo.pop()!; if (id === c.source) return false; if (seen.has(id)) continue; seen.add(id); edges.filter(e => e.source === id).forEach(e => todo.push(e.target)) }
    return true
  }, [nodes, edges])
  function connect(c: Connection) { if (!readonly && validConnection(c)) { setEdges(es => addEdge(c, es)); setDirty(true) } }
  function changeNodes(changes: NodeChange<CanvasNode>[]) {
    const allowed = changes.filter(c => !readonly || c.type === 'select' || c.type === 'dimensions')
    setNodes(ns => applyNodeChanges(allowed, ns))
    if (allowed.some(c => c.type === 'position' || c.type === 'remove')) setDirty(true)
    const removed = new Set(allowed.filter(c => c.type === 'remove').map(c => c.id))
    if (removed.size) {
      setEdges(es => es.filter(e => !removed.has(e.source) && !removed.has(e.target)))
      if (selected && removed.has(selected)) { setSelected(null); setPropertiesDirty(false) }
    }
  }
  function changeEdges(changes: EdgeChange[]) {
    const allowed = changes.filter(c => !readonly || c.type === 'select'); setEdges(es => applyEdgeChanges(allowed, es))
    if (allowed.some(c => c.type === 'remove')) setDirty(true)
  }
  function selectNode(n: CanvasNode) {
    if (propertiesDirty && !window.confirm('적용하지 않은 속성 변경을 버릴까요?')) return
    setSelected(n.id); setNodeLabel(n.data.label); setPropertiesDirty(false)
  }
  function applyProperties() {
    try {
      if (!selectedNode) return
      const label = nodeLabel.trim(); if (!label || label.length > 200) throw new Error('이름은 1~200자로 입력해 주세요.')
      setNodes(ns => ns.map(n => n.id === selected ? { ...n, data: { ...n.data, label } } : n))
      setDirty(true); setPropertiesDirty(false); setError('')
    } catch (e) { setError(e instanceof Error ? e.message : '속성을 확인해 주세요.') }
  }
  function serialize(): Definition {
    if (!detail) throw new Error('파이프라인을 먼저 선택해 주세요.')
    const d: Definition = { schemaVersion: 1, expectedRevision: detail.version.revision, viewport: { ...point(flow.getViewport()), zoom: Number(flow.getViewport().zoom.toFixed(4)) }, inputs: [], stageNodes: [], stageEdges: [], inputBindings: [], outputs: [] }
    for (const n of nodes) {
      if (n.data.kind === 'stage') d.stageNodes.push({ key: keyOf(n.id), stageVersionId: n.data.stage!.stageVersionId, label: n.data.label, position: point(n.position) })
      else if (n.data.kind === 'input') d.inputs.push({ key: n.data.label, name: n.data.label, description: n.data.description ?? null, position: point(n.position) })
      else {
        const link = edges.find(e => e.target === n.id)
        if (!link) throw new Error(`출력 '${n.data.label}'에 스테이지 출력을 연결해 주세요. 연결 전에는 저장할 수 없습니다.`)
        d.outputs.push({ name: n.data.label, sourceStageNodeKey: keyOf(link.source), sourcePort: link.sourceHandle!, position: point(n.position) })
      }
    }
    for (const e of edges) {
      if (e.target.startsWith('output:')) continue
      if (e.source.startsWith('input:')) d.inputBindings.push({ inputKey: keyOf(e.source), targetStageNodeKey: keyOf(e.target), targetPort: e.targetHandle! })
      else d.stageEdges.push({ sourceStageNodeKey: keyOf(e.source), sourcePort: e.sourceHandle!, targetStageNodeKey: keyOf(e.target), targetPort: e.targetHandle! })
    }
    return d
  }
  const versionPath = detail ? `/${detail.pipeline.pipelineId}/versions/${detail.version.pipelineVersionId}` : ''
  return <section className="stage-editor-page">
    <header className="stage-page-heading"><div><h1>파이프라인 편집</h1><p>스테이지를 배치하고 포트를 연결해 처리 흐름을 구성합니다.</p></div><span>{detail ? `v${detail.version.versionNo} · ${detail.version.status === 'DRAFT' ? '작성본' : '공개'}${pending ? ' · 저장하지 않은 변경' : ''}` : '파이프라인을 생성하거나 선택해 주세요.'}</span></header>
    <div className="stage-toolbar">
      <label>워크스페이스 <select aria-label="워크스페이스" disabled={busy} value={workspaceId} onChange={e => { if (canLeave()) { setWorkspaceId(e.target.value); window.history.replaceState(null, '', '/pipelines') } }}>{workspaces.map(w => <option key={w.workspaceId} value={w.workspaceId}>{w.name}</option>)}</select></label>
      <label>파이프라인 <select aria-label="파이프라인" value={detail?.pipeline.pipelineId ?? ''} disabled={busy} onChange={e => { if (e.target.value) void open(e.target.value) }}><option value="">선택</option>{pipelines.map(s => <option key={s.pipelineId} value={s.pipelineId}>{s.name}</option>)}</select></label>
      {detail && <><label>버전 <select aria-label="버전" disabled={busy} value={detail.version.pipelineVersionId} onChange={e => void open(detail.pipeline.pipelineId, e.target.value)}>{detail.versions.map(v => <option key={v.pipelineVersionId} value={v.pipelineVersionId}>v{v.versionNo} · {v.status === 'DRAFT' ? '작성본' : '공개'}</option>)}</select></label>
        <button disabled={busy} onClick={() => void open(detail.pipeline.pipelineId, detail.version.pipelineVersionId)}>다시 불러오기</button>
        {!readonly && <><button disabled={busy || propertiesDirty} onClick={() => void perform(async () => { install(await pipelineRequest<Detail>(accessToken, versionPath + '/definition', 'PUT', serialize())); setMessage('저장했습니다.') })}>저장</button><button disabled={busy || pending} onClick={() => { if (window.confirm('이 버전을 공개하고 고정할까요?')) void perform(async () => { install(await pipelineRequest<Detail>(accessToken, versionPath + '/publish', 'POST', { expectedRevision: detail.version.revision })); setMessage('공개했습니다.') }) }}>공개</button></>}
        {detail.version.status === 'PUBLISHED' && detail.canManage && <button disabled={busy} onClick={() => void perform(async () => { install(await pipelineRequest<Detail>(accessToken, `/${detail.pipeline.pipelineId}/versions`, 'POST', { baseVersionId: detail.version.pipelineVersionId })); setMessage('새 작성본을 만들었습니다.') })}>이 버전으로 편집</button>}
      </>}
    </div>
    <form className="stage-create-form" onSubmit={e => { e.preventDefault(); if (!canLeave()) return; void perform(async () => { const d = await pipelineRequest<Detail>(accessToken, '', 'POST', { workspaceId, name, description: description || null }); setPipelines(s => [d.pipeline, ...s]); install(d); setName(''); setDescription(''); setMessage('파이프라인을 생성했습니다.') }) }}>
      <input aria-label="새 파이프라인 이름" placeholder="새 파이프라인 이름" maxLength={200} required value={name} onChange={e => setName(e.target.value)} disabled={busy} />
      <input aria-label="파이프라인 설명" placeholder="설명 (선택)" maxLength={2000} value={description} onChange={e => setDescription(e.target.value)} disabled={busy} />
      <button disabled={busy || !workspaceId}>파이프라인 생성</button>
    </form>
    {error && <p role="alert" className="stage-error">{error}</p>}{message && <p role="status">{message}</p>}
    <div className="stage-editor-body">
      <aside className="stage-palette"><h2>스테이지</h2><p>선택하면 캔버스에 추가됩니다.</p>{stages.map(p => <button key={p.stageVersionId} disabled={!detail || readonly || busy} onClick={() => addStage(p)}>{p.name} <small>v{p.versionNo}</small></button>)}{stages.length === 0 && <p>등록된 공개 스테이지가 없습니다. <a href="/stages/image-processing">이미지 처리 스테이지 편집</a>에서 먼저 공개해 주세요.</p>}
        <h2>파이프라인 입출력</h2><input aria-label="입력 이름" maxLength={100} value={inputName} onChange={e => setInputName(e.target.value)} placeholder="입력 이름" disabled={readonly || busy} /><button disabled={readonly || busy} onClick={() => addBoundary('input', inputName)}>입력 추가</button>
        <input aria-label="출력 이름" maxLength={100} value={outputName} onChange={e => setOutputName(e.target.value)} placeholder="출력 이름" disabled={readonly || busy} /><button disabled={readonly || busy} onClick={() => addBoundary('output', outputName)}>출력 추가</button>
        <p>출력은 스테이지 포트에 연결한 뒤 저장하세요. * 표시는 필수 입력입니다.</p><p>선택 후 Delete 키로 노드·연결을 제거할 수 있습니다.</p>
      </aside>
      <div className="stage-canvas" aria-label="파이프라인 캔버스" aria-busy={busy} style={busy ? { pointerEvents: 'none' } : undefined}>
        <ReactFlow<CanvasNode> nodes={nodes} edges={edges} nodeTypes={nodeTypes} onNodesChange={changeNodes} onEdgesChange={changeEdges} onConnect={connect} isValidConnection={validConnection}
          onNodeClick={(_, n) => selectNode(n)} onMoveEnd={e => { if (e && !readonly) setDirty(true) }} nodesDraggable={!readonly && !busy} nodesConnectable={!readonly && !busy} edgesReconnectable={false} deleteKeyCode={readonly || busy ? null : ['Backspace', 'Delete']} minZoom={0.1} maxZoom={4}>
          <Background /><Controls showInteractive={false} /><MiniMap pannable zoomable />
        </ReactFlow>
      </div>
      <aside className="stage-properties"><h2>선택 항목</h2>{selectedNode ? <><p>{selectedNode.data.kind === 'stage' ? selectedNode.data.stage?.name : '파이프라인 입출력'}</p>
        {selectedNode.data.kind === 'stage' ? <><p><a href={`/stages/image-processing?stageId=${encodeURIComponent(selectedNode.data.stage!.stageId)}&versionId=${encodeURIComponent(selectedNode.data.stage!.stageVersionId)}`} target="_blank" rel="noreferrer">스테이지 정의 보기</a></p><label>표시 이름<input aria-label="스테이지 표시 이름" value={nodeLabel} onChange={e => { setNodeLabel(e.target.value); setPropertiesDirty(true) }} disabled={readonly || busy} maxLength={200} /></label><button disabled={readonly || busy || !propertiesDirty} onClick={applyProperties}>속성 적용</button></> : <p>{selectedNode.data.label}</p>}
        {!readonly && <button disabled={busy} onClick={() => { setNodes(ns => ns.filter(n => n.id !== selected)); setEdges(es => es.filter(e => e.source !== selected && e.target !== selected)); setSelected(null); setPropertiesDirty(false); setDirty(true) }}>선택 노드 삭제</button>}
      </> : <p>노드를 클릭하면 표시 이름을 편집하고 참조 버전을 확인할 수 있습니다.</p>}</aside>
    </div>
  </section>
}
