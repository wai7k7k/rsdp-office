<script setup lang="ts">
import type { ZoneObject } from '~/types/office'
import type { MeetingWizardState } from '~/types/meetingWizard'

const props = defineProps<{ zone: ZoneObject }>()
const store = useOfficeStore()
const api = useOfficeApi()
const state = ref<MeetingWizardState | null>(null)
const open = ref(false)
const checking = ref(false)
const starting = ref(false)
const error = ref('')

const answeredCount = computed(() => Object.keys(state.value?.answers || {}).length)
const buttonLabel = computed(() => {
  if (starting.value) return '正在进入…'
  if (state.value?.displayStatus === 'COMPLETED') return '查看项目清单'
  if (state.value?.displayStatus === 'LAYOUT_SELECTION') return '选择布局'
  if (state.value && ['WAITING_SELECTION', 'GENERATED', 'PRODUCT_SELECTION', 'READY_TO_CONFIRM'].includes(state.value.displayStatus)) return '继续选品'
  if (state.value?.status === 'SELECTING' && state.value.displayStatus === 'READY_TO_GENERATE') return '查看并重新生成'
  if (state.value?.review || state.value?.status === 'COMPLETED') return '查看需求核对'
  if (state.value) return '继续向导'
  return '开始向导'
})

function errorMessage(reason: unknown) {
  const value = reason as { data?: { message?: string }; message?: string }
  return value?.data?.message || value?.message || '暂时无法进入会议空间选配向导'
}

async function refresh() {
  if (!store.apiReady || !store.workspaceId || props.zone.zoneType !== 'MEETING_ROOM') return
  checking.value = true
  try {
    state.value = await api.getMeetingWizard(store.workspaceId, props.zone.id)
  } catch {
    state.value = null
  } finally {
    checking.value = false
  }
}

watch(() => [props.zone.id, props.zone.zoneType, store.apiReady], (current, previous) => {
  const zoneChanged = !previous || current[0] !== previous[0] || current[1] !== previous[1]
  if (zoneChanged) {
    open.value = false
    state.value = null
  }
  error.value = ''
  void refresh()
}, { immediate: true })

async function start() {
  if (starting.value) return
  starting.value = true
  error.value = ''
  try {
    if (!store.apiReady) throw new Error('连接正式画布后才能使用会议空间选配向导')
    const canvas = store.schemeCanvasVersion(store.workspaceId)
    state.value = await api.createOrResumeMeetingWizard(store.workspaceId, props.zone.id, {
      baseCanvasRevision: canvas.revision,
      schemeToken: canvas.schemeToken,
    })
    open.value = true
  } catch (reason) {
    error.value = errorMessage(reason)
  } finally {
    starting.value = false
  }
}

function closeWizard(latest: MeetingWizardState) {
  state.value = latest
  open.value = false
  void refresh()
}
</script>

<template>
  <section class="meeting-wizard-entry" data-testid="meeting-wizard-entry" aria-labelledby="meeting-wizard-entry-title">
    <div class="meeting-wizard-entry__heading">
      <span class="meeting-wizard-entry__icon"><AppIcon name="zone" size="6" /></span>
      <span v-if="state" class="meeting-wizard-entry__progress">{{ state.displayStatus === 'COMPLETED' ? '项目清单已生成' : state.displayStatus === 'LAYOUT_SELECTION' ? '布局候选已生成 · 待选择' : ['WAITING_SELECTION', 'GENERATED', 'PRODUCT_SELECTION', 'READY_TO_CONFIRM'].includes(state.displayStatus) ? '布局草稿已保存 · 待选品' : state.review ? '需求核对已保存' : '已有进度 · 已填写 ' + answeredCount + ' 步' }}</span>
    </div>
    <h3 id="meeting-wizard-entry-title">会议空间选配向导</h3>
    <p>按用途、人数和布局偏好，逐步形成适配当前空间的会议方案。</p>
    <div class="meeting-wizard-entry__tags" aria-label="向导特点">
      <span>3～6 步</span><span>可回退重选</span><span>真实规格复核</span>
    </div>
    <button type="button" data-testid="meeting-wizard-start" :disabled="starting || checking || !store.apiReady"
      :title="store.apiReady ? '进入当前空间的会议选配向导' : '连接正式画布后可用'" @click="start">
      <AppIcon name="swatch" size="4" />
      <span>{{ buttonLabel }}</span>
      <AppIcon name="arrow" size="4" />
    </button>
    <p v-if="!store.apiReady" class="meeting-wizard-entry__hint">连接正式画布后可用</p>
    <p v-if="error" class="meeting-wizard-entry__error" role="alert">{{ error }}</p>
  </section>
  <Teleport to="#meeting-wizard-workspace" defer>
    <OfficeCanvasMeetingWizardPanel v-if="open && state" :zone="zone" :initial-state="state" @progress="state = $event" @close="closeWizard" />
  </Teleport>
</template>

<style scoped>
.meeting-wizard-entry {
  margin: 12px;
  padding: 14px;
  border: 1px solid var(--color-accent-line) !important;
  border-radius: 10px !important;
  background: var(--color-accent-tint);
  color: var(--color-ink);
}
.meeting-wizard-entry__heading { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.meeting-wizard-entry__icon {
  display: grid; place-items: center; width: 36px; height: 36px;
  border-radius: 8px !important; background: var(--color-accent); color: #fff;
}
.meeting-wizard-entry__progress { color: var(--color-accent-ink); font-size: 9px; font-weight: 600; }
.meeting-wizard-entry h3 { margin-top: 10px; font-size: 15px; font-weight: 700; }
.meeting-wizard-entry > p { margin-top: 5px; color: var(--color-muted); font-size: 10px; line-height: 1.6; }
.meeting-wizard-entry__tags { display: flex; flex-wrap: wrap; gap: 5px; margin-top: 9px; }
.meeting-wizard-entry__tags span {
  padding: 2px 6px; border: 1px solid var(--color-accent-line) !important;
  border-radius: 4px !important; background: #fff; color: var(--color-accent-ink); font-size: 8px;
}
.meeting-wizard-entry > button {
  display: flex; align-items: center; justify-content: center; gap: 8px;
  width: 100%; margin-top: 12px; padding: 10px 12px;
  border-radius: 6px !important; background: var(--color-accent); color: #fff;
  font-size: 12px; font-weight: 700; transition: background .15s ease;
}
.meeting-wizard-entry > button:hover:not(:disabled) { background: var(--color-accent-ink); }
.meeting-wizard-entry > button:disabled { cursor: not-allowed; opacity: .55; }
.meeting-wizard-entry .meeting-wizard-entry__hint { margin-top: 5px; text-align: center; font-size: 9px; }
.meeting-wizard-entry .meeting-wizard-entry__error { color: #a33f54; }
</style>

