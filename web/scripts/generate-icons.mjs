#!/usr/bin/env node
// Placeholder icons, pending real artwork. There is no image tooling available in this
// environment, so these are emitted directly as PNG bytes using only Node's built-in `zlib` and
// `fs` — a solid field in the theme colour (`#0f172a`) with a light centered glyph.
//
// `maskable-512.png` is NOT a copy of `512.png`. A launcher applying `purpose: 'maskable'`
// crops the icon to its own mask shape (a circle on most Android launchers, a squircle on
// some), keeping only the central 80%-of-width "safe zone" and discarding the rest. The
// standard icon is composited without a mask and can use its full frame, so it keeps tighter
// margins; the maskable icon's glyph is drawn larger, sized to fill that safe zone, so the
// mask has background to crop rather than artwork. Collapsing the two back into one file loses
// this distinction silently — both are valid, differently-sized PNGs either way.

import { deflateSync } from 'node:zlib'
import { writeFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import path from 'node:path'

const THEME_COLOR = [0x0f, 0x17, 0x2a]
const GLYPH_COLOR = [0xf8, 0xfa, 0xfc]
const PNG_SIGNATURE = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])

const CRC_TABLE = buildCrcTable()

function buildCrcTable() {
  const table = new Uint32Array(256)
  for (let n = 0; n < 256; n++) {
    let c = n
    for (let k = 0; k < 8; k++) {
      c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
    }
    table[n] = c >>> 0
  }
  return table
}

function crc32(buffer) {
  let crc = 0xffffffff
  for (const byte of buffer) {
    crc = CRC_TABLE[(crc ^ byte) & 0xff] ^ (crc >>> 8)
  }
  return (crc ^ 0xffffffff) >>> 0
}

function pngChunk(type, data) {
  const typeBuffer = Buffer.from(type, 'ascii')
  const lengthBuffer = Buffer.alloc(4)
  lengthBuffer.writeUInt32BE(data.length, 0)
  const crcBuffer = Buffer.alloc(4)
  crcBuffer.writeUInt32BE(crc32(Buffer.concat([typeBuffer, data])), 0)
  return Buffer.concat([lengthBuffer, typeBuffer, data, crcBuffer])
}

function ihdrChunk(size) {
  const ihdr = Buffer.alloc(13)
  ihdr.writeUInt32BE(size, 0) // width
  ihdr.writeUInt32BE(size, 4) // height
  ihdr.writeUInt8(8, 8) // bit depth
  ihdr.writeUInt8(2, 9) // colour type: truecolor RGB, no alpha — a full-bleed field
  ihdr.writeUInt8(0, 10) // compression method
  ihdr.writeUInt8(0, 11) // filter method
  ihdr.writeUInt8(0, 12) // interlace method
  return pngChunk('IHDR', ihdr)
}

/** Half the maskable safe zone (80% of the image width, centred) as a fraction of `size`. */
const MASKABLE_SAFE_ZONE_RADIUS_RATIO = 0.4

/** A centered light circle on the theme-colour field, sized by `glyphRadiusRatio`. */
function pixelColor(x, y, size, glyphRadiusRatio) {
  const center = (size - 1) / 2
  const radius = size * glyphRadiusRatio
  const dx = x - center
  const dy = y - center
  return Math.sqrt(dx * dx + dy * dy) <= radius ? GLYPH_COLOR : THEME_COLOR
}

function idatChunk(size, glyphRadiusRatio) {
  const stride = 1 + size * 3 // filter-type byte + 3 bytes/pixel
  const raw = Buffer.alloc(stride * size)
  for (let y = 0; y < size; y++) {
    const rowStart = y * stride
    raw[rowStart] = 0 // filter type: None
    for (let x = 0; x < size; x++) {
      const [r, g, b] = pixelColor(x, y, size, glyphRadiusRatio)
      const pixelStart = rowStart + 1 + x * 3
      raw[pixelStart] = r
      raw[pixelStart + 1] = g
      raw[pixelStart + 2] = b
    }
  }
  return pngChunk('IDAT', deflateSync(raw))
}

function iendChunk() {
  return pngChunk('IEND', Buffer.alloc(0))
}

function generatePng(size, glyphRadiusRatio) {
  return Buffer.concat([PNG_SIGNATURE, ihdrChunk(size), idatChunk(size, glyphRadiusRatio), iendChunk()])
}

/** Read back the signature and the IHDR-declared dimensions, so a wrong size fails loudly here. */
function verifyPngShape(buffer, expectedSize) {
  const signatureOk = buffer.subarray(0, 8).equals(PNG_SIGNATURE)
  const width = buffer.readUInt32BE(16)
  const height = buffer.readUInt32BE(20)
  if (!signatureOk) throw new Error('generated file is missing the PNG signature')
  if (width !== expectedSize || height !== expectedSize) {
    throw new Error(`IHDR declares ${width}x${height}, expected ${expectedSize}x${expectedSize}`)
  }
}

/**
 * The glyph's bounding box must sit inside the maskable safe zone. Asserted from the drawing
 * geometry (`glyphRadiusRatio`) rather than by decoding the PNG back out — the geometry is
 * exactly what `pixelColor` used to paint every pixel, so checking it here is equivalent to
 * checking the rendered bounding box and does not require a PNG decoder.
 */
function verifyMaskableSafeZone(glyphRadiusRatio) {
  if (glyphRadiusRatio > MASKABLE_SAFE_ZONE_RADIUS_RATIO) {
    throw new Error(
      `maskable glyph radius ratio ${glyphRadiusRatio} exceeds the safe zone ` +
        `(${MASKABLE_SAFE_ZONE_RADIUS_RATIO}, i.e. an 80%-of-width centred circle)`,
    )
  }
}

const outDir = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'public', 'icons')

const STANDARD_GLYPH_RADIUS_RATIO = 0.3

const targets = [
  { name: '192.png', size: 192, glyphRadiusRatio: STANDARD_GLYPH_RADIUS_RATIO },
  { name: '512.png', size: 512, glyphRadiusRatio: STANDARD_GLYPH_RADIUS_RATIO },
  { name: 'maskable-512.png', size: 512, glyphRadiusRatio: MASKABLE_SAFE_ZONE_RADIUS_RATIO },
]

const generated = targets.map((target) => ({
  ...target,
  png: generatePng(target.size, target.glyphRadiusRatio),
}))

for (const target of generated) {
  verifyPngShape(target.png, target.size)
}
console.log('all three files are valid PNGs with the dimensions the manifest claims')

const maskable = generated.find((t) => t.name === 'maskable-512.png')
verifyMaskableSafeZone(maskable.glyphRadiusRatio)
console.log(
  `maskable-512.png's glyph (radius ratio ${maskable.glyphRadiusRatio}) fits inside the ` +
    `central 80% safe zone (radius ratio ${MASKABLE_SAFE_ZONE_RADIUS_RATIO})`,
)

const standard = generated.find((t) => t.name === '512.png')
if (standard.png.equals(maskable.png)) {
  throw new Error('512.png and maskable-512.png are byte-identical — the safe zone was not applied')
}
console.log('512.png and maskable-512.png are no longer byte-identical')

for (const target of generated) {
  writeFileSync(path.join(outDir, target.name), target.png)
  console.log(`wrote ${target.name} (${target.size}x${target.size}, ${target.png.length} bytes)`)
}
