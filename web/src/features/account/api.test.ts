import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ApiClient } from '../../api/client'
import { OfflineError } from '../../api/offline'
import {
  CANCEL_DELETION_NEEDS_CONNECTION,
  cancelDeletion,
  DELETION_NEEDS_CONNECTION,
  fetchDeletionProfile,
  requestDeletion,
} from './api'

function setOnline(value: boolean) {
  Object.defineProperty(window.navigator, 'onLine', { value, configurable: true })
}

function clientWith(response: unknown = {}): ApiClient & {
  request: ReturnType<typeof vi.fn>
  download: ReturnType<typeof vi.fn>
} {
  return {
    request: vi.fn().mockResolvedValue(response),
    download: vi.fn().mockRejectedValue(new Error('not used')),
  } as never
}

beforeEach(() => {
  setOnline(true)
})

afterEach(() => {
  setOnline(true)
  vi.restoreAllMocks()
})

describe('account api', () => {
  describe('fetchDeletionProfile', () => {
    it('should_fetchDeletionProfile_when_scheduledDatePresent', async () => {
      // given
      const scheduled = '2026-10-27T10:00:00Z'
      const client = clientWith({ deletionScheduledFor: scheduled })

      // when
      const result = await fetchDeletionProfile(client)

      // then
      expect(client.request.mock.calls).toEqual([['/users/me']])
      expect(result).toEqual({ deletionScheduledFor: scheduled })
    })

    it('should_returnNullScheduledDate_when_serverDateIsNull', async () => {
      // given
      const client = clientWith({ deletionScheduledFor: null })

      // when
      const result = await fetchDeletionProfile(client)

      // then
      expect(client.request.mock.calls).toEqual([['/users/me']])
      expect(result).toEqual({ deletionScheduledFor: null })
    })

    it('should_returnNullScheduledDate_when_serverDateIsUndefined', async () => {
      // given
      const client = clientWith({})

      // when
      const result = await fetchDeletionProfile(client)

      // then
      expect(client.request.mock.calls).toEqual([['/users/me']])
      expect(result).toEqual({ deletionScheduledFor: null })
    })
  })

  describe('requestDeletion', () => {
    it('should_sendDeletionRequestWithPassword_when_online', async () => {
      // given
      const scheduled = '2026-10-27T10:00:00Z'
      const client = clientWith({ deletionScheduledFor: scheduled })
      const expectedBody = JSON.stringify({ currentPassword: 'current-pass' })

      // when
      const result = await requestDeletion(client, 'current-pass')

      // then
      const expectedCall = ['/account/deletion', { method: 'POST', body: expectedBody }]
      expect(client.request.mock.calls).toEqual([expectedCall])
      expect(result).toEqual({ deletionScheduledFor: scheduled })
    })

    it('should_throwOfflineErrorAndNotCallApi_when_requestingDeletionOffline', async () => {
      // given
      setOnline(false)
      const client = clientWith()

      // when / then
      await expect(requestDeletion(client, 'current-pass')).rejects.toThrow(OfflineError)
      await expect(requestDeletion(client, 'current-pass')).rejects.toThrow(
        DELETION_NEEDS_CONNECTION,
      )
      expect(client.request.mock.calls).toEqual([])
    })
  })

  describe('cancelDeletion', () => {
    it('should_sendCancelDeletion_when_online', async () => {
      // given
      const client = clientWith()

      // when
      await cancelDeletion(client)

      // then
      expect(client.request.mock.calls).toEqual([['/account/deletion', { method: 'DELETE' }]])
    })

    it('should_throwOfflineErrorAndNotCallApi_when_cancellingDeletionOffline', async () => {
      // given
      setOnline(false)
      const client = clientWith()

      // when / then
      await expect(cancelDeletion(client)).rejects.toThrow(OfflineError)
      await expect(cancelDeletion(client)).rejects.toThrow(
        CANCEL_DELETION_NEEDS_CONNECTION,
      )
      expect(client.request.mock.calls).toEqual([])
    })
  })
})
