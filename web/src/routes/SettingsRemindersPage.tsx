import SettingsInnerPage from '../components/settings/SettingsInnerPage'
import RemindersSection from '../features/reminder/RemindersSection'

export default function SettingsRemindersPage() {
  return (
    <SettingsInnerPage title="Reminders">
      <p className="-mt-3 mb-4 text-[13px] text-ink-dim">A notification on the days you train.</p>
      <RemindersSection />
    </SettingsInnerPage>
  )
}
