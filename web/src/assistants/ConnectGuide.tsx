import { useRef, type KeyboardEvent, type ReactNode } from 'react'
import { useSearchParams } from 'react-router'
import { getApiOrigin } from '../native'
import { Button } from '../ui/Button'
import { READ_SCOPE_DESCRIPTION } from './scopeCopy'
import { useCopy } from './useCopy'

const TABS = [
  { id: 'claude', label: 'Claude' },
  { id: 'chatgpt', label: 'ChatGPT' },
  { id: 'claude-code', label: 'Claude Code' },
] as const

type TabId = (typeof TABS)[number]['id']

export function getMcpUrl(): string {
  return `${getApiOrigin()}/mcp`
}

function InlineCode({ children }: { children: ReactNode }) {
  return (
    <code className="rounded-[6px] border border-line bg-surface px-1.5 py-0.5 font-mono text-[0.875rem] break-all text-ink">
      {children}
    </code>
  )
}

function GuideSteps({ tab, mcpUrl }: { tab: TabId; mcpUrl: string }) {
  switch (tab) {
    case 'claude':
      return (
        <ol className="list-decimal space-y-2 pl-5">
          <li>
            <strong>claude.ai</strong> üzerinde Ayarlar → Bağlayıcılar bölümünü aç ve{' '}
            <strong>Özel bağlayıcı ekle</strong> seçeneğini seç.
          </li>
          <li>
            Ad olarak <InlineCode>FocusFlow</InlineCode>, adres olarak yukarıdaki URL&apos;yi gir;
            OAuth alanlarını boş bırakıp ekle.
          </li>
          <li>
            <strong>Bağlan</strong>&apos;a bas, FocusFlow hesabına giriş yap ve erişimi onayla.
          </li>
          <li>
            Bağlayıcı Claude Desktop ve mobil uygulamada da otomatik olarak görünür.
          </li>
        </ol>
      )
    case 'chatgpt':
      return (
        <ol className="list-decimal space-y-2 pl-5">
          <li>
            ChatGPT&apos;de Settings → Apps &amp; Connectors → Advanced yolunu izle ve{' '}
            <strong>Developer mode</strong>&apos;u aç (ücretli plan gerekir).
          </li>
          <li>
            Adı <InlineCode>FocusFlow</InlineCode> olan yeni bir bağlayıcı oluştur; yukarıdaki
            URL&apos;yi gir ve kimlik doğrulama olarak <strong>OAuth</strong> seç.
          </li>
          <li>
            <strong>Connect</strong>&apos;e bas ve açılan FocusFlow sayfasında erişimi onayla.
          </li>
          <li>
            Bir sohbette araçlar menüsünden FocusFlow bağlayıcısını etkinleştir.
          </li>
        </ol>
      )
    case 'claude-code':
      return (
        <ol className="list-decimal space-y-2 pl-5">
          <li>
            Terminalde şu komutu çalıştır:{' '}
            <InlineCode>{`claude mcp add --transport http focusflow ${mcpUrl}`}</InlineCode>
          </li>
          <li>
            Claude Code içinde <InlineCode>/mcp</InlineCode> komutunu çalıştır ve tarayıcıda giriş
            yapıp onayla.
          </li>
          <li>
            İstersen tarayıcıdan giriş yapmak yerine aşağıdan kişisel token oluşturup komuta{' '}
            <InlineCode>{'--header "Authorization: Bearer ff_pat_…"'}</InlineCode> ekleyebilirsin.
          </li>
        </ol>
      )
  }
}

export function ConnectGuide() {
  const [params, setParams] = useSearchParams()
  const { copied, copyError, copy } = useCopy()
  const tabRefs = useRef<Array<HTMLButtonElement | null>>([])
  const mcpUrl = getMcpUrl()

  const requested = params.get('tab')
  const activeTab: TabId = TABS.find((item) => item.id === requested)?.id ?? 'claude'

  function selectTab(next: TabId) {
    setParams({ tab: next }, { replace: true })
  }

  function handleTabKeyDown(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    let nextIndex: number | null = null
    if (event.key === 'ArrowRight') nextIndex = (index + 1) % TABS.length
    else if (event.key === 'ArrowLeft') nextIndex = (index - 1 + TABS.length) % TABS.length
    else if (event.key === 'Home') nextIndex = 0
    else if (event.key === 'End') nextIndex = TABS.length - 1

    if (nextIndex === null) return
    event.preventDefault()
    const target = TABS[nextIndex]!
    selectTab(target.id)
    tabRefs.current[nextIndex]?.focus()
  }

  return (
    <section aria-labelledby="connect-guide-title" className="space-y-4 border-b border-line pb-8">
      <h2 id="connect-guide-title">Asistan bağla</h2>

      <div className="space-y-1.5">
        <label htmlFor="mcp-connector-url">Bağlayıcı adresi (URL)</label>
        <div className="flex flex-wrap items-stretch gap-2">
          <input
            id="mcp-connector-url"
            type="text"
            readOnly
            value={mcpUrl}
            onFocus={(event) => event.currentTarget.select()}
            className="mt-0! min-w-0 flex-1 font-mono text-[0.875rem]"
          />
          <Button onClick={() => { void copy(mcpUrl) }}>
            {copied ? 'Kopyalandı' : 'Kopyala'}
          </Button>
        </div>
        {copyError && (
          <p role="status" className="muted">
            Kopyalanamadı. Adresi seçip elle kopyala.
          </p>
        )}
      </div>

      <div role="tablist" aria-label="Asistan seç" className="flex flex-wrap gap-1 border-b border-line">
        {TABS.map((item, index) => {
          const selected = item.id === activeTab
          return (
            <button
              key={item.id}
              ref={(node) => { tabRefs.current[index] = node }}
              type="button"
              role="tab"
              id={`tab-${item.id}`}
              tabIndex={selected ? 0 : -1}
              aria-selected={selected}
              aria-controls="assistant-guide-panel"
              onClick={() => selectTab(item.id)}
              onKeyDown={(event) => handleTabKeyDown(event, index)}
              className={[
                'min-h-11 border-b-2 px-3 py-2 text-[0.875rem] font-semibold lg:min-h-9',
                selected
                  ? 'border-hema text-hema'
                  : 'border-transparent text-ink-soft hover:text-ink',
              ].join(' ')}
            >
              {item.label}
            </button>
          )
        })}
      </div>

      <div
        role="tabpanel"
        id="assistant-guide-panel"
        aria-labelledby={`tab-${activeTab}`}
        tabIndex={0}
        className="space-y-3 text-[0.9375rem] text-ink"
      >
        <GuideSteps tab={activeTab} mcpUrl={mcpUrl} />
        <p className="muted">{READ_SCOPE_DESCRIPTION}</p>
      </div>
    </section>
  )
}
