import { useEffect, useState } from 'react'
import { downloadInferenceFile, inferenceRequest, type InferenceDetail } from '../api/modelInference'
import { isActiveTraining } from '../api/modelTraining'
import { statusName } from './ModelTrainingPage'

export default function ModelInferenceResultPage({ accessToken }: { accessToken: string }) {
  const runId = decodeURIComponent(window.location.pathname.split('/').filter(Boolean).at(-1) ?? '')
  const [detail, setDetail] = useState<InferenceDetail | null>(null)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    const controller = new AbortController(); let timer: ReturnType<typeof setTimeout> | undefined
    inferenceRequest<InferenceDetail>(accessToken, '/runs/' + encodeURIComponent(runId), controller.signal).then(result => {
      if (controller.signal.aborted) return
      setDetail(result)
      if (isActiveTraining(result.item.run.status)) timer = setTimeout(() => setAttempt(value => value + 1), 3000)
    }).catch(reason => { if (!controller.signal.aborted) setError(reason instanceof Error ? reason.message : '추론 결과 조회 실패') })
    return () => { controller.abort(); clearTimeout(timer) }
  }, [accessToken, runId, attempt])
  const item = detail?.item
  return <section className="model-training-result" aria-labelledby="training-result-title">
    <p className="page-location">모델 / 모델 추론 / 실행 상세</p><h1 id="training-result-title">{item?.run.name ?? '추론 실행 상세'}</h1>
    <div className="model-training-toolbar"><a href={'/model-inference?tab=history' + (item ? '&workspaceId=' + encodeURIComponent(item.run.workspaceId) : '')}>추론 이력으로</a><button type="button" onClick={() => { setError(''); setAttempt(value => value + 1) }}>새로고침</button></div>
    {error && <p role="alert">{error}</p>}
    {!detail && !error && <p role="status">추론 실행을 불러오는 중입니다.</p>}
    {item && <>
      <p role="status" className={`training-status training-status-${item.run.status.toLowerCase()}`}>{statusName(item.run.status)}</p>
      <dl className="model-training-summary">
        <dt>추론 스테이지</dt><dd>{item.stageName} · v{item.stageVersionNumber}</dd>
        <dt>접수 시각</dt><dd>{new Date(item.run.createdAt).toLocaleString('ko-KR')}</dd>
        <dt>시작 / 종료</dt><dd>{item.run.startedAt ? new Date(item.run.startedAt).toLocaleString('ko-KR') : '-'} / {item.run.finishedAt ? new Date(item.run.finishedAt).toLocaleString('ko-KR') : '-'}</dd>
        <dt>실행 ID</dt><dd>{item.run.runId}</dd>
      </dl>
      {item.run.error && <p role="alert">{item.run.error}</p>}
      {isActiveTraining(item.run.status) && <p>진행 상태를 자동으로 갱신합니다. 완료 후 산출물과 로그를 확인할 수 있습니다.</p>}
      <h2>입력 포트 연결</h2>
      <dl className="model-training-summary">{detail?.inputs.map(input => <div className="inference-input-summary" key={input.portName}><dt>{input.portName}</dt><dd>{input.displayName}</dd></div>)}</dl>
      {!detail?.inputs.length && <p>외부 입력 없이 실행한 스테이지입니다.</p>}
      <h2>추론 산출물</h2>
      {detail?.files.length ? <ul className="training-output-files">{detail.files.map(file => <li key={file.fileId}><span>{file.portName}</span> <button type="button" onClick={() => { setError(''); void downloadInferenceFile(accessToken, runId, file).catch(reason => setError(reason instanceof Error ? reason.message : '다운로드 실패')) }}>{file.name}</button> <small>{file.sizeBytes.toLocaleString()} bytes</small></li>)}</ul>
        : <p>{item.run.status === 'SUCCEEDED' ? '등록된 산출물이 없습니다.' : '아직 확정된 산출물이 없습니다.'}</p>}
      <h2>실행 로그</h2>
      {detail?.execution?.attempts.map((attempt, index) => <details key={attempt.attemptId}><summary>실행 {index + 1} · {statusName(attempt.status)}</summary>{attempt.error && <p>{attempt.error}</p>}
        <pre>{attempt.stdoutText || '표준 출력 없음'}</pre>{attempt.stderrText && <pre>{attempt.stderrText}</pre>}</details>)}
      {!detail?.execution && <p>{isActiveTraining(item.run.status) ? '실행 결과가 기록되면 로그가 표시됩니다.' : '스테이지 실행 로그가 없습니다.'}</p>}
    </>}
  </section>
}
