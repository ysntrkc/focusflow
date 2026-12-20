import { ConnectedAppsSection } from './ConnectedAppsSection'
import { ConnectGuide } from './ConnectGuide'
import { PersonalTokensSection } from './PersonalTokensSection'
import { t } from '../i18n'

export function AssistantsPage() {
  return (
    <div className="space-y-10">
      <h2>{t('assistants.title')}</h2>

      <ConnectGuide />
      <ConnectedAppsSection />
      <PersonalTokensSection />
    </div>
  )
}
