import type { AuthToken } from './api/auth'

const storageKey = 'image-ai-platform.auth'

export type AuthSession = AuthToken & { expiresAt: number }

// 화면은 최초 토큰을 계속 전달하고, 실제 요청만 회전된 토큰을 사용합니다.
let active: { initial: string; current: AuthSession; pending?: Promise<AuthSession> } | null = null

function activate(session: AuthSession) {
  active = { initial: session.accessToken, current: session }
  return session
}

export function saveAuthSession(token: AuthToken): AuthSession {
  const session = { ...token, expiresAt: Date.now() + token.expiresIn * 1000 }
  window.sessionStorage.setItem(storageKey, JSON.stringify(session))
  return activate(session)
}

export function clearAuthSession() {
  active = null
  window.sessionStorage.removeItem(storageKey)
}

export function loadAuthSession(): AuthSession | null {
  if (typeof window === 'undefined') return null
  const stored = window.sessionStorage.getItem(storageKey)
  if (stored === null) return null
  try {
    const session = JSON.parse(stored) as AuthSession
    if (session && typeof session.accessToken === 'string' && session.accessToken.length > 0
      && typeof session.userKey === 'string' && session.userKey.length > 0 && session.userKey !== '0'
      && typeof session.userId === 'string' && session.userId.trim().length > 0
      && (session.username === null || typeof session.username === 'string')
      && session.tokenType === 'Bearer' && Number.isFinite(session.expiresIn) && session.expiresIn > 0
      && Number.isFinite(session.expiresAt) && (session.sessionId ? session.refreshExpiresAt : session.expiresAt) > Date.now()) {
      return activate(session)
    }
  } catch {
    // 손상된 저장값은 로그인 상태로 복원하지 않습니다.
  }
  clearAuthSession()
  return null
}

export const sessionExpired = 'auth-session-expired'

async function renew(state: NonNullable<typeof active>) {
  const { sessionId, userKey } = state.current
  const response = await fetch('/api/auth/refresh', { method: 'POST', headers: { 'X-Session-Id': sessionId } })
  if (active !== state) throw new Error('로그인 세션이 변경되었습니다.')
  if (response.status === 401) window.dispatchEvent(new Event(sessionExpired))
  if (!response.ok) throw new Error('로그인을 갱신하지 못했습니다.')
  const token: AuthToken = await response.json()
  if (active !== state || token.sessionId !== sessionId || token.userKey !== userKey) {
    throw new Error('로그인 세션이 변경되었습니다.')
  }
  state.current = { ...token, expiresAt: Date.now() + token.expiresIn * 1000 }
  window.sessionStorage.setItem(storageKey, JSON.stringify(state.current))
  return state.current
}

export async function authFetch(path: string, options: RequestInit & { headers: Record<string, string> }) {
  const state = active
  if (!state?.current.sessionId || options.headers.Authorization !== 'Bearer ' + state.initial) {
    return fetch(path, options)
  }
  const send = (token: AuthSession) => fetch(path, {
    ...options, headers: { ...options.headers, Authorization: 'Bearer ' + token.accessToken },
  })
  const previous = state.current
  if (previous.expiresAt > Date.now() + 1000) {
    const response = await send(previous)
    if (response.status !== 401 || active !== state) return response
  }
  if (state.current === previous) {
    state.pending ??= renew(state).finally(() => { state.pending = undefined })
    await state.pending
  }
  if (active !== state) throw new Error('로그인 세션이 변경되었습니다.')
  return send(state.current)
}

export async function revokeSession() {
  const state = active
  if (!state?.current.sessionId) return
  await state.pending?.catch(() => undefined)
  const response = await fetch('/api/auth/logout', {
    method: 'POST', headers: { 'X-Session-Id': state.current.sessionId }, keepalive: true,
  })
  if (!response.ok) throw new Error('서버 로그아웃 실패')
}
