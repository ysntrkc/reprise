import { describe, expect, it } from 'vitest'
import { imageUrl, isExerciseImageRequest } from './images'

describe('imageUrl', () => {
  it('should_buildTheMediaPath_when_nameIsAllowed', () => {
    // Given / When / Then
    expect(imageUrl('Barbell_Squat/0.jpg')).toBe('/media/exercises/Barbell_Squat/0.jpg')
    expect(imageUrl('3_4_Sit-Up/1.jpg')).toBe('/media/exercises/3_4_Sit-Up/1.jpg')
  })

  it('should_acceptEachSupportedExtension_when_theSegmentsAreAllowed', () => {
    // Given / When / Then
    for (const extension of ['jpeg', 'png', 'gif']) {
      expect(imageUrl(`A_-12/007.${extension}`)).toBe(`/media/exercises/A_-12/007.${extension}`)
    }
  })

  it('should_refuseEncodedOrUnsafeSegments_when_theyWouldChangeTheName', () => {
    // Given / When / Then
    for (const name of ['A B/0.jpg', 'A%20B/0.jpg', 'A/0.jpg\n', 'A/0.JPG']) {
      expect(imageUrl(name)).toBeNull()
    }
  })

  it('should_returnNull_when_nameIsOutsideThePattern', () => {
    // Given / When / Then
    for (const bad of ['../x/0.jpg', 'a/b/0.jpg', 'x/0.svg', '/x/0.jpg', 'x/a.jpg', '', 'x/0.jpg?y']) {
      expect(imageUrl(bad)).toBeNull()
    }
  })
})

describe('isExerciseImageRequest', () => {
  const origin = 'https://app.test'
  it('should_match_when_sameOriginGetUnderTheMediaPath', () => {
    expect(isExerciseImageRequest(new URL('https://app.test/media/exercises/A/0.jpg'), origin, 'GET')).toBe(true)
  })
  it('should_notMatch_when_apiOrOtherOriginOrOtherMethod', () => {
    expect(isExerciseImageRequest(new URL('https://app.test/api/v1/exercises'), origin, 'GET')).toBe(false)
    expect(isExerciseImageRequest(new URL('https://cdn.test/media/exercises/A/0.jpg'), origin, 'GET')).toBe(false)
    expect(isExerciseImageRequest(new URL('https://app.test/media/exercises/A/0.jpg'), origin, 'POST')).toBe(false)
    expect(isExerciseImageRequest(new URL('https://app.test/media/other/A/0.jpg'), origin, 'GET')).toBe(false)
  })
})
