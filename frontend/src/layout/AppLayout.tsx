import type { ReactNode } from 'react'

export default function AppLayout({ children, userId, username, onLogout, currentPath, developer }: {
  children: ReactNode
  userId: string
  username: string | null
  onLogout: () => void
  currentPath: string
  developer: boolean
}) {
  function datasetLink(path: string) {
    const id = typeof window === 'undefined' ? null : new URLSearchParams(window.location?.search ?? '').get('datasetId')
    return path + (id ? '?datasetId=' + encodeURIComponent(id) : '')
  }
  return (
    <div className={`app-layout${['/models', '/model-inference', '/model-training', '/pipelines', '/stages/image-processing', '/datasets', '/datasets/manage', '/datasets/images', '/datasets/versions', '/datasets/labels'].includes(currentPath) || currentPath.startsWith('/model-inference/runs/') ? ' dataset-list-layout' : ''}`}>
      <header className="app-header">
        <a className="brand" href="/">Image AI Platform</a>
        <div className="header-account">
          <div className="account-info">
            <span className="account-label">로그인 계정</span>
            <span className="account-user-id">{userId}</span>
            {username && <span className="account-name">{username}</span>}
          </div>
          <button className="logout-button" type="button" onClick={onLogout}>로그아웃</button>
        </div>
      </header>
      <nav className="app-navigation" aria-label="업무 메뉴">
        <a className="navigation-link" href="/" aria-current={currentPath === '/' ? 'page' : undefined}>시작 화면</a>
        <details className="navigation-group" open={currentPath === '/datasets' || currentPath.startsWith('/datasets/')}>
          <summary><h2 id="dataset-menu-title">데이터셋</h2></summary>
          <ul aria-labelledby="dataset-menu-title">
            <li><a className="navigation-link" href="/datasets"
              aria-current={currentPath === '/datasets' ? 'page' : undefined}>데이터셋 목록</a></li>
            <li>
              <a className="navigation-link" href="/datasets/new"
                aria-current={currentPath === '/datasets/new' ? 'page' : undefined}>데이터셋 생성</a>
            </li>
            <li><a className="navigation-link" href={datasetLink('/datasets/manage')} onClick={event => { event.currentTarget.href = datasetLink('/datasets/manage') }}
              aria-current={['/datasets/manage', '/datasets/images'].includes(currentPath) ? 'page' : undefined}>데이터셋 관리</a></li>
            <li><a className="navigation-link" href={datasetLink('/datasets/labels')}
              onClick={event => { event.currentTarget.href = datasetLink('/datasets/labels') }}
              aria-current={currentPath === '/datasets/labels' ? 'page' : undefined}>라벨 관리</a></li>
          </ul>
        </details>
        <details className="navigation-group" open={currentPath.startsWith('/stages/')}>
          <summary><h2 id="stage-menu-title">스테이지 편집</h2></summary>
          <ul aria-labelledby="stage-menu-title">
            <li><a className="navigation-link" href="/stages/image-processing"
              aria-current={currentPath === '/stages/image-processing' ? 'page' : undefined}>이미지 처리</a></li>
          </ul>
        </details>
        <a className="navigation-link" href="/model-training" aria-current={currentPath.startsWith('/model-training') ? 'page' : undefined}>모델 학습</a>
        <a className="navigation-link" href="/models" aria-current={currentPath === '/models' ? 'page' : undefined}>모델 목록</a>
        <a className="navigation-link" href="/model-inference" aria-current={currentPath.startsWith('/model-inference') ? 'page' : undefined}>모델 추론</a>
        <a className="navigation-link" href="/pipelines" aria-current={currentPath === '/pipelines' ? 'page' : undefined}>파이프라인 편집</a>
        {developer && <a className="navigation-link" href="/developer" aria-current={currentPath === '/developer' ? 'page' : undefined}>개발자 도구</a>}
      </nav>
      <main className="app-main">{children}</main>
    </div>
  )
}
