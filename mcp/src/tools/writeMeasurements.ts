import type { McpServer } from '@modelcontextprotocol/server'
import type { components } from '../api/types.js'
import type { RepriseClient } from '../client/RepriseClient.js'
import { toolError } from '../client/errors.js'
import { formatMeasurementPreview, formatMeasurementWrite, type SaveBodyMeasurementPayload } from '../format/writes.js'
import { uuidv7 } from '../uuidv7.js'
import { textResult } from './results.js'
import { measurementCreateSchema, type MeasurementCreateArgs } from './writeSchemas.js'
import { CREATE_TOOL } from './annotations.js'

type Schemas = components['schemas']

const SCOPE = 'measurements:write'

const DESCRIPTION =
  'Logs a body measurement (weight, body fat, circumferences). Previews by default: nothing is saved until you call again with ' +
  'dryRun: false and the id from the preview. At least one measured value is required; the server refuses a future date.'

/** The one composer behind preview and write: the exact `POST /body-measurements` body. */
function composePayload(args: MeasurementCreateArgs, id: string): SaveBodyMeasurementPayload {
  return {
    id,
    measuredOn: args.measuredOn,
    weightKg: args.weightKg,
    bodyFatPercent: args.bodyFatPercent,
    waistCm: args.waistCm,
    chestCm: args.chestCm,
    hipCm: args.hipCm,
    armCm: args.armCm,
    thighCm: args.thighCm,
    neckCm: args.neckCm,
    note: args.note,
  }
}

/**
 * Registers `log_body_measurement`. The tool always sends an id (given, or generated at preview)
 * so the preview and the confirmation name the same row and a repeated confirm is a 409 rather
 * than a second measurement. A server refusal, such as a future date, is shown as the failure it is.
 */
export function registerLogBodyMeasurement(server: McpServer, client: RepriseClient, now: () => number = Date.now): void {
  server.registerTool(
    'log_body_measurement',
    { title: 'Log body measurement', annotations: CREATE_TOOL, description: DESCRIPTION, inputSchema: measurementCreateSchema() },
    async (args: MeasurementCreateArgs) => {
      const payload = composePayload(args, args.id ?? uuidv7(now))
      if (args.dryRun) return textResult(formatMeasurementPreview(payload))
      try {
        const response = await client.post<Schemas['BodyMeasurementResponse']>('/body-measurements', payload)
        return textResult(formatMeasurementWrite(response))
      } catch (err) {
        return toolError(err, SCOPE)
      }
    },
  )
}
