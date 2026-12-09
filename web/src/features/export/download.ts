/**
 * This is a server-only path: it touches neither Dexie nor the outbox. It is the third caller
 * allowed to bypass them, after authentication and `features/exercise/writes.ts`; export reads the
 * server's history rather than creating another local copy of it.
 */
import type { ApiClient, DownloadResponse } from '../../api/client'
import { requireOnline } from '../../api/offline'

/** One sentence for both panels: a user who tried either is told the same true thing. */
export const NEEDS_CONNECTION = 'Exporting and importing need a connection'

export const EXPORT_RESOURCES = ['sessions', 'measurements', 'symptoms'] as const
export const EXPORT_FORMATS = ['CSV', 'JSON', 'PDF'] as const
export const EXPORT_PROFILES = ['SUMMARY', 'FULL'] as const

export type ExportResource = (typeof EXPORT_RESOURCES)[number]
export type ExportFormat = (typeof EXPORT_FORMATS)[number]

/** Measurements have no PDF report; the server answers 400 to one, so it is never offered. */
export function availableExportFormats(resource: ExportResource): readonly ExportFormat[] {
  switch (resource) {
    case 'sessions':
    case 'symptoms':
      return EXPORT_FORMATS
    case 'measurements':
      return ['CSV', 'JSON']
  }
}
export type ExportProfile = (typeof EXPORT_PROFILES)[number]
export type SessionTemplateFormat = 'CSV' | 'JSON'

export type ExportOptions = {
  resource: ExportResource
  format: ExportFormat
  profile: ExportProfile
  from: string
  to: string
}

export function buildExportPath(options: ExportOptions): string {
  const params = new URLSearchParams({ format: options.format })
  if (options.resource === 'sessions' && options.format !== 'PDF') {
    params.set('profile', options.profile)
  }
  if (options.from !== '') params.set('from', options.from)
  if (options.to !== '') params.set('to', options.to)
  return `/export/${options.resource}?${params.toString()}`
}

export async function requestExport(
  api: ApiClient,
  options: ExportOptions,
): Promise<DownloadResponse> {
  requireOnline(NEEDS_CONNECTION)
  return api.download(buildExportPath(options))
}

export async function requestSessionTemplate(
  api: ApiClient,
  format: SessionTemplateFormat,
): Promise<DownloadResponse> {
  requireOnline(NEEDS_CONNECTION)
  return api.download(`/export/sessions/template?format=${format.toLowerCase()}`)
}

/**
 * The object URL is revoked on a later task, never in the same one as the click.
 *
 * Revoking it invalidates the URL for any fetch that has not already started, and the fetch the
 * click starts is the download itself -- so a revoke in this task can race it and leave the user
 * with nothing. The gym phone is iOS Safari, where that race is not theoretical. Anchor removal
 * stays synchronous: the node has done its work by then, and leaving it would leak on every
 * download.
 */
export function saveBlob(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  document.body.append(anchor)
  try {
    anchor.click()
  } finally {
    anchor.remove()
    setTimeout(() => URL.revokeObjectURL(url), 0)
  }
}

export function fallbackFilename(resource: ExportResource, format: ExportFormat): string {
  return `reprise-${resource}.${format.toLowerCase()}`
}
