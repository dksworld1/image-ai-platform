import type { ClassificationMetrics as Metrics } from '../api/models'
export default function ClassificationMetrics({ metrics }: { metrics: Metrics }) {
  return <section className="classification-metrics" aria-label="분류 평가 지표"><h2>{metrics.split === 'test' ? '독립 테스트 평가' : '학습 검증 평가'}</h2>
    <p>평가 이미지 {metrics.sampleCount}개 · 혼동행렬의 행은 정답, 열은 예측입니다.</p>
    <dl className="model-training-summary">{([['정확도', metrics.accuracy], ['정밀도 (macro)', metrics.precisionMacro], ['재현율 (macro)', metrics.recallMacro], ['F1 (macro)', metrics.f1Macro]] as const).map(([name, value]) => <div key={name} className="inference-input-summary"><dt>{name}</dt><dd>{(value * 100).toFixed(2)}%</dd></div>)}</dl>
    <div className="classification-matrix"><table className="dataset-table"><caption>혼동행렬</caption><thead><tr><th>정답 / 예측</th>{metrics.classes.map(label => <th key={label} scope="col">{label}</th>)}</tr></thead><tbody>{metrics.confusionMatrix.map((row, i) => <tr key={metrics.classes[i]}><th scope="row">{metrics.classes[i]}</th>{row.map((count, j) => <td key={j}>{count}</td>)}</tr>)}</tbody></table></div>
  </section>
}
