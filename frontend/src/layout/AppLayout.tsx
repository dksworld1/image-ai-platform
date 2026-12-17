import { createContext, useContext, useEffect, useLayoutEffect, useState, type ReactNode } from 'react'
import { fetchTheme, saveTheme, type Theme } from '../api/auth'
import { fetchWorkspaces, type Workspace } from '../api/workspaces'
import { applyTheme, loginThemeKey } from '../theme'

const WorkspaceContext = createContext('')
export const useWorkspaceId = () => useContext(WorkspaceContext)

function PersonalSettings({ accessToken }: { accessToken: string }) {
  const [saved, setSaved] = useState<Theme | null>(null)
  const [pending, setPending] = useState<Theme | null>(null)
  const [error, setError] = useState('')
  const theme = pending ?? saved

  useEffect(() => {
    const controller = new AbortController()
    fetchTheme(accessToken, controller.signal).then(value => {
      if (!controller.signal.aborted) setSaved(value)
    }).catch(() => {
      if (!controller.signal.aborted) setError('테마를 불러오지 못했습니다.')
    })
    return () => controller.abort()
  }, [accessToken])

  useLayoutEffect(() => {
    applyTheme(theme ?? 'DARK')
  }, [theme])

  useEffect(() => {
    if (saved) localStorage.setItem(loginThemeKey, saved.toLowerCase())
  }, [saved])

  async function chooseTheme(value: Theme) {
    setError('')
    setPending(value)
    try {
      await saveTheme(accessToken, value)
      setSaved(value)
    } catch {
      setError('테마를 저장하지 못했습니다.')
    } finally {
      setPending(null)
    }
  }

  return (
    <details className="navigation-group">
      <summary><h2>개인 설정</h2></summary>
      <fieldset className="theme-picker" disabled={pending !== null || (saved === null && !error)}>
        <legend>화면 테마</legend>
        <label><input type="radio" name="theme" value="DARK" checked={theme === 'DARK'} onChange={() => chooseTheme('DARK')} />다크</label>
        <label><input type="radio" name="theme" value="LIGHT" checked={theme === 'LIGHT'} onChange={() => chooseTheme('LIGHT')} />라이트</label>
      </fieldset>
      {error && <p className="login-error" role="alert">{error}</p>}
    </details>
  )
}

export default function AppLayout({ children, accessToken, userKey, userId, username, onLogout, currentPath, developer }: {
  children: ReactNode
  accessToken: string
  userKey: string
  userId: string
  username: string | null
  onLogout: () => void
  currentPath: string
  developer: boolean
}) {
  const storageKey = 'image-ai-platform.workspace.' + userKey
  const [spaces, setSpaces] = useState<Workspace[] | null>(null)
  const [error, setError] = useState('')
  const [workspaceId, setWorkspaceId] = useState('')

  useEffect(() => {
    const controller = new AbortController()
    fetchWorkspaces(accessToken, controller.signal).then(rows => {
      if (controller.signal.aborted) return
      const requested = new URLSearchParams(window.location.search).get('workspaceId')
      const saved = sessionStorage.getItem(storageKey)
      const active = rows.find(row => row.workspaceId === requested)
        ?? rows.find(row => row.workspaceId === saved) ?? rows[0]
      if (active) sessionStorage.setItem(storageKey, active.workspaceId)
      setWorkspaceId(active?.workspaceId ?? '')
      setSpaces(rows)
    }).catch(reason => {
      if (!controller.signal.aborted) setError(reason.message)
    })
    return () => controller.abort()
  }, [accessToken, storageKey])

  function changeWorkspace(id: string) {
    const url = new URL(window.location.href)
    url.pathname = currentPath.replace(/^(\/model-(?:training|inference))\/runs\/.*$/, '$1')
    const tab = url.searchParams.get('tab')
    url.search = ''
    url.searchParams.set('workspaceId', id)
    if (tab) url.searchParams.set('tab', tab)
    window.location.replace(url)
  }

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
        <label className="workspace-select">
          워크스페이스
          <select aria-label="워크스페이스" value={workspaceId} disabled={!spaces?.length} onChange={event => changeWorkspace(event.target.value)}>
            {!spaces?.length && <option value="">{error ? '조회 실패' : spaces ? '사용 가능한 공간 없음' : '불러오는 중…'}</option>}
            {spaces?.map(space => <option key={space.workspaceId} value={space.workspaceId}>{space.name}</option>)}
          </select>
        </label>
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
        <PersonalSettings key={userKey} accessToken={accessToken} />
      </nav>
      <main className="app-main">
        {error && <p role="alert">{error} <button onClick={() => window.location.reload()}>다시 불러오기</button></p>}
        {spaces?.length === 0 && <p role="status">사용 가능한 워크스페이스가 없습니다.</p>}
        {((!error && spaces?.length !== 0) || currentPath === '/' || currentPath === '/developer') &&
          <WorkspaceContext.Provider value={workspaceId}>{children}</WorkspaceContext.Provider>}
      </main>
    </div>
  )
}
