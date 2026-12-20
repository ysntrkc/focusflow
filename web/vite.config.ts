import { defineConfig, type ViteUserConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { fileURLToPath, URL } from 'node:url'
import type { Plugin } from 'vite'

function stripPwaManifestForNative(env: NodeJS.ProcessEnv): Plugin {
  return {
    name: 'focusflow-native-html',
    transformIndexHtml(html) {
      if (env.VITE_NATIVE !== 'tauri') return html
      return html.replace(/\s*<link rel="manifest" href="\/manifest\.webmanifest" \/>/, '')
    },
  }
}

export function createViteConfig(env: NodeJS.ProcessEnv = process.env): ViteUserConfig {
  const isNativeTauri = env.VITE_NATIVE === 'tauri'

  return {
    plugins: [react(), tailwindcss(), stripPwaManifestForNative(env)],
    resolve: {
      alias: { '@': fileURLToPath(new URL('./src', import.meta.url)) },
    },
    ...(isNativeTauri
      ? {
          build: {
            rollupOptions: {
              input: {
                main: fileURLToPath(new URL('./index.html', import.meta.url)),
                mini: fileURLToPath(new URL('./mini.html', import.meta.url)),
              },
            },
          },
        }
      : {}),
    server: {
      proxy: { '/api': 'http://localhost:8080' },
    },
    test: {
      globals: true,
      environment: 'jsdom',
      setupFiles: ['./vitest.setup.ts'],
    },
  }
}

export default defineConfig(createViteConfig())
