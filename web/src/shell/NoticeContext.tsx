import { createContext, useCallback, useContext, useState, type ReactNode } from 'react'

interface NoticeContextValue {
  notice: string | null
  showNotice: (message: string) => void
  clearNotice: () => void
}

const NoticeContext = createContext<NoticeContextValue | null>(null)

export function NoticeProvider({ children }: { children: ReactNode }) {
  const [notice, setNotice] = useState<string | null>(null)

  const showNotice = useCallback((message: string) => {
    setNotice(message)
  }, [])

  const clearNotice = useCallback(() => {
    setNotice(null)
  }, [])

  return (
    <NoticeContext.Provider value={{ notice, showNotice, clearNotice }}>
      {children}
    </NoticeContext.Provider>
  )
}

export function useNotice() {
  const ctx = useContext(NoticeContext)
  if (!ctx) throw new Error('useNotice, NoticeProvider içinde kullanılmalıdır.')
  return ctx
}
