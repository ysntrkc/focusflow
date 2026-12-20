import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, test, vi } from 'vitest'

const SW_PATH = resolve(process.cwd(), 'public/sw.js')
const SW_SOURCE = readFileSync(SW_PATH, 'utf8')
const ORIGIN = 'https://focusflow.ysntrkc.dev'

class MemoryCache {
  private readonly entries = new Map<string, Response>()

  private normalize(input: RequestInfo | URL): string {
    const raw = typeof input === 'string'
      ? input
      : input instanceof URL
        ? input.href
        : input.url
    return new URL(raw, ORIGIN).href
  }

  async add(request: RequestInfo | URL): Promise<void> {
    const response = await this.fetchFn(request)
    if (!response.ok) {
      throw new TypeError(`Request failed: ${response.status}`)
    }
    await this.put(request, response)
  }

  match(request: RequestInfo | URL): Promise<Response | undefined> {
    const hit = this.entries.get(this.normalize(request))
    return Promise.resolve(hit ? hit.clone() : undefined)
  }

  put(request: RequestInfo | URL, response: Response): Promise<void> {
    this.entries.set(this.normalize(request), response.clone())
    return Promise.resolve()
  }

  delete(request: RequestInfo | URL): Promise<boolean> {
    return Promise.resolve(this.entries.delete(this.normalize(request)))
  }

  keys(): Promise<Request[]> {
    return Promise.resolve(Array.from(this.entries.keys()).map((url) => new Request(url)))
  }

  constructor(private readonly fetchFn: (input: RequestInfo | URL) => Promise<Response>) {}
}

function createSwHarness(fetchImpl: (input: RequestInfo | URL) => Promise<Response>) {
  const store = new Map<string, MemoryCache>()
  const listeners = new Map<string, (event: unknown) => void>()

  const cachesMock = {
    open(name: string): Promise<MemoryCache> {
      let cache = store.get(name)
      if (!cache) {
        cache = new MemoryCache(fetchImpl)
        store.set(name, cache)
      }
      return Promise.resolve(cache)
    },
    keys(): Promise<string[]> {
      return Promise.resolve(Array.from(store.keys()))
    },
    delete(name: string): Promise<boolean> {
      return Promise.resolve(store.delete(name))
    },
  }

  const skipWaiting = vi.fn(() => Promise.resolve())
  const claim = vi.fn(() => Promise.resolve())

  const swSelf = {
    location: new URL(`${ORIGIN}/sw.js`),
    addEventListener(type: string, handler: (event: unknown) => void) {
      listeners.set(type, handler)
    },
    skipWaiting,
    clients: { claim },
  }

  // eslint-disable-next-line @typescript-eslint/no-implied-eval
  const run = new Function('self', 'caches', 'fetch', 'Response', 'Request', 'URL', SW_SOURCE) as (
    selfObj: typeof swSelf,
    cachesObj: typeof cachesMock,
    fetchObj: typeof fetchImpl,
    ResponseCtor: typeof Response,
    RequestCtor: typeof Request,
    URLCtor: typeof URL,
  ) => void
  run(swSelf, cachesMock, fetchImpl, Response, Request, URL)

  async function dispatchLifecycle(type: 'install' | 'activate') {
    const handler = listeners.get(type)
    if (!handler) throw new Error(`Missing ${type} listener`)
    const waited: Promise<unknown>[] = []
    handler({
      waitUntil(promise: Promise<unknown>) {
        waited.push(promise)
      },
    })
    await Promise.all(waited)
  }

  async function dispatchFetch(request: { url: string; method?: string; mode?: string }) {
    const handler = listeners.get('fetch')
    if (!handler) throw new Error('Missing fetch listener')
    let responsePromise: Promise<Response> | undefined
    const waited: Promise<unknown>[] = []
    handler({
      request: {
        url: new URL(request.url, ORIGIN).href,
        method: request.method ?? 'GET',
        mode: request.mode ?? 'cors',
      },
      respondWith(promise: Promise<Response>) {
        responsePromise = promise
      },
      waitUntil(promise: Promise<unknown>) {
        waited.push(promise)
      },
    })
    const response = responsePromise ? await responsePromise : undefined
    await Promise.all(waited)
    return response
  }

  return { cachesMock, dispatchLifecycle, dispatchFetch, skipWaiting, claim }
}

describe('public/sw.js atomic app-shell precaching (#9)', () => {
  test('precaches /index.html together with all referenced /assets/*.js|css on install and serves them offline', async () => {
    const htmlV1 = `<!doctype html>
      <html>
        <head>
          <script type="module" crossorigin src="/assets/index-v1.js"></script>
          <link rel="stylesheet" crossorigin href="/assets/index-v1.css">
        </head>
        <body><div id="root"></div></body>
      </html>`

    let offline = false
    const fetchMock = vi.fn((input: RequestInfo | URL) => {
      if (offline) {
        return Promise.reject(new TypeError('Failed to fetch'))
      }
      const pathname = new URL(
        typeof input === 'string' ? input : input instanceof URL ? input.href : input.url,
        ORIGIN,
      ).pathname
      if (pathname === '/index.html') {
        return Promise.resolve(new Response(htmlV1, { status: 200 }))
      }
      if (pathname === '/assets/index-v1.js') {
        return Promise.resolve(new Response('console.log("v1")', { status: 200 }))
      }
      if (pathname === '/assets/index-v1.css') {
        return Promise.resolve(new Response('body { color: black }', { status: 200 }))
      }
      return Promise.resolve(new Response('Not found', { status: 404 }))
    })

    const sw = createSwHarness(fetchMock)
    await sw.dispatchLifecycle('install')
    await sw.dispatchLifecycle('activate')

    expect(sw.skipWaiting).toHaveBeenCalledTimes(1)
    expect(sw.claim).toHaveBeenCalledTimes(1)

    // Go completely offline before the user ever loaded /assets/* via fetch.
    offline = true

    const navResponse = await sw.dispatchFetch({ url: '/focus', mode: 'navigate' })
    expect(navResponse?.ok).toBe(true)
    expect(await navResponse?.text()).toContain('/assets/index-v1.js')

    const jsResponse = await sw.dispatchFetch({ url: '/assets/index-v1.js' })
    expect(jsResponse?.ok).toBe(true)
    expect(await jsResponse?.text()).toBe('console.log("v1")')

    const cssResponse = await sw.dispatchFetch({ url: '/assets/index-v1.css' })
    expect(cssResponse?.ok).toBe(true)
    expect(await cssResponse?.text()).toBe('body { color: black }')
  })

  test('drops the previous deploy\'s bundles when a navigation caches a new shell', async () => {
    const shell = (v: string) => `<script type="module" src="/assets/index-${v}.js"></script>`
    let deployed = 'v1'
    const fetchMock = vi.fn((input: RequestInfo | URL) => {
      const pathname = new URL(
        typeof input === 'string' ? input : input instanceof URL ? input.href : input.url,
        ORIGIN,
      ).pathname
      if (pathname === '/index.html' || pathname === '/tasks') {
        return Promise.resolve(new Response(shell(deployed), { status: 200 }))
      }
      if (pathname === `/assets/index-${deployed}.js`) {
        return Promise.resolve(new Response(`// ${deployed}`, { status: 200 }))
      }
      return Promise.resolve(new Response('Not found', { status: 404 }))
    })
    const sw = createSwHarness(fetchMock)
    await sw.dispatchLifecycle('install')
    await sw.dispatchLifecycle('activate')

    deployed = 'v2'
    await sw.dispatchFetch({ url: '/tasks', mode: 'navigate' })

    const cache = await sw.cachesMock.open('focusflow-shell-v1')
    expect(await cache.match('/assets/index-v2.js')).toBeTruthy()
    expect(await cache.match('/assets/index-v1.js')).toBeUndefined()
  })

  test('does not switch cached /index.html when any referenced asset fails to cache on install or navigate, and prunes old assets on activate', async () => {
    const htmlV1 = `<script src="/assets/app-v1.js"></script><link href="/assets/app-v1.css">`
    const htmlV2 = `<script src="/assets/app-v2.js"></script><link href="/assets/app-v2.css">`

    let currentVersion: 'v1' | 'v2-broken' | 'v2-complete' = 'v1'

    const fetchMock = vi.fn((input: RequestInfo | URL) => {
      const pathname = new URL(
        typeof input === 'string' ? input : input instanceof URL ? input.href : input.url,
        ORIGIN,
      ).pathname
      if (pathname === '/index.html' || pathname === '/focus') {
        return Promise.resolve(
          new Response(currentVersion === 'v1' ? htmlV1 : htmlV2, { status: 200 }),
        )
      }
      if (pathname === '/assets/app-v1.js') {
        return Promise.resolve(new Response('v1-js', { status: 200 }))
      }
      if (pathname === '/assets/app-v1.css') {
        return Promise.resolve(new Response('v1-css', { status: 200 }))
      }
      if (pathname === '/assets/app-v2.js') {
        return Promise.resolve(new Response('v2-js', { status: 200 }))
      }
      if (pathname === '/assets/app-v2.css') {
        if (currentVersion === 'v2-broken') {
          return Promise.resolve(new Response('missing', { status: 404 }))
        }
        return Promise.resolve(new Response('v2-css', { status: 200 }))
      }
      return Promise.resolve(new Response('Not found', { status: 404 }))
    })

    const sw = createSwHarness(fetchMock)

    // Install v1 cleanly.
    await sw.dispatchLifecycle('install')
    await sw.dispatchLifecycle('activate')

    // Deploy v2 with a missing CSS bundle: install must reject and keep v1 HTML intact.
    currentVersion = 'v2-broken'
    await expect(sw.dispatchLifecycle('install')).rejects.toThrow()
    const cache = await sw.cachesMock.open('focusflow-shell-v1')
    expect(await (await cache.match('/index.html'))?.text()).toBe(htmlV1)

    // Navigate while v2 CSS is broken: cached /index.html must STILL stay at v1.
    await sw.dispatchFetch({ url: '/focus', mode: 'navigate' })
    expect(await (await cache.match('/index.html'))?.text()).toBe(htmlV1)

    // Once v2 is complete, install caches v2 atomically and activate deletes stale v1 assets.
    currentVersion = 'v2-complete'
    await sw.dispatchLifecycle('install')
    expect(await (await cache.match('/index.html'))?.text()).toBe(htmlV2)
    expect(await cache.match('/assets/app-v2.js')).toBeDefined()
    expect(await cache.match('/assets/app-v2.css')).toBeDefined()

    await sw.dispatchLifecycle('activate')
    expect(await cache.match('/assets/app-v1.js')).toBeUndefined()
    expect(await cache.match('/assets/app-v1.css')).toBeUndefined()
    expect(await cache.match('/assets/app-v2.js')).toBeDefined()
    expect(await cache.match('/assets/app-v2.css')).toBeDefined()
  })

  test.each([
    '/api/v1/oauth/authorize?client_id=https%3A%2F%2Fclaude.ai%2Foauth%2Fmcp-oauth-client-metadata',
    '/api/v1/health',
    '/mcp',
    '/mcp/subpath',
    '/.well-known/oauth-authorization-server',
    '/.well-known/oauth-protected-resource/mcp',
  ])('does not intercept navigations to %s even when offline with a cached app shell', async (path) => {
    const html = '<script type="module" src="/assets/index-v1.js"></script>'
    let offline = false
    const fetchMock = vi.fn((input: RequestInfo | URL) => {
      if (offline) return Promise.reject(new TypeError('Failed to fetch'))
      const pathname = new URL(
        typeof input === 'string' ? input : input instanceof URL ? input.href : input.url,
        ORIGIN,
      ).pathname
      if (pathname === '/index.html') return Promise.resolve(new Response(html, { status: 200 }))
      if (pathname === '/assets/index-v1.js') return Promise.resolve(new Response('// v1', { status: 200 }))
      return Promise.resolve(new Response('Not found', { status: 404 }))
    })

    const sw = createSwHarness(fetchMock)
    await sw.dispatchLifecycle('install')
    await sw.dispatchLifecycle('activate')
    fetchMock.mockClear()

    // Online navigation must pass through without SW calling respondWith or fetch.
    expect(await sw.dispatchFetch({ url: path, mode: 'navigate' })).toBeUndefined()
    expect(fetchMock).not.toHaveBeenCalled()

    // Offline navigation must also pass through untouched (never serve cached /index.html).
    offline = true
    expect(await sw.dispatchFetch({ url: path, mode: 'navigate' })).toBeUndefined()
    expect(fetchMock).not.toHaveBeenCalled()
  })
})
