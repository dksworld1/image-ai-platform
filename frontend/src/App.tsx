import { lazy, Suspense, useCallback, useEffect, useState } from 'react'
import type { AuthToken } from './api/auth'
import { clearAuthSession, loadAuthSession, saveAuthSession } from './authSession'
import AppLayout from './layout/AppLayout'
import HomePage from './pages/HomePage'
import LoginPage from './pages/LoginPage'
import DatasetCreatePage from './pages/DatasetCreatePage'
import DatasetListPage from './pages/DatasetListPage'
const PipelineEditorPage = lazy(() => import('./pages/PipelineEditorPage'))
const ImageProcessingStageEditorPage = lazy(() => import('./pages/ImageProcessingStageEditorPage'))
import DatasetManagePage from './pages/DatasetManagePage'

export default function App() {
  const [token, setToken] = useState(loadAuthSession)

  const logout = useCallback(() => {
    clearAuthSession()
    window.history.replaceState(null, '', '/')
    setToken(null)
  }, [])

  useEffect(() => {
    if (token === null) return
    const timeout = window.setTimeout(logout, Math.max(0, token.expiresAt - Date.now()))
    return () => window.clearTimeout(timeout)
  }, [token, logout])

  function handleLogin(result: AuthToken) {
    setToken(saveAuthSession(result))
  }

  if (token === null) return <LoginPage onLogin={handleLogin} />

  let path = window.location?.pathname ?? '/'
  if (path === '/stages') {
    path = '/stages/image-processing'
    window.history.replaceState(null, '', path + (window.location.search ?? '') + (window.location.hash ?? ''))
  }
  if (path === '/datasets/versions' || path === '/datasets/images') {
    const query = new URLSearchParams(window.location.search)
    query.delete('tab')
    window.history.replaceState(null, '', '/datasets/manage' + (query.size ? '?' + query.toString() : ''))
    path = '/datasets/manage'
  }

  return (
    <AppLayout userId={token.userId} username={token.username} onLogout={logout} currentPath={path}>
      {path === '/' ? <HomePage /> : path === '/datasets' ? <DatasetListPage accessToken={token.accessToken} />
        : path === '/pipelines' ? <Suspense fallback={<p>파이프라인 편집기를 불러오는 중입니다.</p>}><PipelineEditorPage accessToken={token.accessToken} /></Suspense>
        : path === '/stages/image-processing' ? <Suspense fallback={<p>이미지 처리 편집기를 불러오는 중입니다.</p>}><ImageProcessingStageEditorPage accessToken={token.accessToken} /></Suspense>
        : path === '/datasets/new' ? <DatasetCreatePage accessToken={token.accessToken} />
        : path === '/datasets/manage' || path === '/datasets/images' ? <DatasetManagePage accessToken={token.accessToken} /> : (
        <section>
          <h1>페이지를 찾을 수 없습니다</h1>
          <a href="/">시작 화면으로 이동</a>
        </section>
      )}
    </AppLayout>
  )
}
