<script setup lang="ts">
import type { FurnitureObject, ZoneObject } from '~/types/office'
import type { MeetingWizardCard, MeetingWizardGroup, MeetingWizardLayoutCandidate, MeetingWizardOption, MeetingWizardReviewInput, MeetingWizardSelectionSummary, MeetingWizardState, MeetingWizardValidationResult } from '~/types/meetingWizard'

const props = defineProps<{ zone: ZoneObject; initialState: MeetingWizardState }>()
const emit = defineEmits<{ close: [state: MeetingWizardState]; progress: [state: MeetingWizardState] }>()
const api = useOfficeApi()
const store = useOfficeStore()
const state = ref<MeetingWizardState>(JSON.parse(JSON.stringify(props.initialState)))
const busy = ref(false)
const busyLabel = ref('正在保存并读取下一张卡片…')
const error = ref('')
const notice = ref('')
const groups = ref<MeetingWizardGroup[]>([])
const selectionSummary = ref<MeetingWizardSelectionSummary | null>(null)
const showReview = ref(false)
const replaceOffered = ref(false)
const expandedGroupId = ref('')
const config = useRuntimeConfig()
const guidedActive = ref(props.initialState.displayStatus !== 'INVALID' && (['LAYOUT_SELECTION','PRODUCT_SELECTION','COMPLETED'].includes(props.initialState.displayStatus) || !!props.initialState.selectedLayoutId))
const guidedCandidates = ref<MeetingWizardLayoutCandidate[]>([])
const guidedPolicy = ref<'ERROR'|'REPLACE_ZONE'|'REPLACE_WIZARD_LAYOUT'>(props.initialState.existingFurniturePolicy || 'ERROR')
const currentZoneFurniture = computed(() => store.objects.filter((item): item is FurnitureObject =>
  item.kind === 'furniture' && item.zoneId === state.value.zoneId))
const previousWizardFurnitureCount = computed(() => currentZoneFurniture.value.filter(item =>
  !!item.meetingWizard?.wizardId).length)
const showExistingFurnitureChoice = computed(() => currentZoneFurniture.value.length > 0 || replaceOffered.value)
const onlyWizardFurniture = computed(() => currentZoneFurniture.value.length > 0
  && previousWizardFurnitureCount.value === currentZoneFurniture.value.length)

watch(state, latest => {
  emit('progress', latest)
  if (latest.existingFurniturePolicy) guidedPolicy.value = latest.existingFurniturePolicy
}, { deep: true })

const areaLabels: Record<string, string> = { MICRO: '微型', SMALL: '小型', MEDIUM: '中型', LARGE: '大型', SMALL_HALL: '小型厅堂', LARGE_HALL: '大型厅堂' }
const usageLabels: Record<string, string> = { ROUND_TABLE: '圆桌洽谈', FORMAL_MEETING: '正式会议', VIDEO_MEETING: '视频会议', HIGH_TABLE: '高桌讨论' }
const roleLabels: Record<string, string> = {
  MAIN_TABLE: '主桌', HIGH_TABLE: '高桌', VISITOR_CHAIR: '访客椅', MAIN_CHAIR: '主桌会议椅',
  VIDEO_CHAIR: '视频会议椅', BAR_STOOL: '吧凳', OBSERVER_CHAIR: '旁听椅', OBSERVER_DESK_PLACE: '旁听条桌位',
}
const card = computed(() => state.value.currentCard)
const isReview = computed(() => card.value?.type === 'REVIEW')
const invalid = computed(() => state.value.displayStatus === 'INVALID')
const usage = computed(() => state.value.answers?.usage?.optionIds?.[0] || card.value?.usage || '')
const usageLabel = computed(() => card.value?.usageLabel || usageLabels[usage.value] || '会议空间')
const historical = computed(() => !!card.value && card.value.nodeId !== state.value.currentNodeId)
const selectionMode = computed(() => !showReview.value && !invalid.value
  && !guidedActive.value && ['WAITING_SELECTION', 'GENERATED'].includes(state.value.displayStatus))
const finishedGroupCount = computed(() => groups.value.filter(group => group.status !== 'PENDING').length)
const normalOptions = computed(() => card.value?.options?.filter(option => option.id !== 'SYSTEM_PREFERENCE') || [])
const preferenceOption = computed(() => card.value?.options?.find(option => option.id === 'SYSTEM_PREFERENCE'))
const answeredCount = computed(() => Object.keys(state.value.answers || {}).length)
const stepLabel = computed(() => selectionMode.value ? '布局已生成' : isReview.value ? '最后一步' : '第 ' + (answeredCount.value + 1) + ' 步')
const areaText = computed(() => areaLabels[state.value.space?.areaBand] || state.value.space?.areaBand || '待分档')
const baseUrl = config.app.baseURL || '/'

function imageUrl(key?: string) {
  if (!key) return ''
  return baseUrl.replace(/\/$/, '') + '/office/meeting-wizard/v1.3/' + key
}
function selectedOption(nodeId: string) {
  return state.value.answers?.[nodeId]?.optionIds?.[0] || ''
}
function errorMessage(reason: unknown) {
  const value = reason as { data?: { message?: string }; message?: string }
  return value?.data?.message || value?.message || '操作未完成，请稍后重试'
}
function statusCode(reason: unknown) {
  const value = reason as { response?: { status?: number }; statusCode?: number; data?: { code?: number } }
  return value?.response?.status || value?.statusCode || value?.data?.code
}
async function recover(reason: unknown) {
  if (statusCode(reason) === 409) {
    try {
      state.value = await api.getMeetingWizard(state.value.floorId, state.value.zoneId) as MeetingWizardState
      error.value = '向导已在其他页面更新，已加载最新进度，请确认后再操作。'
      return
    } catch { /* Show the original conflict below. */ }
  }
  error.value = errorMessage(reason)
}
async function loadCard(nodeId?: string) {
  if (busy.value) return
  busy.value = true
  busyLabel.value = '正在读取决策卡片…'
  error.value = ''
  notice.value = ''
  showReview.value = true
  try {
    state.value = await api.getMeetingWizard(state.value.floorId, state.value.zoneId, nodeId) as MeetingWizardState
  } catch (reason) {
    error.value = errorMessage(reason)
  } finally {
    busy.value = false
  }
}

async function loadGroups() {
  if (busy.value) return
  busy.value = true
  busyLabel.value = '正在读取当前画布与选品分组…'
  error.value = ''
  try {
    const result = await api.getMeetingWizardGroups(state.value.floorId, state.value.zoneId)
    state.value = result.wizard
    groups.value = result.groups
    selectionSummary.value = result.summary
    showReview.value = false
  } catch (reason) {
    error.value = errorMessage(reason)
    try {
      state.value = await api.getMeetingWizard(state.value.floorId, state.value.zoneId) as MeetingWizardState
    } catch { /* Keep the groups error. */ }
  } finally {
    busy.value = false
  }
}

async function generateLayout(replaceExisting = false, wizardOnly = false) {
  if (busy.value || !state.value.review) return
  busy.value = true
  busyLabel.value = '正在校验真实空间并生成试排布局…'
  error.value = ''
  notice.value = ''
  if (!replaceExisting) replaceOffered.value = false
  try {
    const canvas = store.schemeCanvasVersion(state.value.floorId)
    const result = await api.generateMeetingWizardLayout(state.value.floorId, state.value.zoneId, {
      wizardRevision: state.value.revision,
      canvasRevision: canvas.revision,
      schemeToken: canvas.schemeToken,
      existingFurniturePolicy: replaceExisting ? (wizardOnly ? 'REPLACE_WIZARD_LAYOUT' : 'REPLACE_ZONE') : 'ERROR',
    })
    state.value = result.wizard
    guidedCandidates.value = result.candidates
    guidedPolicy.value = replaceExisting ? (wizardOnly ? 'REPLACE_WIZARD_LAYOUT' : 'REPLACE_ZONE') : 'ERROR'
    guidedActive.value = true
    showReview.value = false
  } catch (reason) {
    const message = errorMessage(reason)
    if (statusCode(reason) === 409 && message.includes('当前空间已有家具')) {
      replaceOffered.value = true
      error.value = message
    } else {
      await recover(reason)
    }
  } finally {
    busy.value = false
  }
}

function viewExistingLayout() {
  replaceOffered.value = false
  emit('close', state.value)
}

async function clearLayoutAndGenerate() {
  await generateLayout(true, onlyWizardFurniture.value)
}

function guidedApplied(result: MeetingWizardValidationResult) {
  store.applyRoomScheme({ canvas: result.canvas, cart: result.cartItems, scheme: null }, state.value.floorId)
  state.value = result.wizard
}
function guidedBack() { guidedActive.value = false; void loadCard('REVIEW') }
function guidedClose(latest: MeetingWizardState) { emit('close', latest) }
function groupStatus(group: MeetingWizardGroup) {
  return { PENDING: '待选品', REUSE: '全部复用', EXCLUDED: '不纳入采购', SELECTED: '已完成选品' }[group.status]
}

onMounted(async () => {
  if (selectionMode.value) void loadGroups()
  if (!guidedActive.value && state.value.review && state.value.status === 'DRAFT') {
    try { const result = await api.getMeetingWizardLayoutCandidates(state.value.floorId, state.value.zoneId); if (result.candidates.length) { guidedCandidates.value = result.candidates; guidedActive.value = true } } catch { /* No saved candidates. */ }
  }
})
function previousNodeId() {
  const ids = state.value.visitedNodeIds || []
  if (isReview.value) return ids[ids.length - 1]
  const index = ids.indexOf(card.value?.nodeId || '')
  return index > 0 ? ids[index - 1] : undefined
}
async function selectOption(option: MeetingWizardOption) {
  if (!card.value || busy.value || invalid.value) return
  busy.value = true
  busyLabel.value = '正在保存并读取下一张卡片…'
  error.value = ''
  notice.value = ''
  try {
    state.value = await api.saveMeetingWizardAnswer(state.value.floorId, state.value.zoneId, card.value.nodeId, {
      wizardRevision: state.value.revision,
      optionIds: [option.id],
    })
  } catch (reason) {
    await recover(reason)
  } finally {
    busy.value = false
  }
}

const reviewForm = reactive<MeetingWizardReviewInput>({ normalAttendees: 2, peakAttendees: 2, siteNotes: '', budget: { mode: 'NONE' } })
const purchase = reactive<Record<string, boolean>>({})
const reuse = reactive<Record<string, { qty: number; confirmed: boolean }>>({})
const expectedRoles = computed(() => {
  if (!isReview.value) return []
  const rolesByUsage: Record<string, string[]> = {
    ROUND_TABLE: ['MAIN_TABLE', 'VISITOR_CHAIR'], FORMAL_MEETING: ['MAIN_TABLE', 'MAIN_CHAIR'],
    VIDEO_MEETING: ['MAIN_TABLE', 'VIDEO_CHAIR'], HIGH_TABLE: ['HIGH_TABLE', 'BAR_STOOL'],
  }
  const roles = [...(rolesByUsage[usage.value] || [])]
  if (card.value?.standingOnly) return roles.filter(role => role !== 'BAR_STOOL')
  if (card.value?.observerMode === 'CHAIRS' || card.value?.observerMode === 'CHAIRS_WITH_DESKS') roles.push('OBSERVER_CHAIR')
  if (card.value?.observerMode === 'CHAIRS_WITH_DESKS') roles.push('OBSERVER_DESK_PLACE')
  return roles
})
function resetReview() {
  if (!isReview.value) return
  const existing = state.value.review?.reviewInput
  const fallback = state.value.space.areaBand === 'MICRO' ? 2 : state.value.space.areaBand === 'SMALL' ? 4 : 8
  const peak = existing?.peakAttendees ?? Math.max(1, props.zone.seats || fallback)
  reviewForm.normalAttendees = existing?.normalAttendees ?? peak
  reviewForm.peakAttendees = peak
  reviewForm.localVideoAttendees = existing?.localVideoAttendees ?? peak
  reviewForm.seatedAttendees = existing?.seatedAttendees ?? (card.value?.standingOnly ? 0 : peak)
  reviewForm.observerAttendees = existing?.observerAttendees ?? 0
  reviewForm.observerDeskAttendees = existing?.observerDeskAttendees ?? 0
  reviewForm.siteNotes = existing?.siteNotes || ''
  reviewForm.budget = existing?.budget || { mode: 'NONE' }
  reviewForm.delivery = existing?.delivery
  for (const role of expectedRoles.value) {
    const oldRole = state.value.review?.roles?.find(item => item.roleCode === role)
    purchase[role] = oldRole?.purchaseIncluded ?? true
    const oldReuse = existing?.reuseItems?.filter(item => item.roleCode === role) || []
    reuse[role] = {
      qty: oldReuse.reduce((sum, item) => sum + item.qty, 0),
      confirmed: oldReuse.length > 0 && oldReuse.every(item => item.dimensionsConfirmed),
    }
  }
}
watch(() => [state.value.currentCard?.nodeId, state.value.currentNodeId, state.value.revision,
  state.value.currentCard?.observerMode, state.value.currentCard?.standingOnly], resetReview, { immediate: true })

async function saveReview() {
  if (busy.value || !isReview.value) return
  busy.value = true
  busyLabel.value = '正在保存需求核对并计算数量…'
  error.value = ''
  notice.value = ''
  try {
    const input: MeetingWizardReviewInput = {
      normalAttendees: Number(reviewForm.normalAttendees),
      peakAttendees: Number(reviewForm.peakAttendees),
      purchaseRoles: expectedRoles.value.filter(role => purchase[role]),
      reuseItems: expectedRoles.value.filter(role => Number(reuse[role]?.qty) > 0).map(role => ({
        reuseKey: 'reuse-' + role.toLowerCase().replaceAll('_', '-'), roleCode: role,
        qty: Number(reuse[role].qty), dimensionsConfirmed: !!reuse[role].confirmed,
      })),
      siteNotes: reviewForm.siteNotes?.trim() || '',
      budget: reviewForm.budget || { mode: 'NONE' },
      delivery: reviewForm.delivery,
    }
    if (usage.value === 'VIDEO_MEETING') input.localVideoAttendees = Number(reviewForm.localVideoAttendees)
    if (usage.value === 'HIGH_TABLE') input.seatedAttendees = Number(reviewForm.seatedAttendees)
    if (card.value?.observerMode === 'CHAIRS' || card.value?.observerMode === 'CHAIRS_WITH_DESKS') {
      input.observerAttendees = Number(reviewForm.observerAttendees)
    }
    if (card.value?.observerMode === 'CHAIRS_WITH_DESKS') input.observerDeskAttendees = Number(reviewForm.observerDeskAttendees)
    state.value = await api.saveMeetingWizardReview(state.value.floorId, state.value.zoneId, {
      wizardRevision: state.value.revision, reviewInput: input,
    })
    notice.value = '需求核对已保存，现在可以生成当前空间的试排布局。'
  } catch (reason) {
    await recover(reason)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <OfficeCanvasMeetingWizardGuidedFlow v-if="guidedActive" :initial-state="state" :initial-candidates="guidedCandidates" :existing-furniture-policy="guidedPolicy" @back="guidedBack" @close="guidedClose" @applied="guidedApplied" @progress="state = $event" />
  <section v-else class="meeting-wizard-panel" data-testid="meeting-wizard-panel" aria-label="会议空间选配向导">
    <header class="wizard-topbar">
      <div class="wizard-space">
        <strong>会议室 <span>/</span> {{ areaText }}</strong>
        <span>{{ state.space.areaSquareMeters }} ㎡ · 当前空间 {{ Math.round(zone.w) }} × {{ Math.round(zone.h) }} mm</span>
      </div>
      <div class="wizard-actions">
        <button type="button" :disabled="busy || (!selectionMode && !previousNodeId())" @click="selectionMode ? loadCard('REVIEW') : loadCard(previousNodeId())">
          {{ selectionMode ? '返回需求核对' : '返回上一步' }}
        </button>
        <button type="button" :disabled="busy || card?.nodeId === 'usage'" @click="loadCard('usage')">本档用途</button>
        <button type="button" data-testid="meeting-wizard-close" :disabled="busy" @click="emit('close', state)">退出向导</button>
      </div>
    </header>

    <div class="wizard-scroll">
      <div class="wizard-progress">
        <span>{{ stepLabel }} · {{ selectionMode ? '家具分组选品' : card?.stepType === '主要用途' ? '使用方式' : card?.stepType }}</span>
        <span>规则 {{ state.ruleVersion }}</span>
      </div>
      <div v-if="historical" class="wizard-history" role="status">
        <span>正在查看已填写卡片，修改后会重新确认不兼容的后续答案。</span>
        <button type="button" :disabled="busy" @click="loadCard()">返回当前进度</button>
      </div>
      <div v-if="busy" class="wizard-busy" role="status">{{ busyLabel }}</div>
      <div v-if="error" class="wizard-error" role="alert">{{ error }}</div>
      <div v-if="notice" class="wizard-notice" role="status">{{ notice }}</div>
      <div v-for="issue in state.issues" :key="issue.code" class="wizard-issue" :class="'wizard-issue--' + issue.severity" role="status">{{ issue.message }}</div>

      <div v-if="invalid" class="wizard-invalid">
        <AppIcon name="warning" size="7" />
        <h2>当前空间需要重新核对</h2>
        <p>旧答案仍已保留，但空间几何或现场条件已经变化，不能继续生成当前方案。</p>
        <button type="button" @click="emit('close', state)">返回自动布局</button>
      </div>

      <section v-else-if="selectionMode" class="wizard-selection" data-testid="meeting-wizard-groups">
        <div class="wizard-selection__heading">
          <div>
            <p class="wizard-breadcrumb">{{ usageLabel }} / 试排与选品</p>
            <h2>按家具组继续选品</h2>
            <p>试排已写入正式画布。这里显示的是需求与预留占地，尚未匹配真实商品。</p>
          </div>
          <div class="wizard-selection__progress">
            <strong>{{ finishedGroupCount }}/{{ groups.length }}</strong><span>家具组无需再选或已完成</span>
          </div>
        </div>
        <div v-if="selectionSummary" class="wizard-selection__totals">
          <span>总需求 <b>{{ selectionSummary.requiredCount }}</b></span>
          <span>净新增 <b>{{ selectionSummary.purchaseCount }}</b></span>
          <span>已选数量 <b>{{ selectionSummary.selectedCount }}</b></span>
        </div>
        <div class="wizard-group-grid">
          <article v-for="group in groups" :key="group.groupId" class="wizard-group" :data-status="group.status">
            <div class="wizard-group__top">
              <span class="wizard-group__icon"><AppIcon :name="group.roleCode.includes('CHAIR') || group.roleCode === 'BAR_STOOL' ? 'user' : 'zone'" size="5" /></span>
              <span class="wizard-group__status">{{ groupStatus(group) }}</span>
            </div>
            <h3>{{ group.name }}</h3>
            <div class="wizard-group__counts">
              <span>需求 <b>{{ group.requiredCount }}</b></span>
              <span>复用 <b>{{ group.reuseCount }}</b></span>
              <span>净新增 <b>{{ group.purchaseCount }}</b></span>
            </div>
            <p v-if="group.reservedFootprint" class="wizard-group__size">
              预留 {{ Math.round(group.reservedFootprint.widthMm) }} × {{ Math.round(group.reservedFootprint.depthMm) }} mm
              <small>{{ group.reservedFootprint.name }} · 非 SKU</small>
            </p>
            <p v-else class="wizard-group__size">当前需求为 0，不生成预留家具。</p>
            <button type="button" class="wizard-group__detail" @click="expandedGroupId = expandedGroupId === group.groupId ? '' : group.groupId">
              {{ expandedGroupId === group.groupId ? '收起约束' : '查看约束与进度' }}
              <AppIcon name="arrow" size="4" />
            </button>
            <div v-if="expandedGroupId === group.groupId" class="wizard-group__detail-body">
              <span>画布模块 {{ group.moduleIds.length }} 个 · 已选 {{ group.selectedCount }} 个</span>
              <span v-if="group.hardConstraintFingerprint">约束指纹 {{ group.hardConstraintFingerprint.slice(0, 12) }}</span>
              <p>真实 SKU 候选、商品绑定与采购清单将在后续 W07～W10 接入。</p>
            </div>
          </article>
        </div>
        <div class="wizard-selection__footer">
          <p>每次打开分组都会核对当前画布。若本次生成的家具被改动，需要先恢复或重新生成。</p>
          <button type="button" data-testid="meeting-wizard-view-canvas" @click="emit('close', state)">返回画布查看试排</button>
        </div>
      </section>

      <template v-else-if="card">
        <section v-if="!isReview" class="wizard-choice">
          <p class="wizard-breadcrumb">{{ card.nodeId === 'usage' ? '使用方式' : usageLabel + ' / ' + card.title }}</p>
          <h2>{{ card.question || card.title }}</h2>
          <p class="wizard-intro">{{ card.intro }}</p>
          <div class="wizard-options" :data-count="normalOptions.length">
            <button v-for="option in normalOptions" :key="option.id" type="button" class="wizard-option"
              :class="{ 'wizard-option--selected': selectedOption(card.nodeId) === option.id }"
              :aria-pressed="selectedOption(card.nodeId) === option.id" :disabled="busy" @click="selectOption(option)">
              <span class="wizard-option__image"><img :src="imageUrl(option.imageKey)" :alt="option.label" loading="lazy"></span>
              <span class="wizard-option__body">
                <strong>{{ option.label }}</strong>
                <span>{{ option.description }}</span>
                <small>{{ option.referenceLabel || '形式参考' }}<AppIcon name="arrow" size="4" /></small>
              </span>
            </button>
          </div>
          <div v-if="card.trialHint" class="wizard-trial"><strong>首轮试排</strong><span>{{ card.trialHint }}</span></div>
          <button v-if="preferenceOption" type="button" class="wizard-preference" :disabled="busy" @click="selectOption(preferenceOption)">
            {{ preferenceOption.displayLabel || preferenceOption.label }}
          </button>
        </section>

        <section v-else class="wizard-review" data-testid="meeting-wizard-review">
          <p class="wizard-breadcrumb">{{ usageLabel }} / 需求核对</p>
          <h2>{{ card.question }}</h2>
          <p class="wizard-intro">{{ card.intro }}</p>
          <div class="wizard-review__grid">
            <article class="wizard-review__summary">
              <img :src="imageUrl(card.imageKey)" :alt="usageLabel">
              <strong>{{ usageLabel }}</strong>
              <small>{{ card.referenceLabel }}</small>
            </article>
            <div class="wizard-review__form">
              <h3>请确认</h3>
              <ol class="wizard-review__questions"><li v-for="question in card.questions" :key="question">{{ question }}</li></ol>
              <div class="wizard-fields">
                <label>常态使用人数<input v-model.number="reviewForm.normalAttendees" type="number" min="0" step="1" data-testid="wizard-normal-attendees"></label>
                <label>峰值同时使用人数<input v-model.number="reviewForm.peakAttendees" type="number" min="1" step="1" data-testid="wizard-peak-attendees"></label>
                <label v-if="usage === 'VIDEO_MEETING'">本地视频用桌人数<input v-model.number="reviewForm.localVideoAttendees" type="number" min="0" step="1"></label>
                <label v-if="usage === 'HIGH_TABLE' && !card.standingOnly">同时需要坐席人数<input v-model.number="reviewForm.seatedAttendees" type="number" min="0" step="1"></label>
                <label v-if="card.observerMode === 'CHAIRS' || card.observerMode === 'CHAIRS_WITH_DESKS'">额外旁听人数<input v-model.number="reviewForm.observerAttendees" type="number" min="1" step="1"></label>
                <label v-if="card.observerMode === 'CHAIRS_WITH_DESKS'">需要完整桌面的旁听人数<input v-model.number="reviewForm.observerDeskAttendees" type="number" min="0" step="1"></label>
              </div>
              <p v-if="card.standingOnly" class="wizard-standing">已选全程站谈，吧凳需求及净新增数量均为 0。</p>
              <div class="wizard-procurement">
                <h4>采购范围与原家具复用</h4>
                <p>复用家具只有确认实际规格后，才计入可复用数量。</p>
                <div v-for="role in expectedRoles" :key="role" class="wizard-reuse-row">
                  <label class="wizard-purchase"><input v-model="purchase[role]" type="checkbox"> {{ roleLabels[role] || role }}纳入采购</label>
                  <label>原家具数量<input v-model.number="reuse[role].qty" type="number" min="0" step="1"></label>
                  <label class="wizard-purchase"><input v-model="reuse[role].confirmed" type="checkbox" :disabled="!reuse[role].qty"> 规格已确认</label>
                </div>
              </div>
              <label class="wizard-site-notes">现场条件、门扇、通道及保留家具补充
                <textarea v-model="reviewForm.siteNotes" rows="3" placeholder="例如：门从东侧开启，保留两把现有网背椅，桌侧需要留出过线位置。"></textarea>
              </label>
              <div v-if="card.trialHint" class="wizard-trial"><strong>试排参考</strong><span>{{ card.trialHint }}</span></div>
              <button type="button" class="wizard-save-review" data-testid="wizard-save-review" :disabled="busy" @click="saveReview">
                {{ state.review ? '更新需求核对' : '保存需求核对' }}
              </button>
            </div>
          </div>

          <div v-if="state.review?.roles?.length" class="wizard-review-results" data-testid="wizard-review-results">
            <div class="wizard-review-results__heading"><h3>服务端计算的需求数量</h3><span>数量已保存，待生成空间试排</span></div>
            <div class="wizard-role-table" role="table" aria-label="需求数量">
              <div class="wizard-role-row wizard-role-row--head" role="row"><span>家具角色</span><span>需求</span><span>确认复用</span><span>净新增</span></div>
              <div v-for="role in state.review.roles" :key="role.roleCode" class="wizard-role-row" role="row">
                <strong>{{ roleLabels[role.roleCode] || role.roleCode }}</strong><span>{{ role.demandQty }}</span><span>{{ role.reuseQty }}</span><b>{{ role.netQty }}</b>
              </div>
            </div>
            <p v-if="!state.review.roles.some(role => role.purchaseIncluded)">当前未选择纳入采购的家具角色，净新增数量均为 0。</p>
          </div>
          <div v-if="state.review && !historical && showExistingFurnitureChoice" class="wizard-replace" data-testid="wizard-existing-layout-choice">
            <strong v-if="currentZoneFurniture.length">当前空间已有布局（{{ currentZoneFurniture.length }} 件家具）</strong>
            <strong v-else>当前空间已有家具，需要确认处理方式</strong>
            <p>你可以先返回画布查看，也可以明确清除本空间现有布局后生成新候选。清除范围仅限当前空间，其他空间不受影响；新方案最终确认前，现有布局仍会保留。</p>
            <div class="wizard-replace__actions">
              <button type="button" class="wizard-replace__secondary" data-testid="wizard-view-existing-layout" :disabled="busy" @click="viewExistingLayout">返回查看现有布局</button>
              <button type="button" data-testid="wizard-clear-layout-generate" :disabled="busy || state.displayStatus === 'NEEDS_INFO'" @click="clearLayoutAndGenerate">直接清除布局并生成新布局</button>
            </div>
          </div>
          <div v-else-if="state.review && !historical" class="wizard-generate">
            <div>
              <strong>下一步：生成布局并进入分组选品</strong>
              <p>按已保存的需求生成真实家具预留，并校验空间、障碍、通道与重叠。修改上方表单后请先保存。</p>
            </div>
            <button type="button" data-testid="wizard-generate-layout" :disabled="busy || state.displayStatus === 'NEEDS_INFO'" @click="generateLayout(false)">
              {{ state.status === 'DRAFT' ? '生成布局方案' : '重新生成布局候选' }}
            </button>
          </div>

          <div class="wizard-match-note"><strong>推荐商品前</strong><p>{{ card.matchNote }}</p></div>
        </section>
      </template>
    </div>
    <footer class="wizard-footer">
      <span>{{ selectionMode ? '当前仅完成试排与分组，真实商品候选尚未接入。' : '选项图用于确认形式与偏好。完成问答并核验适配后，再匹配真实商品。' }}</span>
      <span v-if="card?.sourcePage">V1.3 · 原资料第 {{ card.sourcePage }} 页</span>
    </footer>
  </section>
</template>

<style scoped>
.meeting-wizard-panel { display: flex; container-type: inline-size; flex-direction: column; width: 100%; height: 100%; pointer-events: auto; background: #f7f7f9; color: var(--color-ink); }
.wizard-topbar { display: flex; flex: none; align-items: center; justify-content: space-between; gap: 16px; padding: 16px 22px; border-bottom: 1px solid var(--color-line); background: #fff; }
.wizard-space { display: flex; min-width: 0; align-items: baseline; gap: 16px; }
.wizard-space strong { flex: none; color: var(--color-accent-ink); font-size: 16px; }
.wizard-space strong span { margin: 0 4px; color: var(--color-muted); }
.wizard-space > span { overflow: hidden; color: var(--color-muted); font-size: 11px; text-overflow: ellipsis; white-space: nowrap; }
.wizard-actions { display: flex; flex: none; gap: 7px; }
.wizard-actions button { padding: 6px 10px; border: 1px solid var(--color-line) !important; border-radius: 5px !important; background: #fff; color: var(--color-muted); font-size: 10px; }
.wizard-actions button:hover:not(:disabled) { border-color: var(--color-accent-line) !important; color: var(--color-accent-ink); }
.wizard-actions button:disabled { opacity: .4; }
.wizard-scroll { min-height: 0; flex: 1; overflow-y: auto; padding: 18px 24px 28px; }
.wizard-progress { display: flex; justify-content: space-between; margin-bottom: 14px; color: var(--color-muted); font-size: 10px; }
.wizard-history, .wizard-busy, .wizard-error, .wizard-notice, .wizard-issue { margin-bottom: 10px; padding: 9px 12px; border-radius: 6px !important; font-size: 11px; line-height: 1.6; }
.wizard-history { display: flex; align-items: center; justify-content: space-between; gap: 12px; background: var(--color-accent-tint); color: var(--color-accent-ink); }
.wizard-history button { flex: none; text-decoration: underline; }
.wizard-busy { background: var(--color-accent-tint); color: var(--color-accent-ink); }
.wizard-error { background: #fff0f2; color: #a33f54; }
.wizard-notice { background: #edf7f3; color: #276b55; }
.wizard-issue { background: #fff8e8; color: #866226; }
.wizard-issue--BLOCKER { background: #fff0f2; color: #a33f54; }
.wizard-breadcrumb { margin-bottom: 7px; color: var(--color-accent-ink); font-size: 11px; font-weight: 700; }
.wizard-choice h2, .wizard-review > h2 { margin: 0; font-size: clamp(22px, 2.5vw, 32px); line-height: 1.25; letter-spacing: -.02em; }
.wizard-intro { margin-top: 8px; color: var(--color-muted); font-size: 12px; line-height: 1.65; }
.wizard-options { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 16px; margin-top: 20px; }
.wizard-options[data-count="1"] { grid-template-columns: minmax(0, 480px); }
.wizard-options[data-count="2"] { grid-template-columns: repeat(2, minmax(0, 1fr)); max-width: 940px; }
.wizard-options[data-count="4"] { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.wizard-option { overflow: hidden; padding: 0; border: 1px solid var(--color-line) !important; border-radius: 9px !important; background: #fff; text-align: left; transition: border-color .15s ease, background .15s ease; }
.wizard-option:hover:not(:disabled) { border-color: var(--color-accent) !important; }
.wizard-option--selected { border-color: var(--color-accent) !important; background: var(--color-accent-tint); }
.wizard-option__image { display: block; aspect-ratio: 1.65; overflow: hidden; background: #f1f1f3; }
.wizard-option__image img { width: 100%; height: 100%; object-fit: contain; }
.wizard-option__body { display: flex; min-height: 150px; flex-direction: column; padding: 15px 16px 12px; }
.wizard-option__body strong { font-size: 17px; }
.wizard-option__body > span { margin-top: 7px; color: var(--color-muted); font-size: 11px; line-height: 1.65; }
.wizard-option__body small { display: flex; align-items: center; justify-content: space-between; margin-top: auto; padding-top: 18px; color: var(--color-muted); font-size: 9px; }
.wizard-option--selected .wizard-option__body small { color: var(--color-accent-ink); }
.wizard-trial { display: flex; gap: 22px; margin-top: 18px; color: var(--color-muted); font-size: 11px; line-height: 1.6; }
.wizard-trial strong { flex: none; color: var(--color-accent-ink); }
.wizard-preference { margin-top: 18px; padding: 7px 13px; border: 1px solid var(--color-accent-line) !important; border-radius: 5px !important; background: #fff; color: var(--color-accent-ink); font-size: 10px; }
.wizard-preference:hover:not(:disabled) { background: var(--color-accent-tint); }
.wizard-footer { display: flex; flex: none; justify-content: space-between; gap: 16px; padding: 10px 22px; border-top: 1px solid var(--color-line); background: #fff; color: var(--color-muted); font-size: 9px; }
.wizard-invalid { max-width: 560px; margin: 60px auto; padding: 30px; border: 1px solid var(--color-line) !important; background: #fff; text-align: center; }
.wizard-invalid svg { color: #a33f54; }
.wizard-invalid h2 { margin-top: 12px; font-size: 22px; }
.wizard-invalid p { margin-top: 8px; color: var(--color-muted); font-size: 12px; line-height: 1.7; }
.wizard-invalid button { margin-top: 16px; padding: 8px 14px; border-radius: 5px !important; background: var(--color-accent); color: #fff; }
.wizard-review__grid { display: grid; grid-template-columns: minmax(220px, 300px) minmax(0, 1fr); gap: 24px; margin-top: 20px; }
.wizard-review__summary { align-self: start; overflow: hidden; border: 1px solid var(--color-line) !important; border-radius: 8px !important; background: #fff; }
.wizard-review__summary img { width: 100%; aspect-ratio: 1.3; object-fit: contain; background: #f1f1f3; }
.wizard-review__summary strong, .wizard-review__summary small { display: block; padding: 0 14px; }
.wizard-review__summary strong { padding-top: 13px; font-size: 16px; }
.wizard-review__summary small { padding-top: 20px; padding-bottom: 12px; color: var(--color-muted); font-size: 9px; }
.wizard-review__form { min-width: 0; }
.wizard-review__form h3 { color: var(--color-accent-ink); font-size: 13px; }
.wizard-review__questions { margin: 8px 0 16px; padding-left: 18px; color: var(--color-muted); font-size: 11px; line-height: 1.8; }
.wizard-fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px 14px; }
.wizard-fields label, .wizard-site-notes { display: flex; flex-direction: column; gap: 5px; color: var(--color-muted); font-size: 10px; }
.wizard-fields input, .wizard-site-notes textarea { width: 100%; padding: 7px 9px; border: 1px solid var(--color-line) !important; border-radius: 4px !important; background: #fff; color: var(--color-ink); font-size: 12px; }
.wizard-standing { margin-top: 10px; padding: 8px 10px; background: var(--color-accent-tint); color: var(--color-accent-ink); font-size: 10px; }
.wizard-procurement { margin-top: 18px; padding-top: 14px; border-top: 1px solid var(--color-line); }
.wizard-procurement h4 { font-size: 12px; }
.wizard-procurement > p { margin-top: 4px; color: var(--color-muted); font-size: 9px; }
.wizard-reuse-row { display: grid; grid-template-columns: minmax(130px, 1fr) 110px minmax(105px, .7fr); align-items: end; gap: 10px; margin-top: 10px; }
.wizard-reuse-row > label:not(.wizard-purchase) { display: flex; flex-direction: column; gap: 4px; color: var(--color-muted); font-size: 9px; }
.wizard-reuse-row input[type="number"] { width: 100%; padding: 6px; border: 1px solid var(--color-line) !important; background: #fff; }
.wizard-purchase { display: flex; align-items: center; gap: 5px; min-height: 30px; color: var(--color-ink); font-size: 10px; }
.wizard-purchase input { accent-color: var(--color-accent); }
.wizard-site-notes { margin-top: 16px; }
.wizard-site-notes textarea { resize: vertical; line-height: 1.6; }
.wizard-save-review { margin-top: 16px; padding: 9px 18px; border-radius: 5px !important; background: var(--color-accent); color: #fff; font-size: 12px; font-weight: 700; }
.wizard-save-review:hover:not(:disabled) { background: var(--color-accent-ink); }
.wizard-generate { display: flex; align-items: center; justify-content: space-between; gap: 18px; margin-top: 14px; padding: 16px; border: 1px solid var(--color-accent-line) !important; border-radius: 8px !important; background: var(--color-accent-tint); }
.wizard-generate strong { color: var(--color-accent-ink); font-size: 13px; }
.wizard-generate p { max-width: 600px; margin-top: 5px; color: var(--color-muted); font-size: 10px; line-height: 1.6; }
.wizard-generate button, .wizard-replace button, .wizard-selection__footer button { flex: none; padding: 10px 18px; border-radius: 5px !important; background: var(--color-accent); color: #fff; font-size: 12px; font-weight: 700; }
.wizard-generate button:hover:not(:disabled), .wizard-selection__footer button:hover { background: var(--color-accent-ink); }
.wizard-generate button:disabled { cursor: not-allowed; opacity: .5; }
.wizard-replace { margin-top: 12px; padding: 14px 16px; border: 1px solid #d7a849 !important; border-radius: 7px !important; background: #fff9e9; }
.wizard-replace strong { color: #8a5a12; font-size: 12px; }
.wizard-replace p { margin: 5px 0 12px; color: #795f35; font-size: 10px; line-height: 1.6; }
.wizard-replace button { background: #9a681c; }
.wizard-replace__actions { display: flex; flex-wrap: wrap; gap: 10px; }
.wizard-replace button.wizard-replace__secondary { border: 1px solid #c7a96d !important; background: #fff; color: #795f35; }
.wizard-selection__heading { display: flex; align-items: flex-start; justify-content: space-between; gap: 24px; padding: 20px; border: 1px solid var(--color-accent-line) !important; border-radius: 9px !important; background: linear-gradient(135deg, #fff, var(--color-accent-tint)); }
.wizard-selection__heading h2 { margin-top: 5px; font-size: 22px; }
.wizard-selection__heading > div:first-child > p:last-child { margin-top: 8px; color: var(--color-muted); font-size: 11px; line-height: 1.65; }
.wizard-selection__progress { flex: none; min-width: 130px; padding: 12px 16px; border-radius: 7px !important; background: #fff; text-align: center; }
.wizard-selection__progress strong { display: block; color: var(--color-accent-ink); font-size: 24px; }
.wizard-selection__progress span { color: var(--color-muted); font-size: 9px; }
.wizard-selection__totals { display: flex; gap: 28px; margin-top: 14px; padding: 12px 16px; border: 1px solid var(--color-line) !important; border-radius: 7px !important; background: #fff; color: var(--color-muted); font-size: 11px; }
.wizard-selection__totals b { margin-left: 5px; color: var(--color-accent-ink); font-size: 15px; }
.wizard-group-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; margin-top: 14px; }
.wizard-group { padding: 16px; border: 1px solid var(--color-line) !important; border-radius: 8px !important; background: #fff; }
.wizard-group[data-status="PENDING"] { border-color: var(--color-accent-line) !important; }
.wizard-group__top { display: flex; align-items: center; justify-content: space-between; }
.wizard-group__icon { display: grid; place-items: center; width: 34px; height: 34px; border-radius: 7px !important; background: var(--color-accent-tint); color: var(--color-accent); }
.wizard-group__status { padding: 3px 8px; border-radius: 4px !important; background: var(--color-accent-tint); color: var(--color-accent-ink); font-size: 9px; font-weight: 700; }
.wizard-group[data-status="REUSE"] .wizard-group__status, .wizard-group[data-status="SELECTED"] .wizard-group__status { background: #edf8f0; color: #317348; }
.wizard-group[data-status="EXCLUDED"] .wizard-group__status { background: #f1f1f3; color: var(--color-muted); }
.wizard-group h3 { margin-top: 12px; font-size: 16px; }
.wizard-group__counts { display: grid; grid-template-columns: repeat(3, 1fr); gap: 8px; margin-top: 12px; }
.wizard-group__counts span { padding: 8px; border-radius: 5px !important; background: #f7f7f9; color: var(--color-muted); font-size: 9px; text-align: center; }
.wizard-group__counts b { display: block; margin-top: 2px; color: var(--color-ink); font-size: 16px; }
.wizard-group__size { margin-top: 12px; color: var(--color-ink); font-size: 11px; }
.wizard-group__size small { display: block; margin-top: 3px; color: var(--color-muted); font-size: 9px; }
.wizard-group__detail { display: flex; align-items: center; justify-content: space-between; width: 100%; margin-top: 14px; padding: 8px 0 0; border-top: 1px solid var(--color-line) !important; color: var(--color-accent-ink); font-size: 10px; }
.wizard-group__detail-body { display: flex; flex-direction: column; gap: 5px; margin-top: 9px; padding: 9px; border-radius: 5px !important; background: var(--color-accent-tint); color: var(--color-muted); font-size: 9px; }
.wizard-group__detail-body p { color: var(--color-accent-ink); line-height: 1.6; }
.wizard-selection__footer { display: flex; align-items: center; justify-content: space-between; gap: 20px; margin-top: 16px; padding: 14px 16px; border-radius: 7px !important; background: #eeeef2; }
.wizard-selection__footer p { max-width: 640px; color: var(--color-muted); font-size: 10px; line-height: 1.6; }
.wizard-review-results { margin-top: 24px; padding: 16px; border: 1px solid var(--color-accent-line) !important; border-radius: 8px !important; background: #fff; }
.wizard-review-results__heading { display: flex; align-items: baseline; justify-content: space-between; gap: 12px; }
.wizard-review-results__heading h3 { font-size: 13px; }
.wizard-review-results__heading span, .wizard-review-results > p { color: var(--color-muted); font-size: 9px; }
.wizard-role-table { margin-top: 12px; }
.wizard-role-row { display: grid; grid-template-columns: 1fr repeat(3, 90px); padding: 8px 10px; border-bottom: 1px solid var(--color-line); font-size: 11px; text-align: right; }
.wizard-role-row span:first-child, .wizard-role-row strong { text-align: left; }
.wizard-role-row b { color: var(--color-accent-ink); }
.wizard-role-row--head { color: var(--color-muted); font-size: 9px; }
.wizard-match-note { margin-top: 22px; padding: 13px 15px; border-radius: 7px !important; background: var(--color-accent-tint); }
.wizard-match-note strong { color: var(--color-accent-ink); font-size: 11px; }
.wizard-match-note p { margin-top: 5px; color: var(--color-muted); font-size: 10px; line-height: 1.65; }
@media (max-width: 1000px) {
  .wizard-options { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .wizard-options[data-count="3"] .wizard-option:last-child { grid-column: 1 / -1; max-width: calc(50% - 8px); }
  .wizard-space > span { display: none; }
  .wizard-group-grid { grid-template-columns: 1fr; }
}
@media (max-width: 720px) {
  .wizard-topbar { align-items: flex-start; padding: 12px; }
  .wizard-actions { flex-wrap: wrap; justify-content: flex-end; }
  .wizard-scroll { padding: 14px; }
  .wizard-options, .wizard-options[data-count="2"], .wizard-options[data-count="4"] { grid-template-columns: 1fr; }
  .wizard-options[data-count="3"] .wizard-option:last-child { grid-column: auto; max-width: none; }
  .wizard-review__grid { grid-template-columns: 1fr; }
  .wizard-review__summary { max-width: 320px; }
  .wizard-reuse-row { grid-template-columns: 1fr 90px; }
  .wizard-reuse-row .wizard-purchase:last-child { grid-column: 1 / -1; }
  .wizard-role-row { grid-template-columns: 1fr repeat(3, 52px); }
  .wizard-generate, .wizard-selection__heading, .wizard-selection__footer { align-items: stretch; flex-direction: column; }
  .wizard-generate button, .wizard-selection__footer button { width: 100%; }
  .wizard-selection__totals { justify-content: space-between; gap: 8px; }
  .wizard-footer span:last-child { display: none; }
}

/* 浏览器放大后，中央面板的宽度比视口更早变窄；按容器而非整页切换布局。 */
@container (max-width: 900px) {
  .wizard-options { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .wizard-options[data-count="3"] .wizard-option:last-child { grid-column: 1 / -1; max-width: calc(50% - 8px); }
  .wizard-space > span { display: none; }
  .wizard-group-grid { grid-template-columns: 1fr; }
}
@container (max-width: 760px) {
  .wizard-topbar { flex-wrap: wrap; gap: 10px; padding: 12px 16px; }
  .wizard-actions { margin-left: auto; }
  .wizard-scroll { padding: 16px; }
  .wizard-review__grid { grid-template-columns: minmax(0, 1fr); gap: 16px; }
  .wizard-review__summary { width: min(100%, 320px); }
  .wizard-generate, .wizard-selection__heading, .wizard-selection__footer { align-items: stretch; flex-direction: column; }
  .wizard-generate button, .wizard-selection__footer button { width: 100%; }
}
@container (max-width: 560px) {
  .wizard-space { flex: 1 1 140px; }
  .wizard-space strong { font-size: 14px; }
  .wizard-actions { flex-wrap: wrap; justify-content: flex-end; }
  .wizard-options, .wizard-options[data-count="2"], .wizard-options[data-count="4"] { grid-template-columns: 1fr; }
  .wizard-options[data-count="3"] .wizard-option:last-child { grid-column: auto; max-width: none; }
  .wizard-fields { grid-template-columns: 1fr; }
  .wizard-reuse-row { grid-template-columns: minmax(0, 1fr) 90px; }
  .wizard-reuse-row .wizard-purchase:last-child { grid-column: 1 / -1; }
  .wizard-role-row { grid-template-columns: minmax(0, 1fr) repeat(3, 52px); }
  .wizard-selection__totals { justify-content: space-between; gap: 8px; }
  .wizard-footer span:last-child { display: none; }
}
</style>






