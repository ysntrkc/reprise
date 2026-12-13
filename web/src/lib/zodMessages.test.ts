import { describe, expect, it } from 'vitest'
import { z } from 'zod'
import './zodMessages'

const messageOf = (schema: z.ZodType, input: unknown): string | undefined =>
  schema.safeParse(input).error?.issues[0]?.message

describe('zod 3 wording under zod 4', () => {
  it('should_keepZod3NumberBounds_when_aNumberIsOutOfRange', () => {
    // given: the inclusive and exclusive bounds the forms use
    const inclusive = z.number().min(0).max(10)
    const exclusive = z.number().positive().lt(5)

    // when / then
    expect(messageOf(inclusive, -1)).toBe('Number must be greater than or equal to 0')
    expect(messageOf(inclusive, 11)).toBe('Number must be less than or equal to 10')
    expect(messageOf(exclusive, 0)).toBe('Number must be greater than 0')
    expect(messageOf(exclusive, 5)).toBe('Number must be less than 5')
  })

  it('should_keepZod3LengthBounds_when_aStringOrArrayIsOutOfRange', () => {
    // given
    const text = z.string().min(2).max(3)
    const list = z.array(z.number()).min(1).max(2)

    // when / then
    expect(messageOf(text, 'a')).toBe('String must contain at least 2 character(s)')
    expect(messageOf(text, 'abcd')).toBe('String must contain at most 3 character(s)')
    expect(messageOf(list, [])).toBe('Array must contain at least 1 element(s)')
    expect(messageOf(list, [1, 2, 3])).toBe('Array must contain at most 2 element(s)')
  })

  it('should_keepZod3TypeAndFormatWording_when_aValueIsMissingMalformedOrNotAnInteger', () => {
    // given
    const shape = z.object({ id: z.guid(), code: z.string().regex(/^\d+$/), email: z.string().email(), count: z.number().int() })
    const valid = { id: '0197a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b', code: '1', email: 'a@b.co', count: 1 }

    // when / then
    expect(messageOf(shape, { ...valid, id: undefined })).toBe('Required')
    expect(messageOf(shape, { ...valid, id: 'x' })).toBe('Invalid uuid')
    expect(messageOf(shape, { ...valid, code: 'x' })).toBe('Invalid')
    expect(messageOf(shape, { ...valid, email: 'x' })).toBe('Invalid email')
    expect(messageOf(shape, { ...valid, count: 1.5 })).toBe('Expected integer, received float')
  })

  it('should_keepZod3EnumWording_when_aValueIsNotAnOption', () => {
    // given
    const region = z.enum(['HEAD', 'NECK'])

    // when / then
    expect(messageOf(region, 'X')).toBe("Invalid enum value. Expected 'HEAD' | 'NECK', received 'X'")
    expect(messageOf(z.object({ region }), {})).toBe('Required')
  })

  it('should_keepZod3WrongTypeWording_when_aValueHasTheWrongType', () => {
    // given: a form's Number('') is NaN; a mirrored field can arrive null
    const count = z.number()
    const region = z.enum(['HEAD', 'NECK'])

    // when / then
    expect(messageOf(count, Number.NaN)).toBe('Expected number, received nan')
    expect(messageOf(count, null)).toBe('Expected number, received null')
    expect(messageOf(count, '3')).toBe('Expected number, received string')
    expect(messageOf(z.string(), [])).toBe('Expected string, received array')
    expect(messageOf(region, null)).toBe("Expected 'HEAD' | 'NECK', received null")
  })

  it('should_keepZod3UnrecognizedKeysWording_when_aStrictObjectGetsExtraKeys', () => {
    // given
    const strict = z.strictObject({ a: z.number() })

    // when / then
    expect(messageOf(strict, { a: 1, b: 2, c: 3 })).toBe("Unrecognized key(s) in object: 'b', 'c'")
  })

  it('should_acceptAnyVersionDigit_when_anIdIsAGuid', () => {
    // given: zod 3's uuid() checked only the 8-4-4-4-12 hex shape; zod 4's guid() is that check
    const id = z.guid()

    // when / then
    expect(id.safeParse('0197a1b2-c3d4-0e5f-0a9b-0c1d2e3f4a5b').success).toBe(true)
  })

  it('should_leaveAnExplicitMessageAlone_when_theSchemaSetsOne', () => {
    // given
    const titled = z.string().min(1, 'A title is required')

    // when / then
    expect(messageOf(titled, '')).toBe('A title is required')
  })
})
