import type { Theme } from './api/auth'

export const loginThemeKey = 'image-ai-platform.theme'

export function applyTheme(theme: Theme) {
  document.documentElement.dataset.theme = theme.toLowerCase()
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', theme === 'LIGHT' ? '#f5f7fb' : '#10131a')
}
