import { db, type MirroredRow } from '../../db/schema'
import { enqueue } from '../../db/outbox'
import { uuidv7 } from '../../lib/uuidv7'
import {
  symptomEntryInput,
  symptomIssueInput,
  type SymptomEntryInput,
  type SymptomIssueInput,
} from './model'
import { symptomQueuedAt } from './ordering'

function mirror(
  id: string,
  version: number,
  now: string,
  data: Record<string, unknown>,
): MirroredRow {
  return {
    id,
    version,
    updatedAt: now,
    deletedAt: null,
    clientUpdatedAt: now,
    data,
  }
}

async function writeSymptom(
  input: ReturnType<typeof symptomEntryInput.parse>,
  now: string,
): Promise<string> {
  const id = input.id ?? uuidv7()
  const version = input.version ?? 0
  const payload = {
    ...input,
    id,
    version,
    updatedAt: now,
    deletedAt: null,
  }
  await db.transaction('rw', db.symptomEntries, db.outbox, async () => {
    if (input.id != null && !(await db.symptomEntries.get(id))) {
      throw new Error('No local symptom ' + id)
    }
    await db.symptomEntries.put(mirror(id, version, now, payload))
    await enqueue(db, {
      entityType: 'SYMPTOM_ENTRY',
      entityId: id,
      operation: 'UPSERT',
      baseVersion: input.version ?? null,
      clientUpdatedAt: now,
      queuedAt: now,
      payload,
    })
    const queued = await db.outbox.get(['SYMPTOM_ENTRY', id])
    const parentIssue = input.issueId == null
      ? undefined
      : await db.outbox.get(['SYMPTOM_ISSUE', input.issueId])
    const parentSession = input.relatedSessionId == null
      ? undefined
      : await db.outbox.get(['WORKOUT_SESSION', input.relatedSessionId])
    const parents = [parentIssue, parentSession]
    if (queued) {
      await db.outbox.update(['SYMPTOM_ENTRY', id], {
        queuedAt: symptomQueuedAt(queued.queuedAt, parents),
      })
    }
  })
  return id
}

export async function saveSymptom(input: SymptomEntryInput): Promise<string> {
  const validated = symptomEntryInput.parse(input)
  return writeSymptom(validated, new Date().toISOString())
}

export async function saveSymptomWithNewIssue(
  entry: SymptomEntryInput,
  issue: SymptomIssueInput,
): Promise<{ symptomId: string; issueId: string }> {
  const validEntry = symptomEntryInput.parse(entry)
  const validIssue = symptomIssueInput.parse(issue)
  if (validEntry.issueId != null) {
    throw new Error('Entry already names an issue')
  }
  const now = new Date().toISOString()
  return db.transaction('rw', db.symptomEntries, db.symptomIssues, db.outbox, async () => {
    const issueId = await writeIssue(validIssue, now)
    const symptomId = await writeSymptom({ ...validEntry, issueId }, now)
    return { symptomId, issueId }
  })
}

async function writeIssue(
  input: ReturnType<typeof symptomIssueInput.parse>,
  now: string,
): Promise<string> {
  const id = input.id ?? uuidv7()
  const version = input.version ?? 0
  const payload = {
    ...input,
    id,
    version,
    updatedAt: now,
    deletedAt: null,
  }
  await db.transaction('rw', db.symptomIssues, db.outbox, async () => {
    if (input.id != null && !(await db.symptomIssues.get(id))) {
      throw new Error('No local issue ' + id)
    }
    await db.symptomIssues.put(mirror(id, version, now, payload))
    await enqueue(db, {
      entityType: 'SYMPTOM_ISSUE',
      entityId: id,
      operation: 'UPSERT',
      baseVersion: input.version ?? null,
      clientUpdatedAt: now,
      queuedAt: now,
      payload,
    })
  })
  return id
}

export async function saveIssue(input: SymptomIssueInput): Promise<string> {
  const validated = symptomIssueInput.parse(input)
  return writeIssue(validated, new Date().toISOString())
}

export async function setIssueResolved(id: string, resolvedOn: string | null): Promise<void> {
  const row = await db.symptomIssues.get(id)
  if (!row) {
    throw new Error('No local issue ' + id)
  }
  const rawRegion = row.data.bodyRegion
  const bodyRegion =
    typeof rawRegion === 'string' ? (rawRegion as SymptomIssueInput['bodyRegion']) : null
  await saveIssue({
    id,
    version: row.version,
    title: String(row.data.title),
    bodyRegion,
    openedOn: String(row.data.openedOn),
    resolvedOn,
  })
}

export async function deleteSymptom(id: string): Promise<void> {
  const row = await db.symptomEntries.get(id)
  if (!row) {
    return
  }
  const now = new Date().toISOString()
  await db.transaction('rw', db.symptomEntries, db.outbox, async () => {
    await db.symptomEntries.delete(id)
    await enqueue(db, {
      entityType: 'SYMPTOM_ENTRY',
      entityId: id,
      operation: 'DELETE',
      baseVersion: row.version,
      clientUpdatedAt: now,
      queuedAt: now,
    })
  })
}

export async function deleteIssue(id: string): Promise<void> {
  const issue = await db.symptomIssues.get(id)
  if (!issue) {
    return
  }
  const now = new Date().toISOString()
  await db.transaction('rw', db.symptomIssues, db.outbox, async () => {
    await db.symptomIssues.delete(id)
    await enqueue(db, {
      entityType: 'SYMPTOM_ISSUE',
      entityId: id,
      operation: 'DELETE',
      baseVersion: issue.version,
      clientUpdatedAt: now,
      queuedAt: now,
    })
  })
}

export async function removeSymptomLink(
  id: string,
  link: 'session' | 'exercise' | 'issue',
): Promise<void> {
  const row = await db.symptomEntries.get(id)
  if (!row) {
    throw new Error('No local symptom ' + id)
  }
  const field = {
    session: 'relatedSessionId',
    exercise: 'relatedExerciseId',
    issue: 'issueId',
  } as const
  const repaired = { ...row.data, [field[link]]: null }
  const input = symptomEntryInput.parse({
    ...repaired,
    id,
    version: row.version,
  })
  await saveSymptom(input)
}
