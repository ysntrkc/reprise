import { useState } from 'react'
import SettingsInnerPage from '../components/settings/SettingsInnerPage'
import ExportPanel from '../features/export/ExportPanel'
import ImportPreview from '../features/export/ImportPreview'

export default function SettingsExportPage() {
  const [importReady, setImportReady] = useState(false)
  return (
    <SettingsInnerPage title="Export and import">
      <ExportPanel primary={!importReady} />
      <ImportPreview onReadyChange={setImportReady} />
    </SettingsInnerPage>
  )
}
