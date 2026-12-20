import { Link } from 'react-router'
import { ConnectedAppsSection } from './ConnectedAppsSection'
import { ConnectGuide } from './ConnectGuide'
import { PersonalTokensSection } from './PersonalTokensSection'

export function AssistantsPage() {
  return (
    <div className="space-y-10">
      <header className="space-y-2">
        <Link className="inline-flex min-h-11 items-center text-[0.875rem] lg:min-h-9" to="/settings">
          Ayarlar
        </Link>
        <h1>Asistanlar</h1>
      </header>

      <ConnectGuide />
      <ConnectedAppsSection />
      <PersonalTokensSection />
    </div>
  )
}
