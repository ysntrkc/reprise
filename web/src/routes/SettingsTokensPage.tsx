import SettingsInnerPage from '../components/settings/SettingsInnerPage'
import ApiTokensSection from '../features/apitoken/ApiTokensSection'

export default function SettingsTokensPage() {
  return (
    <SettingsInnerPage title="API tokens">
      <ApiTokensSection />
    </SettingsInnerPage>
  )
}
