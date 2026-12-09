import { createApiClient } from './client'
import { createTokenStore } from '../db/tokens'
import { db } from '../db/schema'

// `VITE_API_BASE_URL` is not declared in the ambient `ImportMetaEnv`, so Vite's own types leave it
// `any`; the cast is only to satisfy `no-unsafe-assignment` and changes nothing at runtime.
const baseUrl = (import.meta.env.VITE_API_BASE_URL as string | undefined) ?? '/api/v1'

export const api = createApiClient({ baseUrl, tokens: createTokenStore(db) })
