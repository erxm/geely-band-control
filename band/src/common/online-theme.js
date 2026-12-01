import { decodeBase64 } from './car-image.js'
import { sha256 } from './sha256.js'

const CHUNK_CHARS = 1400
const MAX_BYTES = 48 * 1024
export const THEME_ASSET = 'theme_asset'
export const THEME_SYNC_FEATURE = 'theme_sync_status'
export const THEME_CHUNK_RETRIES = 2

export function validThemeToken(token) {
  return typeof token === 'string' && /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(token)
}

export function readOnlineTheme(value) {
  if (!value || typeof value.id !== 'string' || value.id === 'classic' || !/^[a-z0-9][a-z0-9-]{0,31}$/.test(value.id)
      || typeof value.version !== 'number' || value.version < 1 || value.version > 2147483647
      || Math.floor(value.version) !== value.version
      || typeof value.title !== 'string' || !value.title.trim() || value.title.length > 40) return null
  return { id: value.id, version: value.version, title: value.title }
}

export function sameOnlineTheme(left, right) {
  return !!left && !!right && left.id === right.id && left.version === right.version
}

export function onlineThemeFile(theme, phase) {
  return 'internal://files/theme_' + theme.id + '_v' + theme.version + '_' + phase + '.png'
}

export function createThemeTransfer(config, phase = 'day', token = '') {
  return { config, phase, token, chunks: [], hash: '', bytes: 0, saving: false, retries: 0, failed: false }
}

export function themeRequest(transfer) {
  return {
    themeId: transfer.config.online.id,
    version: transfer.config.online.version,
    role: 'vela-' + transfer.phase,
    index: transfer.chunks.length
  }
}

export function acceptThemeChunk(transfer, reply) {
  const bytes = reply.bytes
  const offset = transfer.chunks.length
  if (typeof bytes !== 'number' || Math.floor(bytes) !== bytes || bytes <= 0 || bytes > MAX_BYTES
      || typeof reply.sha256 !== 'string' || !/^[0-9a-f]{64}$/.test(reply.sha256)
      || reply.index !== offset || typeof reply.data !== 'string' || !reply.data) throw new Error('Invalid theme chunk')
  if (offset === 0) {
    transfer.hash = reply.sha256
    transfer.bytes = bytes
  }
  const chars = Math.ceil(bytes / 3) * 4
  const total = Math.ceil(chars / CHUNK_CHARS)
  if (total !== reply.total || transfer.bytes !== bytes || transfer.hash !== reply.sha256
      || reply.data.length !== Math.min(CHUNK_CHARS, chars - offset * CHUNK_CHARS)) throw new Error('Invalid theme transfer')
  transfer.chunks.push(reply.data)
  transfer.retries = 0
  if (transfer.chunks.length !== total) return null
  const image = decodeBase64(transfer.chunks.join(''))
  if (image.length !== bytes || sha256(image) !== transfer.hash || !sizedPng(image)) {
    throw new Error('Invalid theme image')
  }
  return image
}

function sizedPng(image) {
  const signature = [137, 80, 78, 71, 13, 10, 26, 10]
  if (image.length < 24 || !signature.every((value, i) => image[i] === value)
      || image[12] !== 73 || image[13] !== 72 || image[14] !== 68 || image[15] !== 82) return false
  for (const i of [16, 20]) {
    const size = image[i] * 16777216 + image[i + 1] * 65536 + image[i + 2] * 256 + image[i + 3]
    if (size < 1 || size > 512) return false
  }
  return true
}

export function saveThemeImage(transfer, bytes, onSaved, onFailure) {
  try {
    const file = require('@system.file')
    if (file && typeof file.writeArrayBuffer === 'function') {
      file.writeArrayBuffer({
        uri: onlineThemeFile(transfer.config.online, transfer.phase),
        buffer: bytes,
        success: onSaved,
        fail: onFailure
      })
      return
    }
  } catch (_) {
    // Older firmware may lack persistent image storage.
  }
  onFailure()
}
