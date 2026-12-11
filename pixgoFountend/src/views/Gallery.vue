<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, displayUrl, toDownloadItem, formatBytes, loadTagTree, cachedTags, openDownloadFolder } from '../api/index.js'

defineOptions({ name: 'GalleryView' })

const loading = ref(false)
const fetching = ref(false)
const downloading = ref(false)
const settings = ref(null)
const items = ref([])
const result = ref(null)
const downloadResult = ref(null)
const keywordOptions = ref([])
const tagOptions = ref([])
/** 标签树里的建议（输入时远程取） */
const tagSuggest = ref([])
const keywordSuggest = ref([])
const tagTotal = ref(0)
const tagLoading = ref(false)
const kwLoading = ref(false)
const errorMsg = ref('')
const failed = reactive({})
const loaded = reactive({})
const viewerIndex = ref(-1)
const showViewer = ref(false)
const showHistory = ref(false)
const showBatches = ref(false)
const history = ref([])
const historyLoading = ref(false)
const batches = ref([])
const batchesLoading = ref(false)
/** 正在打开的下载目录（批次名），空串表示没有在打开中 */
const openingFolder = ref('')
const isNarrow = ref(false)

const form = reactive({
  tags: [],
  keyword: '',
  count: 10,
  ratings: ['safe'],
  excludeAI: false,
  includeGif: true,
  gifOnly: false,
  avoidSeen: true,
})

const busy = computed(() => fetching.value || downloading.value)
const viewerItem = computed(() => (viewerIndex.value >= 0 ? items.value[viewerIndex.value] : null))
const batchLabel = computed(() => {
  if (form.tags && form.tags.length) return form.tags.join('+')
  if (form.keyword) return form.keyword
  const r = result.value
  if (r && r.label) return r.label
  return 'pixgo'
})

const filteredText = computed(() => {
  const f = result.value && result.value.filtered
  if (!f) return ''
  const parts = []
  if (f.seen) parts.push('已推过 ' + f.seen)
  if (f.rating) parts.push('分级不符 ' + f.rating)
  if (f.ai) parts.push('AI 图 ' + f.ai)
  if (f.gif) parts.push('动图 ' + f.gif)
  if (f.tag) parts.push('标签不符 ' + f.tag)
  if (f.dead) parts.push('失效 ' + f.dead)
  if (f.dup) parts.push('重复 ' + f.dup)
  return parts.length ? parts.join(' · ') : '无过滤'
})

const sourceLabel = computed(() => {
  const s = result.value && result.value.source
  if (s === 'lolicon') return '内置接口（lolicon）'
  if (s === 'pixiv') return 'pixiv.net'
  return s || '—'
})

const resultLabel = computed(() => {
  const r = result.value
  if (!r) return ''
  if (r.tags && r.tags.length) return '标签 ' + r.tags.join(' + ')
  if (r.keyword) return '关键词 ' + r.keyword
  return ''
})

let mq = null
function onMqChange() {
  isNarrow.value = mq ? mq.matches : false
}

async function loadSettings() {
  try {
    const s = await api.getSettings()
    settings.value = s
    keywordOptions.value = s.keywords || []
    tagOptions.value = s.tags || []
    form.count = Math.min(20, Math.max(1, s.fetchCount || 10))
    form.ratings = (s.ratings && s.ratings.length ? s.ratings : ['safe']).slice()
    form.excludeAI = !!s.excludeAI
    form.includeGif = s.includeGif !== false
    form.gifOnly = !!s.gifOnly
    form.avoidSeen = s.avoidSeen !== false
    if (!form.tags.length && tagOptions.value.length) form.tags = [tagOptions.value[0]]
  } catch (e) {
    errorMsg.value = e.message
  }
}

/** 启动时从后端把标签树拉下来（全量，后端已按 ASCII 排好） */
async function loadTags() {
  try {
    const list = await loadTagTree(true)
    tagTotal.value = list.length
    tagSuggest.value = list.slice(0, 60).map((t) => ({ value: t.tag, label: t.tag }))
  } catch (e) {
    // 标签树拿不到不影响拉图
  }
}

let tagTimer = null
let kwTimer = null

/** 标签输入提示：汉字片段 / 拼音 / 拼音缩写 / 假名罗马字都走后端同一个树 */
function searchTags(q, strict = false) {
  const key = String(q || '').trim()
  clearTimeout(tagTimer)
  const local = cachedTags().map((t) => t.tag)
  const withNew = (tags) => {
    const out = tags.slice(0, 20).map((t) => ({ value: t, label: t }))
    if (key && !tags.some((t) => t.toLowerCase() === key.toLowerCase())) {
      // 库里没有就给出「新建」，选它等于把新标签加进树（后端拉图时会入库）
      out.push({ value: key, label: '＋ 新建「' + key + '」', isNew: true })
    }
    return out
  }
  if (!key) {
    tagSuggest.value = (local.length ? local : tagOptions.value).slice(0, 60).map((t) => ({ value: t, label: t }))
    tagLoading.value = false
    return
  }
  // 先在本地缓存里挑一遍，网络慢的时候也不至于空着
  const low = key.toLowerCase()
  const quick = local.filter((t) => t.toLowerCase().includes(low)).slice(0, 20)
  if (quick.length && !strict) tagSuggest.value = withNew(quick)
  tagTimer = setTimeout(async () => {
    tagLoading.value = true
    try {
      const d = await api.suggestTags(key, 20)
      const list = (d.items || []).map((i) => i.tag)
      if (list.length || !quick.length) tagSuggest.value = withNew(list)
    } catch (e) {
      if (!quick.length) tagSuggest.value = withNew([])
    } finally {
      tagLoading.value = false
    }
  }, 140)
}

function queryKeyword(q, cb) {
  const key = String(q || '').trim()
  const fallback = keywordOptions.value
  if (!key) {
    cb(fallback.map((k) => ({ value: k })))
    return
  }
  clearTimeout(kwTimer)
  kwTimer = setTimeout(async () => {
    kwLoading.value = true
    try {
      const d = await api.suggestTags(key, 20)
      const list = (d.items || []).map((i) => ({ value: i.tag }))
      const plain = fallback.filter((k) => k.toLowerCase().includes(key.toLowerCase()))
      for (const k of plain) {
        if (!list.some((x) => x.value === k)) list.push({ value: k })
      }
      cb(list)
    } catch (e) {
      cb(fallback.filter((k) => k.toLowerCase().includes(key.toLowerCase())).map((k) => ({ value: k })))
    } finally {
      kwLoading.value = false
    }
  }, 140)
}

function onTagVisible(open) {
  if (open) searchTags('')
}

function clearFailed() {
  for (const k of Object.keys(failed)) delete failed[k]
}

function payload() {
  return {
    tags: form.tags || [],
    keyword: form.keyword || '',
    count: form.count,
    ratings: form.ratings,
    excludeAI: form.excludeAI,
    includeGif: form.includeGif,
    gifOnly: form.gifOnly && form.includeGif,
    avoidSeen: form.avoidSeen,
  }
}

async function doFetch(withDownload) {
  if (!form.ratings.length) {
    ElMessage.warning('至少要勾选一个年龄分级')
    return
  }
  fetching.value = true
  errorMsg.value = ''
  downloadResult.value = null
  clearFailed()
  let got = []
  try {
    const data = await api.fetch(payload())
    result.value = data
    items.value = data.items || []
    got = items.value
    viewerIndex.value = -1
    showViewer.value = false
    if (!items.value.length) {
      ElMessage.warning('这次没拿到图，看看下面的原因')
    } else {
      ElMessage.success('拿到 ' + items.value.length + ' 张')
    }
  } catch (e) {
    errorMsg.value = e.message
    ElMessage.error(e.message)
  } finally {
    fetching.value = false
  }
  if (withDownload && got.length) {
    await downloadItems(got, batchLabel.value)
  }
}

async function downloadItems(list, label) {
  const payloadItems = list.map(toDownloadItem).filter(Boolean)
  if (!payloadItems.length) {
    ElMessage.warning('没有可下载的图')
    return
  }
  downloading.value = true
  try {
    const res = await api.download({ label: label || 'pixgo', items: payloadItems })
    downloadResult.value = res
    if (res.failed) {
      ElMessage.warning('已保存 ' + res.saved + ' 张，失败 ' + res.failed + ' 张')
    } else {
      ElMessage.success('已保存 ' + res.saved + ' 张到本机')
    }
    if (showBatches.value) await loadBatches()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    downloading.value = false
  }
}

async function downloadOne(item) {
  if (busy.value) return
  await downloadItems([item], batchLabel.value)
  const r = downloadResult.value
  if (r && r.files && r.files.length) {
    const f = r.files[0]
    ElMessageBox.alert(
      '文件：' + f.name + '（' + formatBytes(f.bytes) + '）\n保存位置：' + r.dir + '\n\n也可以点下面的按钮直接从浏览器保存。',
      '已下载到本机',
      { confirmButtonText: '打开文件', cancelButtonText: '知道了', showCancelButton: true, type: 'success' },
    )
      .then(() => window.open(f.url, '_blank', 'noopener'))
      .catch(() => {})
  }
}

/** 让后端在资源管理器里打开下载目录；batch 为空就是总的 downloads 目录 */
async function openFolder(batch) {
  if (openingFolder.value) return
  openingFolder.value = batch || '__all__'
  try {
    const res = await openDownloadFolder(batch)
    if (res && res.opened === false) {
      ElMessage.warning('后端没能拉起资源管理器，目录：' + ((res && res.dir) || '未知'))
    } else {
      ElMessage.success('已在资源管理器里打开下载文件夹')
    }
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    openingFolder.value = ''
  }
}

async function copyText(text) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制')
  } catch {
    ElMessage.warning('浏览器不让写剪贴板，内容：' + text)
  }
}

function cardSrc(item) {
  return item.thumbProxyUrl || item.proxyUrl || item.imageUrl || ''
}

function bigSrc(item) {
  return displayUrl(item)
}

function keyOf(item) {
  return item.pid + '#' + item.page
}

function onImgError(item) {
  failed[keyOf(item)] = true
}

function onImgLoad(item) {
  loaded[keyOf(item)] = true
}

function isLoaded(item) {
  return !!loaded[keyOf(item)]
}

function openViewer(index) {
  viewerIndex.value = index
  showViewer.value = true
}

function step(delta) {
  if (!items.value.length) return
  const next = viewerIndex.value + delta
  if (next >= 0 && next < items.value.length) viewerIndex.value = next
}

async function copyLink(item) {
  await copyText(item.imageUrl || '')
}

function openPixiv(item) {
  window.open(item.pixivUrl, '_blank', 'noopener')
}

async function loadHistory() {
  historyLoading.value = true
  try {
    history.value = await api.history(20)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    historyLoading.value = false
  }
}

async function loadBatches() {
  batchesLoading.value = true
  try {
    batches.value = await api.batches(10)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    batchesLoading.value = false
  }
}

async function openHistory() {
  showHistory.value = true
  await loadHistory()
}

async function openBatches() {
  showBatches.value = true
  await loadBatches()
}

async function clearHistory() {
  try {
    await ElMessageBox.confirm('清空拉图历史？已推送记录（去重用的）不会被清掉。', '确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    await api.clearHistory()
    history.value = []
    ElMessage.success('历史已清空')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function resetSeen() {
  try {
    await ElMessageBox.confirm('清空已推送记录后，之前发过的图会重新出现。继续？', '确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    const n = await api.resetSeen()
    ElMessage.success('已清空 ' + n + ' 条推送记录')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

function ratingTagType(rating) {
  if (rating >= 2) return 'danger'
  if (rating === 1) return 'warning'
  return 'success'
}

onMounted(() => {
  mq = window.matchMedia('(max-width: 820px)')
  onMqChange()
  if (mq.addEventListener) mq.addEventListener('change', onMqChange)
  loadSettings()
  loadTags()
})

onUnmounted(() => {
  if (mq && mq.removeEventListener) mq.removeEventListener('change', onMqChange)
})
</script>

<template>
  <div class="gallery">
    <section class="pg-card panel">
      <div class="panel-head">
        <div>
          <h2>来张图</h2>
          <p class="pg-hint">
            标签和关键词是两套独立条件：标签精确匹配，选多个就是「同时包含」；关键词是模糊搜索。
            都留空就从设置里随机挑一个。
          </p>
        </div>
        <div class="head-actions">
          <el-button text @click="openHistory">拉图历史</el-button>
          <el-button text @click="openBatches">下载记录</el-button>
          <el-button text @click="resetSeen">清空已推送</el-button>
        </div>
      </div>

      <div class="toolbar">
        <div class="field field-tags">
          <span class="pg-label">
            标签（可多选 = 同时包含）
            <em v-if="tagTotal" class="tag-total" :title="'标签库里已有 ' + tagTotal + ' 个标签'">库 {{ tagTotal }}</em>
          </span>
          <el-select
            v-model="form.tags"
            multiple
            filterable
            remote
            reserve-keyword
            clearable
            collapse-tags
            collapse-tags-tooltip
            :multiple-limit="8"
            :remote-method="searchTags"
            :loading="tagLoading"
            default-first-option
            placeholder="留空 = 随机；打「初」或「chu」试试"
            class="w-full"
            @visible-change="onTagVisible"
          >
            <el-option v-for="t in tagSuggest" :key="t.value" :label="t.label" :value="t.value">
              <span :class="{ 'opt-new': t.isNew }">{{ t.label }}</span>
            </el-option>
          </el-select>
        </div>

        <div class="field">
          <span class="pg-label">关键词（模糊搜索）</span>
          <el-autocomplete
            v-model="form.keyword"
            :fetch-suggestions="queryKeyword"
            :debounce="120"
            :trigger-on-focus="true"
            clearable
            placeholder="留空 = 不打关键词；和标签共用一个树"
            class="w-full"
          />
        </div>

        <div class="field field-count">
          <span class="pg-label">一次要几张</span>
          <el-input-number v-model="form.count" :min="1" :max="20" controls-position="right" class="w-full" />
        </div>
      </div>

      <div class="toolbar second">
        <div class="field">
          <span class="pg-label">年龄分级</span>
          <el-checkbox-group v-model="form.ratings">
            <el-checkbox-button value="safe">全年龄</el-checkbox-button>
            <el-checkbox-button value="r18">R-18</el-checkbox-button>
            <el-checkbox-button value="r18g">R-18G</el-checkbox-button>
          </el-checkbox-group>
        </div>

        <div class="field">
          <span class="pg-label">AI 图</span>
          <el-switch v-model="form.excludeAI" :active-value="false" :inactive-value="true" active-text="保留" inactive-text="排除" inline-prompt />
        </div>

        <div class="field">
          <span class="pg-label">动图</span>
          <div class="inline">
            <el-switch v-model="form.includeGif" active-text="拉" inactive-text="不拉" inline-prompt />
            <el-switch v-model="form.gifOnly" :disabled="!form.includeGif" active-text="只要动图" inactive-text="全部类型" inline-prompt />
          </div>
        </div>

        <div class="field">
          <span class="pg-label">去重</span>
          <el-switch v-model="form.avoidSeen" active-text="不发重复" inactive-text="允许重复" inline-prompt />
        </div>
      </div>

      <div class="actions">
        <el-button type="primary" size="large" :loading="fetching" :disabled="busy" @click="doFetch(false)">
          {{ fetching ? '正在拉图…' : '拉取' }}
        </el-button>
        <el-button type="success" size="large" :loading="downloading" :disabled="busy" @click="doFetch(true)">
          {{ downloading ? '正在下载…' : '拉取并下载' }}
        </el-button>
        <el-button size="large" :disabled="busy || !items.length" @click="downloadItems(items, batchLabel)">
          下载本批（{{ items.length }}）
        </el-button>
      </div>

      <div v-if="result" class="stats">
        <span class="stat"><b>{{ result.returned }}</b> 张到手</span>
        <span v-if="resultLabel" class="stat">{{ resultLabel }}</span>
        <span class="stat">扫描 {{ result.scanned }}</span>
        <span class="stat">{{ filteredText }}</span>
        <span class="stat">来源 {{ sourceLabel }}</span>
        <span class="stat">耗时 {{ result.elapsedMs }} ms</span>
      </div>

      <el-alert
        v-for="(w, i) in (result && result.warnings) || []"
        :key="i"
        :title="w"
        type="warning"
        :closable="false"
        show-icon
        class="warn"
      />
      <el-alert v-if="errorMsg" :title="errorMsg" type="error" :closable="false" show-icon class="warn" />

      <div v-if="downloadResult" class="dl-card">
        <div class="dl-head">
          <strong>已保存 {{ downloadResult.saved }} 张</strong>
          <span class="pg-hint">{{ formatBytes(downloadResult.bytes) }} · 用时 {{ downloadResult.elapsedMs }} ms</span>
        </div>
        <div class="dl-dir"><code>{{ downloadResult.dir }}</code></div>
        <div class="dl-actions">
          <el-button
            type="success"
            plain
            size="small"
            :loading="openingFolder === (downloadResult.batch || '__all__')"
            :disabled="!!openingFolder"
            @click="openFolder(downloadResult.batch)"
          >打开下载文件夹</el-button>
          <el-button size="small" @click="copyText(downloadResult.dir)">复制目录</el-button>
          <el-button size="small" text @click="downloadResult = null">收起</el-button>
        </div>
        <div v-if="downloadResult.errors && downloadResult.errors.length" class="dl-errors">
          <span class="pg-hint">失败 {{ downloadResult.errors.length }} 张：</span>
          <el-tag
            v-for="e in downloadResult.errors.slice(0, 8)"
            :key="e.pid + '#' + e.page"
            type="danger"
            effect="plain"
            size="small"
          >#{{ e.pid }} {{ e.message }}</el-tag>
        </div>
      </div>
    </section>

    <section class="results">
      <div class="results-head">
        <span class="pg-hint">共 {{ items.length }} 张</span>
        <el-button v-if="items.length" size="small" :disabled="busy" @click="downloadItems(items, batchLabel)">
          全部下载
        </el-button>
      </div>

      <div v-if="!items.length && !loading" class="empty pg-card">
        <div class="empty-icon">🖼️</div>
        <h3>还没有图</h3>
        <p class="pg-hint">
          选好标签 / 关键词和条件，点「拉取」或「拉取并下载」。<br />
          「拉取并下载」会把图片直接存到本机下载目录（PixGo 文件夹下的 downloads），存完点「打开下载文件夹」就能看到。
        </p>
      </div>

      <div v-else class="masonry">
        <figure v-for="(item, index) in items" :key="keyOf(item)" class="card" @click="openViewer(index)">
          <div class="thumb" :style="{ aspectRatio: item.width && item.height ? item.width + ' / ' + item.height : '0.72' }">
            <div v-if="!failed[keyOf(item)] && !isLoaded(item)" class="shimmer" />
            <img
              v-if="!failed[keyOf(item)]"
              :src="cardSrc(item)"
              :alt="item.title"
              loading="lazy"
              decoding="async"
              :class="{ show: isLoaded(item) }"
              @load="onImgLoad(item)"
              @error="onImgError(item)"
            />
            <div v-else class="thumb-fail">图挂了<br /><small>点开可看 pixiv 原页</small></div>

            <div class="badges">
              <span v-if="item.r18" class="badge danger">{{ item.ratingLabel }}</span>
              <span v-if="item.ai" class="badge ai">AI</span>
              <span v-if="item.gif" class="badge gif">{{ item.ugoira ? '动图' : 'GIF' }}</span>
            </div>

            <div class="card-actions" @click.stop>
              <button class="mini-btn" :disabled="busy" @click="downloadOne(item)">下载</button>
              <button class="mini-btn" @click="openPixiv(item)">原页</button>
            </div>
          </div>
          <figcaption>
            <div class="title">{{ item.title }}</div>
            <div class="meta">
              <span>{{ item.author || '未知作者' }}</span>
              <span class="mono">#{{ item.pid }}</span>
            </div>
          </figcaption>
        </figure>
      </div>
    </section>

    <el-dialog
      v-model="showViewer"
      :fullscreen="isNarrow"
      width="min(1100px, 96vw)"
      class="viewer-dialog"
      destroy-on-close
    >
      <template #header>
        <div v-if="viewerItem" class="viewer-head">
          <div class="viewer-title">
            <strong>{{ viewerItem.title }}</strong>
            <span class="pg-hint">{{ viewerItem.author }} · {{ viewerItem.width }}×{{ viewerItem.height }}</span>
          </div>
          <span class="viewer-count">{{ viewerIndex + 1 }} / {{ items.length }}</span>
        </div>
      </template>
      <div v-if="viewerItem" class="viewer-body">
        <div class="viewer-stage">
          <img :src="bigSrc(viewerItem)" :alt="viewerItem.title" />
        </div>
        <aside class="viewer-side">
          <div class="side-row">
            <span class="pg-label">分级</span>
            <el-tag :type="ratingTagType(viewerItem.rating)" effect="dark" size="small">
              {{ viewerItem.ratingLabel }}
            </el-tag>
          </div>
          <div class="side-row">
            <span class="pg-label">标签</span>
            <div class="tags">
              <el-tag v-for="t in (viewerItem.tags || []).slice(0, 12)" :key="t" size="small" type="info" effect="plain">{{ t }}</el-tag>
            </div>
          </div>
          <div class="side-row">
            <span class="pg-label">操作</span>
            <div class="side-actions">
              <el-button size="small" :disabled="viewerIndex <= 0" @click="step(-1)">上一张</el-button>
              <el-button size="small" :disabled="viewerIndex >= items.length - 1" @click="step(1)">下一张</el-button>
              <el-button size="small" type="primary" :disabled="busy" @click="downloadOne(viewerItem)">下载</el-button>
              <el-button size="small" @click="openPixiv(viewerItem)">Pixiv 原页</el-button>
            </div>
          </div>
          <div class="side-row">
            <span class="pg-label">直链</span>
            <el-input :model-value="viewerItem.imageUrl" readonly size="small" />
            <el-button text size="small" @click="copyLink(viewerItem)">复制</el-button>
          </div>
        </aside>
      </div>
    </el-dialog>

    <el-drawer v-model="showHistory" title="拉图历史" :size="isNarrow ? '92%' : '420px'">
      <div class="history-actions">
        <el-button size="small" :loading="historyLoading" @click="loadHistory">刷新</el-button>
        <el-button size="small" type="danger" plain @click="clearHistory">清空</el-button>
      </div>
      <div v-loading="historyLoading">
        <div v-for="h in history" :key="h.id" class="history-item">
          <div class="history-top">
            <strong>{{ h.tags || h.keyword || '随机' }}</strong>
            <span class="pg-hint">{{ h.createdAt }}</span>
          </div>
          <div class="pg-hint">
            关键词 {{ h.keyword || '—' }} · 请求 {{ h.requested }} · 扫描 {{ h.scanned }} · 到手 {{ h.returned }} · 分级 {{ h.ratings }}
          </div>
        </div>
        <el-empty v-if="!history.length && !historyLoading" description="还没有记录" />
      </div>
    </el-drawer>

    <el-drawer v-model="showBatches" title="下载记录" :size="isNarrow ? '92%' : '460px'">
      <div class="history-actions">
        <el-button size="small" :loading="batchesLoading" @click="loadBatches">刷新</el-button>
      </div>
      <div v-loading="batchesLoading">
        <div v-for="b in batches" :key="b.batch" class="history-item">
          <div class="history-top">
            <strong>{{ b.batch }}</strong>
            <span class="pg-hint">{{ b.count }} 张 · {{ formatBytes(b.bytes) }}</span>
          </div>
          <div class="dl-dir"><code>{{ b.dir }}</code></div>
          <div class="dl-actions">
            <el-button
              size="small"
              type="success"
              plain
              :loading="openingFolder === b.batch"
              :disabled="!!openingFolder"
              @click="openFolder(b.batch)"
            >打开文件夹</el-button>
            <el-button size="small" @click="copyText(b.dir)">复制目录</el-button>
          </div>
        </div>
        <el-empty v-if="!batches.length && !batchesLoading" description="还没有下载记录" />
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.gallery {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.panel {
  padding: 20px 22px 22px;
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}

.panel-head h2 {
  margin: 0 0 4px;
  font-size: 20px;
}

.panel-head .pg-hint {
  margin: 0;
  max-width: 760px;
}

.head-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 2px;
  justify-content: flex-end;
}

.toolbar {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(0, 1.2fr) minmax(0, 0.7fr);
  gap: 14px;
  align-items: end;
}

.toolbar.second {
  grid-template-columns: repeat(auto-fit, minmax(180px, auto));
  margin-top: 16px;
  justify-content: start;
}

.field {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.inline {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
}

.w-full {
  width: 100%;
}

.actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 18px;
  padding-top: 16px;
  border-top: 1px dashed var(--pg-border);
}

.actions .el-button + .el-button {
  margin-left: 0;
}

.stats {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 18px;
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px dashed var(--pg-border);
  font-size: 13px;
  color: var(--pg-text-dim);
}

.stats b {
  color: var(--pg-text);
}

.warn {
  margin-top: 12px;
}

.dl-card {
  margin-top: 16px;
  padding: 14px 16px;
  border-radius: 12px;
  border: 1px solid rgba(34, 197, 94, 0.35);
  background: rgba(34, 197, 94, 0.08);
}

.dl-head {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 14px;
  align-items: baseline;
  margin-bottom: 8px;
}

.dl-dir {
  margin-bottom: 10px;
}

.dl-dir code {
  display: inline-block;
  max-width: 100%;
  padding: 3px 8px;
  border-radius: 6px;
  background: rgba(0, 0, 0, 0.35);
  font-size: 12px;
  color: #b8f5c8;
  word-break: break-all;
}

.dl-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}

.dl-errors {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
  margin-top: 10px;
}

.results {
  min-height: 200px;
}

.results-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 10px;
}

.empty {
  padding: 70px 20px;
  text-align: center;
}

.empty-icon {
  font-size: 42px;
  margin-bottom: 10px;
}

.empty h3 {
  margin: 0 0 8px;
}

.masonry {
  column-count: 4;
  column-gap: 14px;
}

.card {
  margin: 0 0 14px;
  break-inside: avoid;
  border-radius: 12px;
  overflow: hidden;
  background: var(--pg-panel-solid);
  border: 1px solid var(--pg-border);
  cursor: zoom-in;
  transition: transform 0.18s ease, border-color 0.18s ease, box-shadow 0.18s ease;
}

.card:hover {
  transform: translateY(-3px);
  border-color: rgba(0, 150, 250, 0.5);
  box-shadow: 0 12px 28px rgba(0, 0, 0, 0.45);
}

.thumb {
  position: relative;
  width: 100%;
  background: linear-gradient(135deg, #1b2230, #12161f);
  overflow: hidden;
}

.thumb img {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
  opacity: 0;
  transition: opacity 0.35s ease;
}

.thumb img.show {
  opacity: 1;
}

.shimmer {
  position: absolute;
  inset: 0;
  background: linear-gradient(100deg, #1a2130 30%, #232c40 50%, #1a2130 70%);
  background-size: 220% 100%;
  animation: shimmer 1.4s ease-in-out infinite;
}

@keyframes shimmer {
  0% {
    background-position: 130% 0;
  }
  100% {
    background-position: -30% 0;
  }
}

.thumb-fail {
  display: grid;
  place-items: center;
  height: 100%;
  min-height: 160px;
  font-size: 13px;
  color: var(--pg-text-dim);
  text-align: center;
  line-height: 1.7;
}

.badges {
  position: absolute;
  top: 8px;
  left: 8px;
  display: flex;
  gap: 6px;
}

.badge {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  backdrop-filter: blur(6px);
  font-weight: 600;
  letter-spacing: 0.02em;
}

.badge.danger {
  background: rgba(255, 84, 112, 0.9);
  color: #fff;
}

.badge.ai {
  background: rgba(168, 85, 247, 0.9);
  color: #fff;
}

.badge.gif {
  background: rgba(0, 150, 250, 0.9);
  color: #fff;
}

.card-actions {
  position: absolute;
  right: 8px;
  bottom: 8px;
  display: flex;
  gap: 6px;
  opacity: 0;
  transform: translateY(6px);
  transition: opacity 0.18s ease, transform 0.18s ease;
}

.card:hover .card-actions,
.card:focus-within .card-actions {
  opacity: 1;
  transform: none;
}

.mini-btn {
  appearance: none;
  border: 1px solid var(--pg-border-strong);
  background: rgba(11, 14, 20, 0.72);
  color: var(--pg-text);
  border-radius: 8px;
  padding: 6px 10px;
  font-size: 12px;
  line-height: 1;
  min-height: 30px;
  cursor: pointer;
  backdrop-filter: blur(6px);
  transition: background 0.16s ease, border-color 0.16s ease;
}

.mini-btn:hover:not(:disabled) {
  background: rgba(0, 150, 250, 0.9);
  border-color: transparent;
}

.mini-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

figcaption {
  padding: 9px 11px 11px;
}

.title {
  font-size: 13px;
  line-height: 1.45;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.meta {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  margin-top: 6px;
  font-size: 11px;
  color: var(--pg-text-dim);
}

.mono {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
}

.viewer-dialog :deep(.el-dialog__body) {
  padding-top: 4px;
}

.viewer-head {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  align-items: baseline;
}

.viewer-title {
  min-width: 0;
}

.viewer-title strong {
  display: block;
  font-size: 15px;
  margin-bottom: 2px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.viewer-count {
  font-size: 12px;
  color: var(--pg-text-dim);
  white-space: nowrap;
}

.viewer-body {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 260px;
  gap: 18px;
}

.viewer-stage {
  display: grid;
  place-items: center;
  background: #0a0d13;
  border-radius: 12px;
  min-height: 320px;
  max-height: 70vh;
  overflow: auto;
}

.viewer-stage img {
  max-width: 100%;
  max-height: 70vh;
  display: block;
}

.viewer-side {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.side-row {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.side-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.history-actions {
  display: flex;
  gap: 8px;
  margin-bottom: 14px;
}

.history-item {
  padding: 12px 0;
  border-bottom: 1px solid var(--pg-border);
}

.history-top {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 4px;
}

/* 触摸设备没有 hover，卡片上的操作按钮常显 */
@media (hover: none) {
  .card-actions {
    opacity: 1;
    transform: none;
  }
}

@media (max-width: 1200px) {
  .masonry {
    column-count: 3;
  }
  .toolbar {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 820px) {
  .panel {
    padding: 16px 14px 18px;
  }
  .panel-head {
    flex-direction: column;
    align-items: stretch;
    gap: 10px;
  }
  .head-actions {
    justify-content: flex-start;
    gap: 0;
  }
  .toolbar,
  .toolbar.second {
    grid-template-columns: 1fr;
    gap: 12px;
  }
  .actions {
    flex-direction: column;
    gap: 8px;
  }
  .actions .el-button {
    width: 100%;
    margin-left: 0;
  }
  .masonry {
    column-count: 2;
    column-gap: 10px;
  }
  .card {
    margin-bottom: 10px;
  }
  .stats {
    gap: 6px 12px;
    font-size: 12px;
  }
  .viewer-body {
    grid-template-columns: 1fr;
    gap: 12px;
  }
  .viewer-stage {
    min-height: 180px;
    max-height: 56vh;
  }
  .viewer-stage img {
    max-height: 56vh;
  }
  .viewer-dialog :deep(.el-dialog__header),
  .viewer-dialog :deep(.el-dialog__body) {
    padding-left: 12px;
    padding-right: 12px;
  }
  .mini-btn {
    min-height: 34px;
    padding: 8px 12px;
  }
}

@media (max-width: 380px) {
  .masonry {
    column-count: 1;
  }
}

/* 「＋ 新建」那一项 */
.opt-new {
  color: #67c23a;
}

/* 标签库计数（「库 128」小徽章） */
.tag-total {
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: 999px;
  font-style: normal;
  font-size: 11px;
  font-weight: 500;
  color: #8ecdf8;
  background: rgba(64, 158, 255, 0.14);
  vertical-align: 1px;
}
</style>
