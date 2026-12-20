import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import '../index.css'
import { MiniTimer } from './MiniTimer'

const root = document.getElementById('root')
if (!root) throw new Error('Mini zamanlayıcı kök öğesi bulunamadı.')

createRoot(root).render(
  <StrictMode>
    <MiniTimer />
  </StrictMode>,
)
