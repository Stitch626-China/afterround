<script setup lang="ts">
/**
 * 模型与绑定：全局默认 + 7 个场景绑定的内联编辑。
 * 所有修改先落本地，点「保存修改」才调用后端；全局默认保存前二次确认。
 * Provider / Model 的增删仍在设置抽屉，避免两处入口语义重叠。
 */
import { computed, onMounted, ref } from 'vue'
import {
  getGlobalSetting,
  listProviders,
  updateGlobalSetting,
  type LlmProvider,
} from '@/api/llm'
import {
  bindSceneModel,
  listSceneBindings,
  unbindSceneModel,
  type LlmScene,
  type SceneBinding,
} from '@/api/jobs'
import { openSettings } from '@/composables/useSettings'

interface SceneDraft {
  providerKey: string
  model: string
}

const providers = ref<LlmProvider[]>([])
const scenes = ref<SceneBinding[]>([])
const globalProviderKey = ref('')
const globalModel = ref('')
const sceneDrafts = ref<Record<string, SceneDraft>>({})
const savedSnapshot = ref('')
const loading = ref(true)
const busy = ref(false)
const error = ref('')
const notice = ref('')

const hasProviders = computed(() => providers.value.length > 0)

function snapshot(): string {
  return JSON.stringify({
    global: [globalProviderKey.value, globalModel.value],
    scenes: sceneDrafts.value,
  })
}

const dirty = computed(() => savedSnapshot.value !== '' && snapshot() !== savedSnapshot.value)

function modelsFor(providerKey: string) {
  const provider = providers.value.find((item) => item.providerKey === providerKey)
  return (provider?.models ?? []).filter((model) => model.enabled)
}

function firstModel(providerKey: string): string {
  return modelsFor(providerKey)[0]?.modelName ?? ''
}

function onGlobalProviderChange(): void {
  globalModel.value = firstModel(globalProviderKey.value)
}

function onSceneProviderChange(scene: string): void {
  const draft = sceneDrafts.value[scene]
  if (!draft) {
    return
  }
  draft.model = draft.providerKey ? firstModel(draft.providerKey) : ''
}

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const [setting, providerList, sceneList] = await Promise.all([
      getGlobalSetting(),
      listProviders(),
      listSceneBindings(),
    ])
    providers.value = providerList
    scenes.value = sceneList
    globalProviderKey.value = setting.defaultProviderKey ?? ''
    globalModel.value = setting.defaultModel ?? ''
    sceneDrafts.value = Object.fromEntries(sceneList.map((scene) => [
      scene.scene,
      { providerKey: scene.providerKey ?? '', model: scene.model ?? '' },
    ]))
    savedSnapshot.value = snapshot()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '模型配置加载失败'
  } finally {
    loading.value = false
  }
}

function effectiveText(scene: LlmScene | null): string {
  if (scene) {
    const draft = sceneDrafts.value[scene]
    if (draft?.providerKey) {
      return draft.model ? `${draft.providerKey} · ${draft.model}` : '未选择模型'
    }
  }
  return globalProviderKey.value
    ? `${globalProviderKey.value} · ${globalModel.value}`
    : '未配置全局默认'
}

const evalScenes = computed(() => [
  { key: 'resume-analysis', label: '简历分析', text: effectiveText('RESUME_ANALYZE') },
  { key: 'jd-parse', label: 'JD 解析', text: effectiveText(null) },
  { key: 'review-analyze', label: '复盘分析', text: effectiveText('REVIEW_ANALYZE') },
])

/** 保存：全局改动需确认；场景留空表示恢复继承全局。 */
async function save(): Promise<void> {
  if (!dirty.value) {
    notice.value = '没有需要保存的修改'
    return
  }
  for (const [scene, draft] of Object.entries(sceneDrafts.value)) {
    if (draft.providerKey && !draft.model) {
      error.value = `场景 ${scene} 已选择 Provider，但未选择模型`
      return
    }
  }

  const original = JSON.parse(savedSnapshot.value) as {
    global: [string, string]
    scenes: Record<string, SceneDraft>
  }
  const globalChanged = original.global[0] !== globalProviderKey.value
    || original.global[1] !== globalModel.value
  if (globalChanged && (!globalProviderKey.value || !globalModel.value)) {
    error.value = '全局默认 Provider 与模型不能为空'
    return
  }
  if (globalChanged
      && !window.confirm('修改全局默认会影响所有未绑定场景，确定保存？')) {
    return
  }

  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    if (globalChanged) {
      await updateGlobalSetting({
        defaultProviderKey: globalProviderKey.value,
        defaultModel: globalModel.value,
      })
    }
    for (const scene of scenes.value) {
      const draft = sceneDrafts.value[scene.scene]
      const before = original.scenes[scene.scene]
      if (!draft || !before) {
        continue
      }
      if (draft.providerKey === before.providerKey && draft.model === before.model) {
        continue
      }
      if (!draft.providerKey) {
        await unbindSceneModel(scene.scene)
      } else {
        await bindSceneModel(scene.scene, draft.providerKey, draft.model)
      }
    }
    notice.value = '模型配置已保存，下一次调用立即生效'
    await load()
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '模型配置保存失败'
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <section class="binding">
    <div class="intro">
      <div>
        <p class="lead">全局默认供未绑定场景使用；场景绑定优先于全局。所有修改点「保存修改」后才生效。</p>
        <p class="meta">Provider / Model 的增删仍在设置抽屉，与设置同步。</p>
      </div>
      <button type="button" class="link" @click="openSettings('model')">去设置管理服务商</button>
    </div>

    <div v-if="error" class="banner danger">{{ error }}</div>
    <div v-else-if="notice" class="banner success">{{ notice }}</div>
    <div v-if="!loading && !hasProviders" class="banner warning">
      还没有可用的 Provider，请先在设置中添加服务商与模型。
    </div>

    <div v-if="loading" class="skeleton">
      <div class="skeleton-row" />
      <div class="skeleton-row" />
    </div>

    <template v-else>
      <section class="panel-card">
        <header class="section-head">
          <div class="section-title">
            <h3>全局默认</h3>
            <span class="section-desc">供所有未绑定场景使用；JD 解析等未枚举场景也跟随全局默认</span>
          </div>
          <span class="status primary">未绑定场景使用</span>
        </header>
        <div class="global-grid">
          <div class="field">
            <span class="field-label">Provider</span>
            <select
              v-model="globalProviderKey"
              class="select"
              aria-label="全局 Provider"
              @change="onGlobalProviderChange"
            >
              <option value="" disabled>选择 Provider</option>
              <option v-for="provider in providers" :key="provider.providerKey" :value="provider.providerKey">
                {{ provider.label }}（{{ provider.providerKey }}）
              </option>
            </select>
          </div>
          <div class="field">
            <span class="field-label">模型</span>
            <select v-model="globalModel" class="select" aria-label="全局模型">
              <option value="" disabled>选择模型</option>
              <option v-for="model in modelsFor(globalProviderKey)" :key="model.modelName" :value="model.modelName">
                {{ model.label || model.modelName }}
              </option>
            </select>
          </div>
        </div>
      </section>

      <section class="panel-card">
        <header class="section-head">
          <div class="section-title">
            <h3>场景绑定</h3>
            <span class="section-desc">为单个业务场景指定专用模型，优先于全局默认</span>
          </div>
          <span class="meta">留空表示继承全局</span>
        </header>
        <ul class="rows">
          <li v-for="scene in scenes" :key="scene.scene" class="row">
            <div class="row-title">
              <strong>{{ scene.label }}</strong>
              <span class="key">{{ scene.scene }}</span>
            </div>
            <div class="row-controls">
              <div class="inline">
                <select
                  class="select"
                  :value="sceneDrafts[scene.scene]?.providerKey ?? ''"
                  :aria-label="`${scene.label} Provider`"
                  @change="(event) => {
                    const target = sceneDrafts[scene.scene]
                    if (target) target.providerKey = (event.target as HTMLSelectElement).value
                    onSceneProviderChange(scene.scene)
                  }"
                >
                  <option value="">继承全局</option>
                  <option v-for="provider in providers" :key="provider.providerKey" :value="provider.providerKey">
                    {{ provider.label }}
                  </option>
                </select>
                <select
                  class="select"
                  :value="sceneDrafts[scene.scene]?.model ?? ''"
                  :disabled="!sceneDrafts[scene.scene]?.providerKey"
                  :aria-label="`${scene.label} 模型`"
                  @change="(event) => {
                    const target = sceneDrafts[scene.scene]
                    if (target) target.model = (event.target as HTMLSelectElement).value
                  }"
                >
                  <option value="" disabled>选择模型</option>
                  <option
                    v-for="model in modelsFor(sceneDrafts[scene.scene]?.providerKey ?? '')"
                    :key="model.modelName"
                    :value="model.modelName"
                  >
                    {{ model.label || model.modelName }}
                  </option>
                </select>
              </div>
              <p class="effective">生效：{{ effectiveText(scene.scene) }}</p>
            </div>
          </li>
        </ul>
      </section>

      <section class="panel-card">
        <header class="section-head">
          <div class="section-title">
            <h3>评测场景生效模型</h3>
            <span class="section-desc">评测场景跟随对应业务场景的生效模型；JD 解析跟随全局默认</span>
          </div>
        </header>
        <div class="table-wrap">
          <table class="table">
            <thead>
              <tr>
                <th>评测场景</th>
                <th>生效模型</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in evalScenes" :key="item.key">
                <td>{{ item.label }}<span class="key">{{ item.key }}</span></td>
                <td class="model-cell">{{ item.text }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <div class="save-bar">
        <span v-if="dirty" class="status warning">有未保存修改</span>
        <span v-else class="status success">已与服务端一致</span>
        <button type="button" class="btn primary" :disabled="busy || !hasProviders" @click="save">
          保存修改
        </button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.binding {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.intro {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 4px;
}

.intro .meta {
  margin-top: 4px;
}

.intro .link {
  flex: 0 0 auto;
  padding-top: 3px;
}

.panel-card {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 22px 24px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-rest);
}

.section-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.section-title {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.section-title h3 {
  margin: 0;
  color: var(--text);
  font-size: var(--fs-h2);
  font-weight: 600;
  letter-spacing: -0.01em;
}

.section-desc {
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.6;
}

.section-head .meta,
.section-head .status {
  flex: 0 0 auto;
  padding-top: 2px;
}

.global-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 16px;
}

.rows {
  list-style: none;
  margin: 0;
  padding: 0;
}

.row {
  display: grid;
  grid-template-columns: 190px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
  padding: 14px 0;
  border-top: 1px solid var(--border);
}

.row:first-child {
  padding-top: 2px;
  border-top: none;
}

.row:last-child {
  padding-bottom: 2px;
}

.row-title {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding-top: 6px;
}

.row-title strong {
  color: var(--text);
  font-size: var(--fs-body);
  font-weight: 600;
}

.key {
  color: var(--text-3);
  font-family: var(--font-mono);
  font-size: var(--fs-sm);
}

.row-title .key {
  margin-left: 0;
}

.inline {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.effective {
  margin: 8px 0 0;
  color: var(--text-3);
  font-size: var(--fs-sm);
  line-height: 1.55;
}

.table-wrap {
  overflow-x: auto;
}

.table th:first-child,
.table td:first-child {
  padding-left: 0;
}

.table th:last-child,
.table td:last-child {
  padding-right: 0;
}

.table td .key {
  margin-left: 8px;
}

.model-cell {
  color: var(--text-2);
  font-variant-numeric: tabular-nums;
}

.save-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding-top: 16px;
  border-top: 1px solid var(--border);
}
</style>
