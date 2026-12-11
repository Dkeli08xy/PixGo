<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api, loadTagTree } from '../api/index.js'

defineOptions({ name: 'SettingsView' })

const loading = ref(false)
const saving = ref(false)
const probing = ref(false)
const health = ref(null)
/** health 里的 version，页面一进来就取一次 */
const version = ref('')
const newKeyword = ref('')
const newTag = ref('')

const form = reactive({
  proxyUrl: '',
  pixivCookie: '',
  keywords: [],
  tags: [],
  fetchCount: 10,
  ratings: ['safe'],
  excludeAI: false,
  includeGif: true,
  gifOnly: false,
  gifMaxWidth: 720,
  gifDefaultDelay: 60,
  avoidSeen: true,
  ugoiraMetaTemplate: '',
})

const suggestions = ['初音ミク', 'オリジナル', '女の子', '風景', '猫', 'うごイラ', 'マンガ', 'blue archive']
/** 标签树里已有的标签数，用于提示 */
const tagTotal = ref(0)
let tagTimer = null

/** 标签输入提示：和画廊页共用后端同一棵树（汉字片段 / 拼音 / 首字母 / 假名罗马字） */
function queryTagSuggest(q, cb) {
  const key = String(q || '').trim()
  if (!key) {
    cb(suggestions.map((s) => ({ value: s })))
    return
  }
  clearTimeout(tagTimer)
  tagTimer = setTimeout(async () => {
    try {
      const d = await api.suggestTags(key, 20)
      const list = (d.items || []).map((i) => ({ value: i.tag }))
      if (!list.length) {
        for (const s of suggestions) {
          if (s.toLowerCase().includes(key.toLowerCase())) list.push({ value: s })
        }
      }
      cb(list)
    } catch (e) {
      cb(suggestions.map((s) => ({ value: s })))
    }
  }, 140)
}

function applySettings(s) {
  form.proxyUrl = s.proxyUrl || ''
  form.pixivCookie = s.pixivCookie || ''
  form.keywords = (s.keywords || []).slice()
  form.tags = (s.tags || []).slice()
  form.fetchCount = s.fetchCount || 10
  form.ratings = (s.ratings || ['safe']).slice()
  form.excludeAI = !!s.excludeAI
  form.includeGif = s.includeGif !== false
  form.gifOnly = !!s.gifOnly
  form.gifMaxWidth = s.gifMaxWidth || 720
  form.gifDefaultDelay = s.gifDefaultDelay || 60
  form.avoidSeen = s.avoidSeen !== false
  form.ugoiraMetaTemplate = s.ugoiraMetaTemplate || ''
}

async function load() {
  loading.value = true
  try {
    applySettings(await api.getSettings())
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

async function save() {
  if (!form.ratings.length) {
    ElMessage.warning('至少要勾选一个年龄分级')
    return
  }
  saving.value = true
  try {
    const payload = {
      proxyUrl: form.proxyUrl,
      pixivCookie: form.pixivCookie,
      keywords: form.keywords,
      tags: form.tags,
      fetchCount: form.fetchCount,
      ratings: form.ratings,
      excludeAI: form.excludeAI,
      includeGif: form.includeGif,
      gifOnly: form.gifOnly,
      gifMaxWidth: form.gifMaxWidth,
      gifDefaultDelay: form.gifDefaultDelay,
      avoidSeen: form.avoidSeen,
      ugoiraMetaTemplate: form.ugoiraMetaTemplate,
    }
    const saved = await api.saveSettings(payload)
    applySettings(saved)
    ElMessage.success('设置已保存')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

function addKeyword(kw) {
  const v = String(kw || '').trim()
  if (!v) return
  if (form.keywords.includes(v)) {
    ElMessage.info('已经有了')
    return
  }
  form.keywords.push(v)
  newKeyword.value = ''
}

function removeKeyword(kw) {
  form.keywords = form.keywords.filter((k) => k !== kw)
}

function addTag(tag) {
  const v = String(tag || '').trim().replace(/\s+/g, ' ')
  if (!v) return
  if (form.tags.some((t) => t.toLowerCase() === v.toLowerCase())) {
    ElMessage.info('已经有了')
    return
  }
  if (form.tags.length >= 8) {
    ElMessage.warning('最多 8 个标签')
    return
  }
  form.tags.push(v)
  newTag.value = ''
}

function removeTag(tag) {
  form.tags = form.tags.filter((t) => t !== tag)
}

async function runProbe() {
  probing.value = true
  try {
    health.value = await api.health(true)
    ElMessage.success('诊断完成')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    probing.value = false
  }
}

async function resetSeen() {
  try {
    await ElMessageBox.confirm('清空已推送记录？清空后之前发过的图会重新出现。', '确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    const n = await api.resetSeen()
    ElMessage.success('已清空 ' + n + ' 条')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function purgeDead() {
  try {
    await api.purgeDead()
    ElMessage.success('已清理过期失效记录')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

const probe = computed(() => (health.value && health.value.probe) || null)

function probeText(okKey, msKey) {
  const p = probe.value
  if (!p) return '—'
  if (!p[okKey]) return '不通'
  const ms = p[msKey]
  return ms !== undefined && ms >= 0 ? '正常 ' + ms + ' ms' : '正常'
}

/** 版本号：复用 health 响应里的 version，拿不到就不显示 */
async function loadVersion() {
  try {
    version.value = (await api.health()).version || ''
  } catch {
    version.value = ''
  }
}

onMounted(() => {
  load()
  loadVersion()
  loadTagTree()
    .then((list) => {
      tagTotal.value = list.length
    })
    .catch(() => {})
})
</script>

<template>
  <div class="settings" v-loading="loading">
    <section class="pg-card block">
      <header>
        <h2>拉图默认值</h2>
        <p class="pg-hint">画廊页打开时会用这里的值做初始状态。</p>
      </header>

      <div class="rows">
        <div class="row two">
          <div class="cell">
            <span class="pg-label">一次拉图数量（1–20）</span>
            <el-input-number v-model="form.fetchCount" :min="1" :max="20" controls-position="right" class="w-full" />
            <p class="pg-hint">内置接口单次最多返回 20 条，再大会被限流。</p>
          </div>
          <div class="cell">
            <span class="pg-label">年龄分级</span>
            <el-checkbox-group v-model="form.ratings">
              <el-checkbox-button value="safe">全年龄</el-checkbox-button>
              <el-checkbox-button value="r18">R-18</el-checkbox-button>
              <el-checkbox-button value="r18g">R-18G</el-checkbox-button>
            </el-checkbox-group>
            <p class="pg-hint">只返回勾选的档位，全年龄不会隐含。</p>
          </div>
        </div>

        <div class="row switches">
          <div class="switch">
            <span class="pg-label">AI 图</span>
            <el-switch v-model="form.excludeAI" :active-value="false" :inactive-value="true" active-text="保留" inactive-text="排除" inline-prompt />
          </div>
          <div class="switch">
            <span class="pg-label">动图</span>
            <el-switch v-model="form.includeGif" active-text="拉" inactive-text="不拉" inline-prompt />
          </div>
          <div class="switch">
            <span class="pg-label">只要动图</span>
            <el-switch v-model="form.gifOnly" :disabled="!form.includeGif" active-text="是" inactive-text="否" inline-prompt />
          </div>
          <div class="switch">
            <span class="pg-label">去重</span>
            <el-switch v-model="form.avoidSeen" active-text="不发重复" inactive-text="允许重复" inline-prompt />
          </div>
        </div>
      </div>
    </section>

    <section class="pg-card block">
      <header>
        <h2>关键词</h2>
        <p class="pg-hint">关键词是模糊搜索，和下面的标签互相独立，可以只用一个、也可以叠着用。画廊页留空时从这里随机挑一个。</p>
      </header>

      <div class="kw-box">
        <el-tag
          v-for="k in form.keywords"
          :key="k"
          closable
          size="large"
          effect="dark"
          @close="removeKeyword(k)"
        >{{ k }}</el-tag>
        <span v-if="!form.keywords.length" class="pg-hint">还没有关键词</span>
      </div>

      <div class="kw-add">
        <el-input v-model="newKeyword" placeholder="输入关键词后回车或点添加" @keyup.enter="addKeyword(newKeyword)" />
        <el-button type="primary" @click="addKeyword(newKeyword)">添加</el-button>
      </div>

      <div class="kw-sug">
        <span class="pg-hint">快捷添加：</span>
        <el-button v-for="s in suggestions" :key="s" size="small" text @click="addKeyword(s)">+ {{ s }}</el-button>
      </div>
    </section>

    <section class="pg-card block">
      <header>
        <h2>标签</h2>
        <p class="pg-hint">
          标签是精确匹配，和关键词互相独立。画廊页选多个标签时要求作品「同时包含」这些标签（最多 8 个）。
          都留空就退回到上面的关键词随机。输入时支持中文片段、拼音（chu）、拼音缩写（cy）和假名罗马字。
        </p>
      </header>

      <div class="kw-box">
        <el-tag
          v-for="t in form.tags"
          :key="t"
          closable
          size="large"
          type="primary"
          effect="dark"
          @close="removeTag(t)"
        >{{ t }}</el-tag>
        <span v-if="!form.tags.length" class="pg-hint">还没有标签，画廊页就没得随机了</span>
      </div>

      <div class="kw-add">
        <el-autocomplete
          v-model="newTag"
          :fetch-suggestions="queryTagSuggest"
          :debounce="120"
          :trigger-on-focus="true"
          placeholder="输入标签（中文片段 / 拼音 / 假名都行）"
          @keyup.enter="addTag(newTag)"
          @select="(item) => addTag(item.value)"
        />
        <el-button type="primary" :disabled="form.tags.length >= 8" @click="addTag(newTag)">添加</el-button>
      </div>

      <div class="kw-sug">
        <span class="pg-hint">快捷添加：</span>
        <el-button v-for="s in suggestions" :key="s" size="small" text @click="addTag(s)">+ {{ s }}</el-button>
      </div>
      <p class="pg-hint">
        已选 {{ form.tags.length }} / 8<template v-if="tagTotal">，标签库里已有 {{ tagTotal }} 个（拉图时会自动把新标签收进来）</template>
      </p>
    </section>

    <section class="pg-card block">
      <header>
        <h2>动图（ugoira → GIF）</h2>
        <p class="pg-hint">
          pixiv 的动图是 ugoira（zip 帧序列），后端下载后用 ImageIO 合成 GIF 并缓存。
          它需要访问 pixiv.net 的接口，所以必须配代理；内置接口基本不返回动图。
        </p>
      </header>

      <div class="rows">
        <div class="row three">
          <div class="cell">
            <span class="pg-label">合成宽度上限（px）</span>
            <el-input-number v-model="form.gifMaxWidth" :min="160" :max="1920" :step="80" controls-position="right" class="w-full" />
          </div>
          <div class="cell">
            <span class="pg-label">默认帧延迟（ms）</span>
            <el-input-number v-model="form.gifDefaultDelay" :min="20" :max="1000" :step="10" controls-position="right" class="w-full" />
          </div>
          <div class="cell">
            <span class="pg-label">元信息接口模板</span>
            <el-input v-model="form.ugoiraMetaTemplate" placeholder="https://www.pixiv.net/ajax/illust/{pid}/ugoira_meta?lang=zh" />
          </div>
        </div>
      </div>
    </section>

    <section class="pg-card block">
      <header>
        <h2>网络</h2>
        <p class="pg-hint">直连 pixiv 会超时；配了代理后 pixiv.net 与 i.pximg.net 才能访问。支持 http:// 代理（socks5 不支持）。</p>
      </header>

      <div class="rows">
        <div class="row two">
          <div class="cell">
            <span class="pg-label">HTTP 代理</span>
            <el-input v-model="form.proxyUrl" placeholder="http://127.0.0.1:7890" />
          </div>
          <div class="cell">
            <span class="pg-label">pixiv Cookie（可选）</span>
            <el-input v-model="form.pixivCookie" type="textarea" :rows="2" placeholder="PHPSESSID=...（部分 R-18 需要）" />
          </div>
        </div>
      </div>

      <div class="probe">
        <el-button :loading="probing" @click="runProbe">网络诊断</el-button>
        <template v-if="probe">
          <span class="probe-item">本地存储：<b>{{ health.db ? '正常' : '异常' }}</b></span>
          <span class="probe-item">数据文件：<b>{{ health.schemaReady ? '已就绪' : '未就绪' }}</b></span>
          <span class="probe-item">图片接口：<b>{{ probeText('loliconOk', 'loliconMs') }}</b></span>
          <span class="probe-item">pixiv.net：<b>{{ probeText('pixivOk', 'pixivMs') }}</b></span>
          <span class="probe-item">pixiv.re：<b>{{ probeText('pixivReOk', 'pixivReMs') }}</b></span>
          <span v-if="probe.pixivHint" class="probe-item hint">{{ probe.pixivHint }}</span>
        </template>
      </div>
    </section>

    <section class="pg-card block danger-block">
      <header>
        <h2>数据维护</h2>
        <p class="pg-hint">已推送记录用于去重；失效记录用于跳过取不到的图（带过期时间）。</p>
      </header>
      <div class="danger-actions">
        <el-button @click="resetSeen">清空已推送记录</el-button>
        <el-button @click="purgeDead">清理过期失效记录</el-button>
      </div>
    </section>

    <footer class="savebar">
      <div class="savebar-info">
        <span class="pg-hint">改完记得保存，保存后画廊页重新读取默认值。</span>
        <span v-if="version" class="app-version">PixGo v{{ version }}</span>
      </div>
      <div class="savebar-actions">
        <el-button @click="load">还原</el-button>
        <el-button type="primary" size="large" :loading="saving" @click="save">保存设置</el-button>
      </div>
    </footer>
  </div>
</template>

<style scoped>
.settings {
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding-bottom: 20px;
}

.block {
  padding: 20px 22px;
}

header h2 {
  margin: 0 0 6px;
  font-size: 18px;
}

header p {
  margin: 0 0 16px;
}

.rows {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.row.two {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 18px;
}

.row.three {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 18px;
}

.cell {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.row.switches {
  display: flex;
  flex-wrap: wrap;
  gap: 26px;
}

.switch {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.kw-box {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 14px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.03);
  border: 1px dashed var(--pg-border-strong);
  min-height: 62px;
  align-items: center;
}

.kw-add {
  display: flex;
  gap: 10px;
  margin-top: 12px;
  max-width: 520px;
}

.kw-sug {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  margin-top: 10px;
}

.w-full {
  width: 100%;
}

.probe {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 18px;
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px dashed var(--pg-border);
  font-size: 13px;
  color: var(--pg-text-dim);
}

.probe-item b {
  color: var(--pg-text);
}

.danger-actions {
  display: flex;
  gap: 10px;
}

.savebar {
  position: sticky;
  bottom: 0;
  z-index: 10;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 20px;
  border-radius: var(--pg-radius);
  border: 1px solid var(--pg-border);
  background: rgba(17, 21, 31, 0.92);
  backdrop-filter: blur(12px);
}

.savebar-info {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.app-version {
  font-size: 12px;
  color: var(--pg-text-dim);
}

.savebar-actions {
  display: flex;
  gap: 10px;
}

@media (max-width: 900px) {
  .row.two,
  .row.three {
    grid-template-columns: 1fr;
  }
  .block {
    padding: 16px 14px;
  }
  .kw-add {
    max-width: none;
  }
  .row.switches {
    gap: 16px;
  }
  .danger-actions {
    flex-wrap: wrap;
  }
  .savebar {
    flex-direction: column;
    align-items: stretch;
    padding: 12px 14px;
  }
  .savebar-actions .el-button {
    flex: 1;
  }
}
</style>
