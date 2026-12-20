import fs from 'node:fs'
import path from 'node:path'
import zlib from 'node:zlib'
import { fileURLToPath } from 'node:url'

const iconsDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'src-tauri', 'icons')

const crcTable = new Uint32Array(256)
for (let n = 0; n < 256; n += 1) {
  let c = n
  for (let k = 0; k < 8; k += 1) {
    c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1)
  }
  crcTable[n] = c >>> 0
}

function crc32(buf) {
  let c = 0xffffffff
  for (let i = 0; i < buf.length; i += 1) {
    c = crcTable[(c ^ buf[i]) & 0xff] ^ (c >>> 8)
  }
  return (c ^ 0xffffffff) >>> 0
}

function pngChunk(type, data) {
  const len = Buffer.alloc(4)
  len.writeUInt32BE(data.length, 0)
  const typeBuf = Buffer.from(type, 'ascii')
  const crcBuf = Buffer.alloc(4)
  crcBuf.writeUInt32BE(crc32(Buffer.concat([typeBuf, data])), 0)
  return Buffer.concat([len, typeBuf, data, crcBuf])
}

function encodePng(width, height, rgba) {
  const sig = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10])
  const ihdr = Buffer.alloc(13)
  ihdr.writeUInt32BE(width, 0)
  ihdr.writeUInt32BE(height, 4)
  ihdr[8] = 8 // bit depth
  ihdr[9] = 6 // RGBA
  ihdr[10] = 0
  ihdr[11] = 0
  ihdr[12] = 0

  const stride = width * 4
  const raw = Buffer.alloc((stride + 1) * height)
  for (let y = 0; y < height; y += 1) {
    raw[y * (stride + 1)] = 0
    rgba.copy(raw, y * (stride + 1) + 1, y * stride, (y + 1) * stride)
  }

  return Buffer.concat([
    sig,
    pngChunk('IHDR', ihdr),
    pngChunk('IDAT', zlib.deflateSync(raw)),
    pngChunk('IEND', Buffer.alloc(0)),
  ])
}

function encodeBmpDibForIco(width, height, rgba) {
  const header = Buffer.alloc(40)
  header.writeUInt32LE(40, 0)
  header.writeInt32LE(width, 4)
  header.writeInt32LE(height * 2, 8) // XOR + AND mask height
  header.writeUInt16LE(1, 12) // planes
  header.writeUInt16LE(32, 14) // bpp
  header.writeUInt32LE(0, 16) // BI_RGB

  const xorData = Buffer.alloc(width * height * 4)
  for (let y = 0; y < height; y += 1) {
    const srcY = height - 1 - y
    for (let x = 0; x < width; x += 1) {
      const si = (srcY * width + x) * 4
      const di = (y * width + x) * 4
      xorData[di] = rgba[si + 2] // B
      xorData[di + 1] = rgba[si + 1] // G
      xorData[di + 2] = rgba[si] // R
      xorData[di + 3] = rgba[si + 3] // A
    }
  }

  const andRowBytes = Math.ceil(width / 32) * 4
  const andMask = Buffer.alloc(andRowBytes * height)
  for (let y = 0; y < height; y += 1) {
    const srcY = height - 1 - y
    for (let x = 0; x < width; x += 1) {
      const alpha = rgba[(srcY * width + x) * 4 + 3]
      if (alpha < 128) {
        const byteIdx = y * andRowBytes + (x >> 3)
        andMask[byteIdx] |= 0x80 >> (x & 7)
      }
    }
  }

  header.writeUInt32LE(xorData.length + andMask.length, 20)
  return Buffer.concat([header, xorData, andMask])
}

function encodeMultiResIco(entries) {
  const count = entries.length
  const dir = Buffer.alloc(6 + count * 16)
  dir.writeUInt16LE(0, 0)
  dir.writeUInt16LE(1, 2) // ICO
  dir.writeUInt16LE(count, 4)

  let offset = dir.length
  const payloads = []
  entries.forEach((entry, idx) => {
    const dib = encodeBmpDibForIco(entry.size, entry.size, entry.rgba)
    const base = 6 + idx * 16
    dir[base] = entry.size >= 256 ? 0 : entry.size
    dir[base + 1] = entry.size >= 256 ? 0 : entry.size
    dir[base + 2] = 0
    dir[base + 3] = 0
    dir.writeUInt16LE(1, base + 4)
    dir.writeUInt16LE(32, base + 6)
    dir.writeUInt32LE(dib.length, base + 8)
    dir.writeUInt32LE(offset, base + 12)
    offset += dib.length
    payloads.push(dib)
  })

  return Buffer.concat([dir, ...payloads])
}

function blendPixel(buf, size, x, y, [r, g, b, a]) {
  if (x < 0 || y < 0 || x >= size || y >= size || a <= 0) return
  const i = (y * size + x) * 4
  const srcA = a / 255
  const dstA = buf[i + 3] / 255
  const outA = srcA + dstA * (1 - srcA)
  if (outA <= 0) return
  buf[i] = Math.round((r * srcA + buf[i] * dstA * (1 - srcA)) / outA)
  buf[i + 1] = Math.round((g * srcA + buf[i + 1] * dstA * (1 - srcA)) / outA)
  buf[i + 2] = Math.round((b * srcA + buf[i + 2] * dstA * (1 - srcA)) / outA)
  buf[i + 3] = Math.round(outA * 255)
}

function renderIcon(size, { bg, ring, dot, paused = false }) {
  const buf = Buffer.alloc(size * size * 4)
  const cx = (size - 1) / 2
  const cy = (size - 1) / 2
  const outerR = size * 0.46
  const ringR = size * 0.30
  const ringHalfWidth = Math.max(1.2, size * 0.075)
  const dotCx = cx - ringR
  const dotCy = cy
  const dotR = Math.max(1.4, size * 0.095)

  for (let y = 0; y < size; y += 1) {
    for (let x = 0; x < size; x += 1) {
      const dx = x - cx
      const dy = y - cy
      const dist = Math.hypot(dx, dy)

      if (bg) {
        const bgAlpha = Math.max(0, Math.min(1, outerR - dist + 0.5))
        if (bgAlpha > 0) {
          blendPixel(buf, size, x, y, [bg[0], bg[1], bg[2], Math.round(bgAlpha * 255)])
        }
      }

      // Open ring (270 degrees, matching web/public/icon.svg)
      const angle = Math.atan2(dy, dx) // -pi..pi; 0 is east, -pi/2 is north
      const inGap = angle > -Math.PI && angle < -Math.PI * 0.55
      if (!inGap) {
        const ringDist = Math.abs(dist - ringR)
        const ringAlpha = Math.max(0, Math.min(1, ringHalfWidth - ringDist + 0.5))
        if (ringAlpha > 0) {
          blendPixel(buf, size, x, y, [ring[0], ring[1], ring[2], Math.round(ringAlpha * 255)])
        }
      }

      if (dot) {
        const dDist = Math.hypot(x - dotCx, y - dotCy)
        const dotAlpha = Math.max(0, Math.min(1, dotR - dDist + 0.5))
        if (dotAlpha > 0) {
          blendPixel(buf, size, x, y, [dot[0], dot[1], dot[2], Math.round(dotAlpha * 255)])
        }
      }

      if (paused) {
        const barW = Math.max(1, size * 0.08)
        const barH = size * 0.24
        const gap = Math.max(1, size * 0.07)
        const inLeft = Math.abs(x - (cx - gap)) <= barW / 2 && Math.abs(y - cy) <= barH / 2
        const inRight = Math.abs(x - (cx + gap)) <= barW / 2 && Math.abs(y - cy) <= barH / 2
        if (inLeft || inRight) {
          blendPixel(buf, size, x, y, [ring[0], ring[1], ring[2], 255])
        }
      }
    }
  }
  return buf
}

fs.mkdirSync(iconsDir, { recursive: true })

// macOS monochrome template icon (32x32 @2x for 16pt menu bar)
const templateRgba = renderIcon(32, {
  bg: null,
  ring: [0, 0, 0],
  dot: [0, 0, 0],
})
fs.writeFileSync(path.join(iconsDir, 'tray-template.png'), encodePng(32, 32, templateRgba))

const states = {
  idle: { bg: [92, 97, 114], ring: [245, 246, 249], dot: [203, 207, 218] },
  focus: { bg: [61, 58, 140], ring: [245, 246, 249], dot: [194, 72, 111] },
  break: { bg: [42, 127, 98], ring: [245, 246, 249], dot: [167, 243, 208] },
  paused: { bg: [186, 116, 36], ring: [245, 246, 249], dot: null, paused: true },
}

for (const [name, style] of Object.entries(states)) {
  const rgba16 = renderIcon(16, style)
  const rgba32 = renderIcon(32, style)
  fs.writeFileSync(
    path.join(iconsDir, `tray-${name}.ico`),
    encodeMultiResIco([
      { size: 16, rgba: rgba16 },
      { size: 32, rgba: rgba32 },
    ]),
  )
  fs.writeFileSync(path.join(iconsDir, `tray-${name}.png`), encodePng(32, 32, rgba32))
}

console.log('Generated tray icons in', iconsDir)
