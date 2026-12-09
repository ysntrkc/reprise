import SettingsInnerPage from '../../components/settings/SettingsInnerPage'
import ConnectGuide from './ConnectGuide'
import ConnectedAssistants from './ConnectedAssistants'

export default function AssistantsPage() {
  return (
    <SettingsInnerPage title="AI assistants">
      <ConnectedAssistants />
      <ConnectGuide />
    </SettingsInnerPage>
  )
}
