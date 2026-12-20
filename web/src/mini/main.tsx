import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import '../index.css'
import { initTheme } from '../theme/theme'
import { MiniTimer } from './MiniTimer'

initTheme({ pollMs: 2000 })

const root = document.getElementById('root')
if (!root) throw new Error('Mini zamanlayıcı kök öğesi bulunamadı.')

createRoot(root).render(
  <StrictMode>
    <MiniTimer />
  </StrictMode>,
)
