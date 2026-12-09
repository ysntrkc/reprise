import { McpServer } from '@modelcontextprotocol/server'
import type { RepriseClient } from './client/RepriseClient.js'
import { registerAnalyticsTools } from './tools/analytics.js'
import { registerExerciseTools } from './tools/exercises.js'
import { registerMeasurementTools } from './tools/measurements.js'
import { registerDeleteRoutine, registerUpdateRoutine } from './tools/editRoutines.js'
import { registerEditSessionSets } from './tools/editSets.js'
import { registerRoutineTools } from './tools/routines.js'
import { registerDeleteWorkoutSession, registerUpdateWorkoutSession } from './tools/editSessions.js'
import { registerSessionTools } from './tools/sessions.js'
import { registerLogBodyMeasurement } from './tools/writeMeasurements.js'
import { registerCreateRoutine, registerCreateRoutineFromSession } from './tools/writeRoutines.js'
import { registerCompleteWorkoutSession, registerCreateSessionFromRoutine, registerCreateWorkoutSession } from './tools/writeSessions.js'
import { registerListSymptoms } from './tools/symptoms.js'
import { registerLogSymptom } from './tools/logSymptom.js'
import { registerCreateCustomExercise } from './tools/createExercise.js'
import { registerDeleteCustomExercise, registerUpdateCustomExercise } from './tools/editExercise.js'
import { registerPrompts } from './prompts.js'

/**
 * Registers a tool family only when the token holds its scope. Session writes need `sessions:write`;
 * completing, updating, deleting and editing the sets of a session (edit_session_sets) read it first, so they need `sessions:read` too. `routines:write` registers create_routine and create_routine_from_session; update_routine and delete_routine also need `routines:read` (update reads at confirm, because PUT needs the whole list). `symptoms:read` registers list_symptoms; `symptoms:write` registers log_symptom, whose `exerciseName` needs `exercises:read`; a symptom scope only ever arrives on a personal token, since OAuth never grants one. `exercises:write` registers create_custom_exercise, whose duplicate warning needs `exercises:read`; update_custom_exercise and delete_custom_exercise also need `exercises:read` (their previews read).
 * Prompts: plan_next_session needs routines:read and sessions:read; log_from_notes needs sessions:write.
 */
export function buildServer(client: RepriseClient, scopes: ReadonlySet<string>): McpServer {
  const server = new McpServer({ name: 'reprise', version: '0.1.0' })
  if (scopes.has('exercises:read')) registerExerciseTools(server, client)
  if (scopes.has('exercises:write')) registerCreateCustomExercise(server, client, scopes.has('exercises:read'))
  if (scopes.has('exercises:write') && scopes.has('exercises:read')) {
    registerUpdateCustomExercise(server, client)
    registerDeleteCustomExercise(server, client)
  }
  if (scopes.has('sessions:read')) registerSessionTools(server, client, scopes.has('places:read'))
  if (scopes.has('routines:read')) registerRoutineTools(server, client)
  if (scopes.has('measurements:read')) registerMeasurementTools(server, client)
  if (scopes.has('analytics:read')) registerAnalyticsTools(server, client, scopes.has('exercises:read'))
  if (scopes.has('symptoms:read')) registerListSymptoms(server, client)
  if (scopes.has('sessions:write')) {
    registerCreateWorkoutSession(server, client, scopes)
    registerCreateSessionFromRoutine(server, client, scopes.has('places:read'))
    if (scopes.has('sessions:read')) {
      registerCompleteWorkoutSession(server, client)
      registerUpdateWorkoutSession(server, client, scopes.has('places:read'))
      registerDeleteWorkoutSession(server, client)
      registerEditSessionSets(server, client)
    }
  }
  if (scopes.has('routines:write')) {
    registerCreateRoutine(server, client, scopes)
    registerCreateRoutineFromSession(server, client)
    if (scopes.has('routines:read')) {
      registerUpdateRoutine(server, client, scopes)
      registerDeleteRoutine(server, client)
    }
  }
  if (scopes.has('measurements:write')) registerLogBodyMeasurement(server, client)
  if (scopes.has('symptoms:write')) registerLogSymptom(server, client, scopes.has('exercises:read'))
  registerPrompts(server, scopes)
  return server
}
