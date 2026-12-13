import type { ToolAnnotations } from '@modelcontextprotocol/server'

/**
 * The four behaviour hints every tool declares, so a host can tell reads from writes before calling.
 * Every tool talks only to the Reprise API, a closed domain, so none is open-world.
 */
export const READ_TOOL: ToolAnnotations = { readOnlyHint: true, destructiveHint: false, idempotentHint: true, openWorldHint: false }

/** A create adds a record; called again without the preview's id it would add another. */
export const CREATE_TOOL: ToolAnnotations = { readOnlyHint: false, destructiveHint: false, idempotentHint: false, openWorldHint: false }

/**
 * An update, completion, set edit or delete changes or removes an existing record. Its confirm sends
 * expectedVersion as If-Match, so a repeat of the same call is refused as stale and changes nothing.
 */
export const CHANGE_TOOL: ToolAnnotations = { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false }
