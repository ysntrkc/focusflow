let lastTimestamp = -1
let sequence = 0

function randomBytes(length: number): Uint8Array {
  const bytes = new Uint8Array(length)
  crypto.getRandomValues(bytes)
  return bytes
}

export function uuidv7(): string {
  const rand = randomBytes(10)
  let timestamp = Date.now()

  if (timestamp > lastTimestamp) {
    lastTimestamp = timestamp
    // Seed a 12-bit counter from random bits with the top bit cleared so monotonic increments
    // within the same millisecond have at least 2048 steps before bumping the timestamp.
    sequence = (((rand[0] ?? 0) & 0x07) << 8) | (rand[1] ?? 0)
  } else {
    sequence += 1
    if (sequence > 0x0fff) {
      lastTimestamp += 1
      sequence = 0
    }
    timestamp = lastTimestamp
  }

  const bytes = new Uint8Array(16)
  // 48-bit big-endian Unix epoch timestamp in milliseconds
  bytes[0] = Math.floor(timestamp / 0x10000000000) & 0xff
  bytes[1] = Math.floor(timestamp / 0x100000000) & 0xff
  bytes[2] = (timestamp >>> 24) & 0xff
  bytes[3] = (timestamp >>> 16) & 0xff
  bytes[4] = (timestamp >>> 8) & 0xff
  bytes[5] = timestamp & 0xff

  // Version 7 (0111) + 12-bit rand_a / monotonic counter
  bytes[6] = 0x70 | ((sequence >>> 8) & 0x0f)
  bytes[7] = sequence & 0xff

  // Variant 10xx + 62 random bits
  bytes[8] = ((rand[2] ?? 0) & 0x3f) | 0x80
  for (let i = 9; i < 16; i += 1) {
    bytes[i] = rand[i - 6] ?? 0
  }

  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}
