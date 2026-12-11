const BASE = '/api'

async function request(path, { method = 'GET', body, timeout = 180000 } = {}) {
  const ctrl = new AbortController()
  const timer = setTimeout(() => ctrl.abort(), timeout)
  try {
    const res = await fetch(BASE + path, {
      method,
      headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: ctrl.signal,
    })
    const text = await res.text()
    let json = null
    try {
      json = text ? JSON.parse(text) : null
    } catch {
      throw new Error('后端返回的不是 JSON（可能是代理没起来）：' + String(text).slice(0, 120))
    }
    if (!json || (json.code !== undefined && json.code !== 0)) {
      throw new Error((json && json.message) || '请求失败（HTTP ' + res.status + '）')
    }
    return json.data
  } catch (e) {
    if (e.name === 'AbortError') throw new Error('请求超时了，请稍后再试')
    if (e instanceof TypeError) throw new Error('连不上后端（8080），确认后端已启动')
    throw e
  } finally {
    clearTimeout(timer)
  }
}

export const api = {
  health: (probe = false) => request('/health' + (probe ? '?probe=1' : ''), { timeout: 60000 }),
  getSettings: () => request('/settings'),
  saveSettings: (dto) => request('/settings', { method: 'PUT', body: dto }),
  /** 拉图：tags 多标签（同时包含）+ keyword 关键词（模糊），两者独立；下载走 api.download */
  fetch: (payload) => request('/fetch', { method: 'POST', body: payload || {} }),
  /** 拉取并下载 / 下载本批：后端把图直接落盘到本机 downloads 文件夹，慢，所以超时给到 10 分钟 */
  download: (payload) => request('/download', { method: 'POST', body: payload, timeout: 600000 }),
  batches: (limit = 10) => request('/download/batches?limit=' + limit),
  history: (limit = 20) => request('/history?limit=' + limit),
  clearHistory: () => request('/history', { method: 'DELETE' }),
  /** 标签树：启动时拉全量建缓存 */
  tags: () => request('/tags', { timeout: 30000 }),
  /** 输入提示（汉字片段 / 拼音 / 首字母 / 假名罗马字都能命中） */
  suggestTags: (q, limit = 12) =>
    request('/tags/suggest?q=' + encodeURIComponent(q || '') + '&limit=' + limit, { timeout: 15000 }),
  addTag: (tag) => request('/tags', { method: 'POST', body: { tag } }),
  removeTag: (tag) => request('/tags?tag=' + encodeURIComponent(tag), { method: 'DELETE' }),
  state: () => request('/state'),
  resetSeen: () => request('/seen/reset', { method: 'POST', body: {} }),
  purgeDead: () => request('/dead/purge', { method: 'POST', body: {} }),
}

/** 在系统资源管理器里打开下载目录（带 batch 就打开该批次子目录） */
export function openDownloadFolder(batch) {
  const q = batch ? '?batch=' + encodeURIComponent(batch) : ''
  return request('/download/open' + q, { method: 'POST', timeout: 20000 })
}

/** 标签树的本地缓存：启动时拉一次，之后输入提示都走 /api/tags/suggest */
let tagCache = { at: 0, items: [] }

export async function loadTagTree(force = false) {
  const now = Date.now()
  if (!force && tagCache.items.length && now - tagCache.at < 60000) return tagCache.items
  const data = await api.tags()
  tagCache = { at: now, items: data.tags || [] }
  return tagCache.items
}

export function cachedTags() {
  return tagCache.items
}

/** 手动加过一个标签就直接塞进缓存，省一次往返 */
export function rememberTag(tag) {
  const t = String(tag || '').trim()
  if (!t) return
  const hit = tagCache.items.some((x) => x.tag === t)
  if (!hit) tagCache.items.push({ tag: t, uses: 1, source: 'manual' })
}

/** 前端展示用的地址 */
export function displayUrl(item) {
  if (!item) return ''
  return item.displayUrl || item.proxyUrl || item.imageUrl || ''
}

/** 把拉到的条目转成 /api/download 需要的清单项 */
export function toDownloadItem(item) {
  if (!item) return null
  return {
    pid: item.pid,
    page: item.page || 0,
    imageUrl: item.imageUrl || '',
    ext: item.ext || '',
    ugoira: !!item.ugoira,
    gif: !!item.gif,
    title: item.title || '',
    author: item.author || '',
    pixivUrl: item.pixivUrl || '',
    tags: item.tags || [],
  }
}

export function formatBytes(n) {
  const v = Number(n) || 0
  if (v < 1024) return v + ' B'
  if (v < 1024 * 1024) return (v / 1024).toFixed(1) + ' KB'
  if (v < 1024 * 1024 * 1024) return (v / 1024 / 1024).toFixed(1) + ' MB'
  return (v / 1024 / 1024 / 1024).toFixed(2) + ' GB'
}

export default api
