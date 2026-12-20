const CACHE_NAME = 'focusflow-shell-v1'
const APP_SHELL_URL = '/index.html'
const ASSET_URL_PATTERN = /(?:src|href)=["'](\/assets\/[^"'?#]+\.(?:js|css)(?:\?[^"']*)?)["']/gi

function extractAssetUrls(html) {
  const urls = new Set()
  ASSET_URL_PATTERN.lastIndex = 0
  let match
  while ((match = ASSET_URL_PATTERN.exec(html)) !== null) {
    urls.add(match[1])
  }
  return Array.from(urls)
}

async function cacheShellAtomically(cache, htmlResponse) {
  const html = await htmlResponse.clone().text()
  const assetUrls = extractAssetUrls(html)

  const fetchedAssets = await Promise.all(
    assetUrls.map(async (assetUrl) => {
      const cached = await cache.match(assetUrl)
      if (cached) return null
      const assetResponse = await fetch(assetUrl)
      if (!assetResponse.ok) {
        throw new Error(`Failed to precache asset ${assetUrl}: ${assetResponse.status}`)
      }
      return [assetUrl, assetResponse]
    }),
  )

  await Promise.all(
    fetchedAssets
      .filter((entry) => entry !== null)
      .map(([assetUrl, assetResponse]) => cache.put(assetUrl, assetResponse)),
  )

  await cache.put(APP_SHELL_URL, htmlResponse)
  // Each deploy brings new hashed bundles; drop the ones the new shell no longer references.
  await pruneStaleAssets(cache)
}

async function pruneStaleAssets(cache) {
  const cachedShell = await cache.match(APP_SHELL_URL)
  if (!cachedShell) return

  const activeAssets = new Set(
    extractAssetUrls(await cachedShell.clone().text()).map(
      (assetUrl) => new URL(assetUrl, self.location.origin).pathname,
    ),
  )
  const keys = await cache.keys()
  await Promise.all(
    keys
      .filter((request) => {
        const pathname = new URL(request.url).pathname
        return pathname.startsWith('/assets/') && !activeAssets.has(pathname)
      })
      .map((request) => cache.delete(request)),
  )
}

self.addEventListener('install', (event) => {
  event.waitUntil(
    (async () => {
      const response = await fetch(APP_SHELL_URL)
      if (!response.ok) {
        throw new Error(`Failed to fetch app shell: ${response.status}`)
      }
      const cache = await caches.open(CACHE_NAME)
      await cacheShellAtomically(cache, response)
      await self.skipWaiting()
    })(),
  )
})

self.addEventListener('activate', (event) => {
  event.waitUntil(
    (async () => {
      const keys = await caches.keys()
      await Promise.all(
        keys
          .filter((key) => key !== CACHE_NAME)
          .map((key) => caches.delete(key)),
      )
      const cache = await caches.open(CACHE_NAME)
      await pruneStaleAssets(cache)
      await self.clients.claim()
    })(),
  )
})

self.addEventListener('fetch', (event) => {
  const { request } = event
  if (request.method !== 'GET') return

  const url = new URL(request.url)
  if (url.origin !== self.location.origin) return

  // Never intercept API, MCP or OAuth discovery requests.
  if (
    url.pathname.startsWith('/api/')
    || url.pathname === '/mcp'
    || url.pathname.startsWith('/mcp/')
    || url.pathname.startsWith('/.well-known/')
  ) {
    return
  }

  // Cache-first for hashed static assets under /assets/.
  if (url.pathname.startsWith('/assets/')) {
    event.respondWith(
      caches.open(CACHE_NAME).then(async (cache) => {
        const cached = await cache.match(request)
        if (cached) return cached

        const response = await fetch(request)
        if (response.ok) {
          void cache.put(request, response.clone())
        }
        return response
      }),
    )
    return
  }

  // Network-first for page navigations, falling back to cached /index.html offline.
  if (request.mode === 'navigate') {
    event.respondWith(
      caches.open(CACHE_NAME).then(async (cache) => {
        try {
          const response = await fetch(request)
          if (response.ok) {
            event.waitUntil(
              cacheShellAtomically(cache, response.clone()).catch(() => undefined),
            )
          }
          return response
        } catch {
          const fallback = await cache.match(APP_SHELL_URL)
          if (fallback) return fallback
          return Response.error()
        }
      }),
    )
  }
})
