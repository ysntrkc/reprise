/**
 * Exercise image URLs (sub-project 23). The mirror stores relative names such as
 * `Barbell_Squat/0.jpg`; the URL is built here so offline data never records a host. The pattern
 * is the api's `ImageNames.ALLOWED`: a name the server would refuse to fetch is never requested.
 */
const ALLOWED = /^[A-Za-z0-9_-]+\/[0-9]+\.(jpg|jpeg|png|gif)$/

export const IMAGE_PREFIX = '/media/exercises/'

export function imageUrl(name: string): string | null {
  if (!ALLOWED.test(name)) return null
  return IMAGE_PREFIX + name.split('/').map(encodeURIComponent).join('/')
}

/** The service worker's image route: same-origin GETs under the media path, and nothing else. */
export function isExerciseImageRequest(url: URL, origin: string, method: string): boolean {
  return method === 'GET' && url.origin === origin && url.pathname.startsWith(IMAGE_PREFIX)
}
