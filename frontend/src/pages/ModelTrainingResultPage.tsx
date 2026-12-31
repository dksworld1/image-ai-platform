import TrainingLineage from './TrainingLineage'
import { useWorkspaceId } from '../layout/AppLayout'
import { useEffect, useState } from 'react'
import { downloadTrainingFile, isActiveTraining, trainingRequest, type TrainingDetail } from '../api/modelTraining'
import { modelRequest, type ModelDetail } from '../api/models'
import ClassificationMetrics from './ClassificationMetrics'
import { statusName } from './ModelTrainingPage'

export default function ModelTrainingResultPage({ accessToken }: { accessToken: string }) {
  const workspaceId = useWorkspaceId()
  const runId = decodeURIComponent(window.location.pathname.split('/').filter(Boolean).at(-1) ?? '')
  const [detail, setDetail] = useState<TrainingDetail | null>(null)
  const [model, setModel] = useState<ModelDetail | null>(null)
  const [error, setError] = useState('')
  const [refresh, setRefresh] = useState(0)
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    if (!workspaceId) return
    const controller = new AbortController(); let timer: ReturnType<typeof setTimeout> | undefined
    trainingRequest<TrainingDetail>(accessToken, '/runs/' + encodeURIComponent(runId), controller.signal).then(result => {
      if (controller.signal.aborted) return
      if (result.item.run.workspaceId !== workspaceId) throw new Error('현재 워크스페이스의 실행이 아닙니다.')
      setDetail(result)
      if (isActiveTraining(result.item.run.status)) timer = setTimeout(() => setAttempt(value => value + 1), 3000)
    }).catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '학습 결과 조회 실패') })
    return () => { controller.abort(); clearTimeout(timer) }
  }, [accessToken, runId, attempt, workspaceId])
  useEffect(() => {
    const file = detail?.files.find(file => file.portName === 'model' && file.name === 'model.json')
    if (!file) return
    const controller = new AbortController()
    modelRequest<ModelDetail>(accessToken, '/' + encodeURIComponent(file.artifactId), controller.signal).then(value => { if (!controller.signal.aborted) setModel(value) })
      .catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '모델 지표 조회 실패') })
    return () => controller.abort()
  }, [detail, accessToken])
  const item = detail?.item.run.workspaceId === workspaceId ? detail.item : undefined
  return <section className="model-training-result" aria-labelledby="training-result-title">
    <p className="page-location">모델 / 모델 학습 / 실행 상세</p><h1 id="training-result-title">{item?.run.name ?? '학습 실행 상세'}</h1>
    <div className="model-training-toolbar"><a href={'/model-training?tab=history' + (item ? '&workspaceId=' + encodeURIComponent(item.run.workspaceId) : '')}>학습 이력으로</a><button type="button" onClick={() => { setError(''); setRefresh(value => value + 1); setAttempt(value => value + 1) }}>새로고침</button></div>
    {error && <p role="alert">{error}</p>}
    {!detail && !error && <p role="status">학습 실행을 불러오는 중입니다.</p>}
    {item && <>
      <p role="status" className={`training-status training-status-${item.run.status.toLowerCase()}`}>{statusName(item.run.status)}</p>
      {detail && <TrainingLineage key={item.run.runId} detail={detail} accessToken={accessToken} refresh={refresh} />}
      <details className="training-receipt"><summary>학습 접수 정보 및 입력 원본</summary>
      <dl className="model-training-summary">
        {item.pipelineName && <><dt>파이프라인</dt><dd>{item.pipelineName} · v{item.pipelineVersionNumber}</dd></>}
        {item.run.pipelineRunId && <><dt>파이프라인 실행 ID</dt><dd>{item.run.pipelineRunId}</dd></>}
        {item.datasetName && <><dt>입력 데이터</dt><dd>{item.datasetName} · v{item.datasetVersionNumber}</dd></>}
        {item.labelName && <><dt>라벨 버전</dt><dd>{item.labelName} · v{item.labelVersionNumber}</dd></>}
        {!!detail?.inputs?.length && <><dt>입력 아티팩트</dt><dd>{detail.inputs.map(input => <div key={input.portName}>
          <strong>{input.portName}</strong> · {input.source === 'artifact' ? '기존 아티팩트' : input.source === 'labels' ? '라벨' : { images: '이미지', files: '데이터 파일', both: '이미지와 데이터 파일' }[input.kind]} · {input.artifactId ?? '미생성'}
        </div>)}</dd></>}
        <dt>모델 출력 스테이지</dt><dd>{item.stageName} · v{item.stageVersionNumber}</dd>
        <dt>접수 시각</dt><dd>{new Date(item.run.createdAt).toLocaleString('ko-KR')}</dd>
        <dt>시작 / 종료</dt><dd>{item.run.startedAt ? new Date(item.run.startedAt).toLocaleString('ko-KR') : '-'} / {item.run.finishedAt ? new Date(item.run.finishedAt).toLocaleString('ko-KR') : '-'}</dd>
        <dt>실행 ID</dt><dd>{item.run.runId}</dd>
      </dl>
      </details>
      {item.run.error && <p role="alert">{item.run.error}</p>}
      {isActiveTraining(item.run.status) && <p>진행 상태를 자동으로 갱신합니다. 완료 후 산출물과 로그를 확인할 수 있습니다.</p>}
      {model?.metadata.metrics && <ClassificationMetrics metrics={model.metadata.metrics} />}
      <h2>학습 산출물</h2>
      {detail?.files.length ? <ul className="training-output-files">{detail.files.map(file => <li key={file.fileId}><span>{file.portName === 'model' ? '모델' : file.portName}</span> <button type="button" onClick={() => { setError(''); void downloadTrainingFile(accessToken, runId, file).catch(reason => setError(reason instanceof Error ? reason.message : '다운로드 실패')) }}>{file.name}</button> <small>{file.sizeBytes.toLocaleString()} bytes</small></li>)}</ul>
        : <p>{item.run.status === 'SUCCEEDED' ? '등록된 산출물이 없습니다.' : '아직 확정된 산출물이 없습니다.'}</p>}
      <h2>모델 출력 스테이지 실행 로그</h2>
      {detail?.execution?.attempts.map((attempt, index) => <details key={attempt.attemptId}><summary>실행 {index + 1} · {statusName(attempt.status)}</summary>{attempt.error && <p>{attempt.error}</p>}
        <pre>{attempt.stdoutText || '표준 출력 없음'}</pre>{attempt.stderrText && <pre>{attempt.stderrText}</pre>}</details>)}
      {!detail?.execution && <p>{isActiveTraining(item.run.status) ? '실행 결과가 기록되면 로그가 표시됩니다.' : '스테이지 실행 로그가 없습니다.'}</p>}
    </>}
  </section>
}
