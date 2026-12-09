import { describe, expect, it } from 'vitest'
import { ApiError, toolError } from './errors.js'

const TOKEN = 'rpr_live_secret'

function http(status: number, extra: Partial<ConstructorParameters<typeof ApiError>[0]> = {}) {
  return new ApiError({ kind: 'http', status, ...extra })
}

function text(error: unknown, scope?: string): string {
  const result = toolError(error, scope)
  expect(result.isError).toBe(true)
  expect(result.content).toHaveLength(1)
  const [first] = result.content
  expect(first?.type).toBe('text')
  expect(result).not.toHaveProperty('structuredContent')
  return first?.type === 'text' ? first.text : ''
}

describe('toolError', () => {
  it('should_name_field_and_reason_when_400_has_field_errors', () => {
    // Given
    const err = http(400, { code: 'VALIDATION_FAILED', fieldErrors: [{ field: 'limit', message: 'must be at most 200' }] })
    // When
    const t = text(err)
    // Then
    expect(t).toContain('limit')
    expect(t).toContain('must be at most 200')
  })

  it('should_fall_back_to_detail_when_400_has_no_field_errors', () => {
    // Given
    const err = http(400, { detail: 'Malformed cursor' })
    // When / Then
    expect(text(err)).toContain('Malformed cursor')
  })

  it('should_still_answer_when_400_has_nothing', () => {
    // Given / When / Then
    expect(text(http(400))).toMatch(/rejected/i)
  })

  it('should_say_token_invalid_and_point_to_settings_when_401', () => {
    // Given / When
    const t = text(http(401))
    // Then
    expect(t).toMatch(/invalid, revoked or expired/)
    expect(t).toContain('Settings')
  })

  it('should_name_required_scope_when_403_insufficient_scope', () => {
    // Given / When
    const t = text(http(403, { code: 'INSUFFICIENT_SCOPE' }), 'read:exercises')
    // Then
    expect(t).toContain('read:exercises')
    expect(t).toMatch(/scope/)
  })

  it('should_not_invent_scope_when_403_insufficient_scope_without_scope_argument', () => {
    // Given / When
    const t = text(http(403, { code: 'INSUFFICIENT_SCOPE' }))
    // Then
    expect(t).toMatch(/scope/)
    expect(t).not.toContain('undefined')
  })

  it('should_say_not_a_token_problem_when_403_feature_disabled', () => {
    // Given / When
    const t = text(http(403, { code: 'FEATURE_DISABLED' }), 'read:exercises')
    // Then
    expect(t).toMatch(/disabled/i)
    expect(t).toMatch(/not a token problem/i)
    expect(t).not.toContain('read:exercises')
  })

  it('should_name_the_operator_switch_when_403_feature_disabled', () => {
    // Given / When
    const t = text(http(403, { code: 'FEATURE_DISABLED', method: 'POST' }))
    // Then
    expect(t).toContain('app.features.mcp-write-tools')
    expect(t).toMatch(/operator/i)
  })

  it('should_say_not_found_or_not_visible_when_404', () => {
    expect(text(http(404))).toMatch(/not found, or not visible/i)
  })

  it.each([
    [7, /7 seconds/],
    [1, /1 second\b/],
    [0, /now|0 seconds/],
  ])('should_state_retry_interval_when_429_after_%i_seconds', (secs, pattern) => {
    // Given / When
    const t = text(http(429, { retryAfterSeconds: secs }))
    // Then
    expect(t).toMatch(/rate limited/i)
    expect(t).toMatch(pattern)
  })

  it('should_omit_interval_when_429_without_retry_after', () => {
    expect(text(http(429))).toMatch(/rate limited/i)
  })

  it.each([500, 502, 503])('should_report_server_error_when_%i', (status) => {
    expect(text(http(status))).toMatch(/server error/i)
  })

  it('should_mention_refused_redirect_and_base_url_when_redirect', () => {
    // Given / When
    const t = text(new ApiError({ kind: 'redirect', status: 302 }))
    // Then
    expect(t).toMatch(/redirect/)
    expect(t).toMatch(/refused/)
    expect(t).toContain('MCP_API_BASE_URL')
  })

  it('should_suggest_connectivity_and_never_blame_token_when_network_failure', () => {
    // Given / When
    const t = text(new ApiError({ kind: 'network' }))
    // Then
    expect(t).toMatch(/may not have reached/)
    expect(t).toContain('MCP_API_BASE_URL')
    expect(t).not.toMatch(/token|401|revoked|expired/i)
  })

  it('should_report_unexpected_response_when_malformed', () => {
    expect(text(new ApiError({ kind: 'malformed', status: 200 }))).toMatch(/unexpected response/i)
  })

  it('should_return_generic_text_when_error_is_not_an_api_error', () => {
    // Given
    const t = text(new Error(`boom ${TOKEN}`))
    // Then
    expect(t).not.toContain(TOKEN)
    expect(t).toMatch(/unexpected/i)
  })

  it('should_handle_unmapped_status_when_418', () => {
    expect(text(http(418))).toContain('418')
  })

  it('should_never_include_raw_json_or_token_when_problem_is_rich', () => {
    // Given
    const err = http(400, {
      code: 'VALIDATION_FAILED',
      detail: 'bad',
      fieldErrors: [{ field: 'q', message: 'too long' }],
    })
    // When
    const t = text(err)
    // Then
    expect(t).not.toMatch(/[{}[\]]/)
    expect(t).not.toContain(TOKEN)
  })

  it('should_truncate_long_server_text_when_detail_is_huge', () => {
    // Given
    const t = text(http(400, { detail: 'x'.repeat(5000) }))
    // Then
    expect(t.length).toBeLessThan(500)
  })

  it('should_keep_retried_once_wording_when_get_5xx', () => {
    // Given / When
    const t = text(http(503, { method: 'GET' }))
    // Then
    expect(t).toContain('It was retried once')
  })

  it('should_warn_write_may_be_saved_and_not_claim_retry_when_post_5xx', () => {
    // Given / When
    const t = text(http(502, { method: 'POST' }))
    // Then
    expect(t).toBe('The Reprise API had a server error (502). The write may or may not have been saved — check before retrying.')
    expect(t).not.toMatch(/retried once/)
  })

  it('should_warn_write_may_be_saved_when_post_network_failure', () => {
    // Given / When
    const t = text(new ApiError({ kind: 'network', method: 'POST' }))
    // Then
    expect(t).toBe(
      'The request may not have reached the Reprise API, so the write may or may not have been saved — check before retrying. Check your network connection and MCP_API_BASE_URL.',
    )
    expect(t).not.toMatch(/token|401|revoked|expired/i)
  })

  it.each(['PUT', 'PATCH', 'DELETE'] as const)('should_warnWriteMayBeSaved_when_%s5xx', (method) => {
    // Given / When
    const t = text(http(502, { method }))
    // Then
    expect(t).toBe('The Reprise API had a server error (502). The write may or may not have been saved — check before retrying.')
  })

  it.each(['PUT', 'PATCH', 'DELETE'] as const)('should_warnWriteMayBeSaved_when_%sNetworkFailure', (method) => {
    // Given / When
    const t = text(new ApiError({ kind: 'network', method }))
    // Then
    expect(t).toBe(
      'The request may not have reached the Reprise API, so the write may or may not have been saved — check before retrying. Check your network connection and MCP_API_BASE_URL.',
    )
  })

  it('should_warnWriteMayBeSaved_when_put500', () => {
    // Given / When
    const t = text(http(500, { method: 'PUT' }))
    // Then
    expect(t).toBe('The Reprise API had a server error (500). The write may or may not have been saved — check before retrying.')
  })

  it('should_keep_get_network_wording_when_get_network_failure', () => {
    // Given / When
    const t = text(new ApiError({ kind: 'network', method: 'GET' }))
    // Then
    expect(t).toBe('The request may not have reached the Reprise API. Check your network connection and MCP_API_BASE_URL.')
  })

  it('should_default_to_get_when_method_not_given', () => {
    // Given / When / Then
    expect(new ApiError({ kind: 'network' }).method).toBe('GET')
  })

  it('should_advise_checking_and_never_claim_success_when_409_duplicate_resource', () => {
    // Given / When
    const t = text(http(409, { code: 'DUPLICATE_RESOURCE', method: 'POST' }))
    // Then
    expect(t).toBe(
      'A record with this id already exists — the earlier call may have been saved. Check with list_workout_sessions, list_body_measurements, list_routines, list_symptoms or search_exercises if you have them, otherwise in the Reprise app, before retrying.',
    )
    expect(t).not.toMatch(/saved successfully|was saved\b/i)
  })

  it('should_name_the_servers_reason_when_409_duplicate_resource_carries_a_detail', () => {
    // Given a measurement date already taken, not a repeated id
    const t = text(http(409, { code: 'DUPLICATE_RESOURCE', method: 'POST', detail: 'A measurement already exists for that date' }))
    // Then the real cause leads, and the repeat advice stays conditional
    expect(t).toContain('A measurement already exists for that date')
    expect(t).toContain('If this repeats an earlier call, that call may have been saved')
    expect(t).toContain('list_routines, list_symptoms or search_exercises if you have them, otherwise in the Reprise app')
    expect(t).not.toMatch(/saved successfully|was saved\b/i)
  })

  it('should_say_nothing_was_written_when_409_version_conflict', () => {
    // Given / When
    const t = text(http(409, { code: 'VERSION_CONFLICT', method: 'POST' }))
    // Then
    expect(t).toBe('The record changed since it was read; nothing was written.')
  })

  it('should_show_clipped_detail_when_409_is_another_conflict', () => {
    // Given / When
    const t = text(http(409, { code: 'SOMETHING_ELSE', detail: 'y'.repeat(5000), method: 'POST' }))
    // Then
    expect(t).toMatch(/^The request conflicts with the current data/)
    expect(t).toContain('yyy')
    expect(t.length).toBeLessThan(400)
  })

  it('should_still_answer_when_409_has_no_detail', () => {
    // Given / When / Then
    expect(text(http(409))).toMatch(/^The request conflicts with the current data/)
  })

  it('should_show_clipped_detail_when_422', () => {
    // Given / When
    const t = text(http(422, { code: 'BUSINESS_RULE_VIOLATION', detail: 'A completed session needs completedAt', method: 'POST' }))
    // Then
    expect(t).toContain('The Reprise API refused this')
    expect(t).toContain('A completed session needs completedAt')
    expect(text(http(422, { detail: 'z'.repeat(5000) })).length).toBeLessThan(400)
  })

  it('should_still_answer_when_422_has_no_detail', () => {
    // Given / When / Then
    expect(text(http(422))).toMatch(/^The Reprise API refused this/)
  })
})
