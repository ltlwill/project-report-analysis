const TOKEN_KEY = 'wh_token'
const USER_KEY = 'wh_user'

export interface StoredUser {
  empNo: string
  name: string
}

export function getToken(): string {
  return localStorage.getItem(TOKEN_KEY) ?? ''
}

export function setAuth(token: string, user: StoredUser) {
  localStorage.setItem(TOKEN_KEY, token)
  localStorage.setItem(USER_KEY, JSON.stringify(user))
}

export function clearAuth() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}

export function getStoredUser(): StoredUser | null {
  const raw = localStorage.getItem(USER_KEY)
  if (!raw) return null
  try {
    const parsed = JSON.parse(raw) as Partial<StoredUser>
    if (typeof parsed.empNo === 'string' && typeof parsed.name === 'string') {
      return { empNo: parsed.empNo, name: parsed.name }
    }
    return null
  } catch {
    return null
  }
}
