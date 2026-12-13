const shortcuts = [
  { path: '/datasets/new', label: '데이터셋 생성', details: '이름, 설명, 첫 번째 워크스페이스' },
  { path: '/datasets/labels', label: '라벨 관리', details: '라벨 정의, 첫 이미지의 라벨과 속성, 새 버전 이름' },
  { path: '/stages/image-processing', label: '이미지 처리 스테이지', details: '스테이지 이름과 설명' },
  { path: '/pipelines', label: '파이프라인 편집', details: '파이프라인 이름과 설명' },
]

export default function DeveloperPage() {
  return <section aria-labelledby="developer-title">
    <h1 id="developer-title">개발자 도구</h1>
    <p>버튼을 누르면 해당 화면이 열리고 샘플 값이 입력됩니다. 내용을 확인한 뒤 기존 저장 버튼으로 저장할 수 있습니다.</p>
    <ul className="developer-shortcuts">
      {shortcuts.map(item => <li key={item.path}>
        <a className="secondary-action" href={`${item.path}?sample=1`}>{item.label}</a>
        <span>{item.details}</span>
      </li>)}
    </ul>
  </section>
}
