import { lazy, Suspense, useCallback, useEffect, useState } from 'react'
import type { AuthToken } from './api/auth'
import { fetchDeveloperRole } from './api/auth'
import { clearAuthSession, loadAuthSession, revokeSession, saveAuthSession, sessionExpired } from './authSession'
import AppLayout from './layout/AppLayout'
import HomePage from './pages/HomePage'
import LoginPage from './pages/LoginPage'
import DatasetCreatePage from './pages/DatasetCreatePage'
import DatasetListPage from './pages/DatasetListPage'
const ModelListPage = lazy(() => import('./pages/ModelListPage'))
const ModelInferencePage = lazy(() => import('./pages/ModelInferencePage'))
const ModelInferenceResultPage = lazy(() => import('./pages/ModelInferenceResultPage'))
const ModelTrainingPage = lazy(() => import('./pages/ModelTrainingPage'))
const ModelTrainingResultPage = lazy(() => import('./pages/ModelTrainingResultPage'))
const PipelineEditorPage = lazy(() => import('./pages/PipelineEditorPage'))
const ImageProcessingStageEditorPage = lazy(() => import('./pages/ImageProcessingStageEditorPage'))
import DatasetManagePage from './pages/DatasetManagePage'
import DatasetLabelPage from './pages/DatasetLabelPage'
import DeveloperPage from './pages/DeveloperPage'

export default function App() {
  const [token, setToken] = useState(loadAuthSession)
  const [developerAccess, setDeveloperAccess] = useState<{ token: string; allowed: boolean } | null>(null)

  useEffect(() => {
    if (!token) return
    const controller = new AbortController()
    fetchDeveloperRole(token.accessToken, controller.signal).then(allowed => {
      if (!controller.signal.aborted) setDeveloperAccess({ token: token.accessToken, allowed })
    }).catch(() => {
      if (!controller.signal.aborted) setDeveloperAccess({ token: token.accessToken, allowed: false })
    })
    return () => controller.abort()
  }, [token])

  const endSession = useCallback(() => {
    clearAuthSession()
    window.history.replaceState(null, '', '/')
    setToken(null)
  }, [])

  useEffect(() => {
    if (token === null) return
    window.addEventListener(sessionExpired, endSession)
    const timeout = window.setTimeout(endSession, Math.max(0, (token.refreshExpiresAt ?? token.expiresAt) - Date.now()))
    return () => {
      window.removeEventListener(sessionExpired, endSession)
      window.clearTimeout(timeout)
    }
  }, [token, endSession])

  function logout() {
    void revokeSession().catch(() => window.alert('서버에서 로그아웃을 확인하지 못했습니다. 이 탭의 로그인 정보는 삭제했습니다.'))
    endSession()
  }

  function handleLogin(result: AuthToken) {
    setToken(saveAuthSession(result))
  }

  if (token === null) return <LoginPage onLogin={handleLogin} />

  let path = window.location?.pathname ?? '/'
  const sampleRequested = new URLSearchParams(window.location.search).get('sample') === '1'
  const access = developerAccess?.token === token.accessToken ? developerAccess : null
  const developer = access?.allowed === true
  const sample = developer && sampleRequested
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
    <AppLayout accessToken={token.accessToken} userKey={token.userKey} userId={token.userId} username={token.username} onLogout={logout} currentPath={path} developer={developer}>
      {(path === '/developer' || sampleRequested) && access === null ? <p role="status">개발자 역할을 확인하고 있습니다.</p>
        : path === '/developer' ? developer ? <DeveloperPage /> : <p role="alert">개발자 역할이 필요한 화면입니다.</p>
        : path === '/' ? <HomePage /> : path === '/datasets' ? <DatasetListPage accessToken={token.accessToken} />
        : path === '/models' ? <Suspense fallback={<p>모델 목록을 불러오는 중입니다.</p>}><ModelListPage accessToken={token.accessToken} /></Suspense>
        : path.startsWith('/model-inference/runs/') ? <Suspense fallback={<p>추론 결과를 불러오는 중입니다.</p>}><ModelInferenceResultPage accessToken={token.accessToken} /></Suspense>
        : path === '/model-inference' ? <Suspense fallback={<p>모델 추론을 불러오는 중입니다.</p>}><ModelInferencePage accessToken={token.accessToken} /></Suspense>
        : path.startsWith('/model-training/runs/') ? <Suspense fallback={<p>학습 결과를 불러오는 중입니다.</p>}><ModelTrainingResultPage accessToken={token.accessToken} /></Suspense>
        : path === '/model-training' ? <Suspense fallback={<p>모델 학습을 불러오는 중입니다.</p>}><ModelTrainingPage accessToken={token.accessToken} /></Suspense>
        : path === '/pipelines' ? <Suspense fallback={<p>파이프라인 편집기를 불러오는 중입니다.</p>}><PipelineEditorPage accessToken={token.accessToken} sample={sample} /></Suspense>
        : path === '/stages/image-processing' ? <Suspense fallback={<p>이미지 처리 편집기를 불러오는 중입니다.</p>}><ImageProcessingStageEditorPage accessToken={token.accessToken} sample={sample} /></Suspense>
        : path === '/datasets/new' ? <DatasetCreatePage accessToken={token.accessToken} sample={sample} />
        : path === '/datasets/labels' ? <DatasetLabelPage accessToken={token.accessToken} sample={sample} />
        : path === '/datasets/manage' || path === '/datasets/images' ? <DatasetManagePage accessToken={token.accessToken} /> : (
        <section>
          <h1>페이지를 찾을 수 없습니다</h1>
          <a href="/">시작 화면으로 이동</a>
        </section>
      )}
    </AppLayout>
  )
}
