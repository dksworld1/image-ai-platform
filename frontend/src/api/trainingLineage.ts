import { artifactTitle, type Summary } from './provenance'

type Execution = { status: string; startedAt: string; finishedAt: string | null }
type Definition = { name: string; runId: string; versionId: string; versionNo: number }
type Node = Definition & { nodeId: string | null; label: string | null }
export type TrainingStage = Node & Execution & { stageId: string }
export type TrainingProcessor = Node & { stageRunId: string; processorId: string; status: string; useGpu: boolean | null }
export type TrainingAttempt = Execution & { processorRunId: string; attemptId: string; attemptNumber: number; exitCode: number | null }
export type Binding = {
  ownerType: 'PIPELINE' | 'STAGE' | 'ATTEMPT'; ownerId: string; output: boolean; portName: string; artifactId: string
}
export type TrainingTrace = {
  pipeline: (Definition & Execution & { pipelineId: string }) | null
  stages: TrainingStage[]
  processors: TrainingProcessor[]
  attempts: TrainingAttempt[]
  ports: Binding[]
  artifacts: Summary[]
}

export function portTitle(row: Summary) {
  if (row.originType !== 'PROCESSOR_OUTPUT') return artifactTitle(row)
  const name = row.fileName || row.schemaName || row.outputPort
  return name || artifactTitle(row)
}

// 같은 정의를 반복 배치해도 실행 행은 합치지 않는다. 포트 이름은 단계마다 달라질 수 있다.
export function indexTrace(trace: TrainingTrace) {
  const ports = new Map<string, Binding[]>()
  const artifacts = new Map(trace.artifacts.map(a => [a.artifactId, a]))
  const stages = new Map(trace.stages.map((s, i) => [s.runId, { ...s, order: i + 1 }]))
  const processors = new Map(trace.processors.map(p => [p.runId, p]))
  const attempts = new Map(trace.attempts.map(a => [a.attemptId, a]))
  const producers = new Map<string, Binding>()
  for (const port of trace.ports) {
    const key = port.ownerType + ':' + port.ownerId
    if (!ports.has(key)) ports.set(key, [])
    ports.get(key)!.push(port)
    if (port.ownerType === 'ATTEMPT' && port.output) producers.set(port.artifactId, port)
  }
  function bindings(type: Binding['ownerType'], id: string, output: boolean) {
    return (ports.get(type + ':' + id) ?? []).filter(p => p.output === output)
  }
  function producer(id: string) {
    const output = producers.get(id)
    const attempt = output && attempts.get(output.ownerId)
    const processor = attempt && processors.get(attempt.processorRunId)
    const stage = processor && stages.get(processor.stageRunId)
    if (output && attempt && processor && stage) return { output, attempt, processor, stage }
  }
  function ancestry(id: string) {
    const seen = new Set<string>()
    const path: (NonNullable<ReturnType<typeof producer>> & { inputs: Binding[] })[] = []
    function visit(key: string) {
      if (seen.has(key)) return
      seen.add(key)
      const step = producer(key)
      if (!step) return
      const inputs = bindings('ATTEMPT', step.attempt.attemptId, false)
      for (const input of inputs) visit(input.artifactId)
      path.push({ ...step, inputs })
    }
    visit(id)
    return path
  }
  return { artifacts, bindings, producer, ancestry }
}
