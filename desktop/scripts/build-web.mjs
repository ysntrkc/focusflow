import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import path from 'node:path'

const desktopDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const webDir = path.resolve(desktopDir, '..', 'web')

const env = {
  ...process.env,
  VITE_NATIVE: 'tauri',
  VITE_API_ORIGIN: process.env.VITE_API_ORIGIN || 'https://focusflow.ysntrkc.dev',
}

const result = spawnSync('npm', ['run', 'build'], {
  cwd: webDir,
  stdio: 'inherit',
  shell: process.platform === 'win32',
  env,
})

if (result.error) {
  console.error(result.error)
  process.exit(1)
}
process.exit(result.status ?? 0)
