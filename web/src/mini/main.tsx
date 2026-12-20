import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { reloadOnLocaleChange, t } from '../i18n'
import '../index.css'
import { initTheme } from '../theme/theme'
import { MiniTimer } from './MiniTimer'

initTheme({ pollMs: 2000 })

const root = document.getElementById('root')
if (!root) throw new Error('Mini zamanlayıcı kök öğesi bulunamadı.')

reloadOnLocaleChange()
document.title = t('mini.title')

createRoot(root).render(
  <StrictMode>
    <MiniTimer />
  </StrictMode>,
)
