/** Human label for an API scope such as `sessions:read`, used by the consent screen (token creation lays out its own scope checkboxes). */
export function scopeLabel(scope: string): string {
  const [resource = scope, action] = scope.split(':')
  const name = resource.charAt(0).toUpperCase() + resource.slice(1)
  return action === undefined ? name : `${name}: ${action}`
}

export function isWriteScope(scope: string): boolean {
  return scope.endsWith(':write')
}

export type TokenScopeRow = {
  label: string
  read: string | null
  write: string | null
  /** The write column is called Log for the symptom diary. */
  writeName: 'Write' | 'Log'
}

const resourceRow = (label: string): TokenScopeRow => ({ label, read: `${label.toLowerCase()}:read`, write: `${label.toLowerCase()}:write`, writeName: 'Write' })

/** The Create token form's grid, top to bottom: a null cell is a dash the user cannot tick. */
export const TOKEN_SCOPE_ROWS: readonly TokenScopeRow[] = [
  ...['Exercises', 'Sessions', 'Routines', 'Measurements'].map(resourceRow),
  { label: 'Analytics', read: 'analytics:read', write: null, writeName: 'Write' },
  { label: 'Places', read: 'places:read', write: null, writeName: 'Write' },
  { label: 'Symptom diary', read: 'symptoms:read', write: 'symptoms:write', writeName: 'Log' },
]

export const SYMPTOM_SCOPE_WARNING = 'These send your health records to whatever assistant this token is given to.'

/** The warning shows while either symptom scope is ticked, and not otherwise. */
export function symptomScopeWarning(scopes: readonly string[]): string | null {
  return scopes.includes('symptoms:read') || scopes.includes('symptoms:write') ? SYMPTOM_SCOPE_WARNING : null
}
