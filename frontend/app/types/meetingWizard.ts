export interface MeetingWizardOption {
  id: string
  label: string
  displayLabel?: string
  description?: string
  referenceLabel?: string
  imageKey?: string
  effects?: Record<string, boolean>
}

export interface MeetingWizardCard {
  nodeId: string
  type: 'CHOICE' | 'REVIEW'
  title: string
  stepType: string
  question?: string
  intro?: string
  sourcePage?: number
  trialHint?: string
  options?: MeetingWizardOption[]
  usage?: string
  usageLabel?: string
  areaBand?: string
  observerMode?: 'NONE' | 'CHAIRS' | 'CHAIRS_WITH_DESKS'
  standingOnly?: boolean
  questions?: string[]
  matchNote?: string
  imageKey?: string
  referenceLabel?: string
}

export interface MeetingWizardRole {
  roleCode: string
  demandQty: number
  reuseQty: number
  unallocatedReuseQty: number
  purchaseIncluded: boolean
  netQty: number
  hasUnconfirmedReuse: boolean
}

export interface MeetingWizardReviewInput {
  normalAttendees: number
  peakAttendees: number
  localVideoAttendees?: number
  seatedAttendees?: number
  observerAttendees?: number
  observerDeskAttendees?: number
  purchaseRoles?: string[]
  reuseItems?: Array<{ reuseKey: string; roleCode: string; qty: number; dimensionsConfirmed: boolean }>
  siteNotes?: string
  budget?: { mode: 'NONE' | 'SOFT' | 'HARD'; amount?: number }
  delivery?: { requiredDate?: string }
}

export interface MeetingWizardReview {
  reviewInput: MeetingWizardReviewInput
  decisionPath?: Array<{ nodeId: string; title: string; optionId: string; optionLabel: string; effects?: Record<string, boolean> }>
  roles: MeetingWizardRole[]
  usage?: string
  areaBand?: string
  observerMode?: string
}

export interface MeetingWizardGroup {
  groupId: string
  roleCode: string
  name: string
  moduleIds: string[]
  requiredCount: number
  reuseCount: number
  purchaseCount: number
  selectedCount: number
  required: boolean
  status: 'PENDING' | 'REUSE' | 'EXCLUDED' | 'SELECTED'
  reservedFootprint: null | {
    templateId: string
    name: string
    widthMm: number
    depthMm: number
    sizeSource: string
  }
  selectedProduct: any
  hardConstraintFingerprint: string | null
  issues: Array<{ code: string; severity: string; message: string }>
}

export interface MeetingWizardSelectionSummary {
  totalGroups: number
  pendingGroups: number
  selectedGroups: number
  requiredCount: number
  purchaseCount: number
  selectedCount: number
}

export interface MeetingWizardGroupsResult {
  wizard: MeetingWizardState
  groups: MeetingWizardGroup[]
  summary: MeetingWizardSelectionSummary
  issues: Array<{ code: string; severity: string; message: string }>
}

export interface MeetingWizardCanvas {
  canvasId?: number
  projectId: string
  revision: number
  schemeToken: string | null
  mode: 'overview' | 'design'
  designZoneId: string | null
  objects: OfficeObject[]
  files: ProjectFile[]
  blank: boolean
}

export interface MeetingWizardLayoutResult extends MeetingWizardGroupsResult {
  canvas: MeetingWizardCanvas
  cartItems: CartItem[]
}

export interface MeetingWizardState {
  wizardId: string
  floorId: string
  zoneId: string
  ruleVersion: string
  latestRuleVersion: string
  status: 'DRAFT' | 'SELECTING' | 'COMPLETED'
  displayStatus: 'COLLECTING' | 'WAITING_SELECTION' | 'READY_TO_GENERATE' | 'GENERATED' | 'NEEDS_INFO' | 'INVALID' | 'LAYOUT_SELECTION' | 'PRODUCT_SELECTION' | 'READY_TO_CONFIRM' | 'READY_WITH_WARNINGS' | 'COMPLETED'
  revision: number
  currentNodeId: string
  currentCard: MeetingWizardCard | null
  visitedNodeIds: string[]
  answers: Record<string, { optionIds: string[]; values?: unknown }>
  review: MeetingWizardReview | null
  canvasRevision: number
  schemeToken?: string | null
  appliedCanvasRevision?: number | null
  selectedLayoutId?: string | null
  existingFurniturePolicy?: 'ERROR' | 'REPLACE_ZONE' | 'REPLACE_WIZARD_LAYOUT'
  space: { areaSquareMeters: number; areaBand: string; spaceFingerprint: string }
  issues: Array<{ code: string; severity: string; message: string }>
  availableActions: string[]
}
import type { CartItem, OfficeObject, ProjectFile, ZoneObject } from '~/types/office'

export interface MeetingWizardLayoutCandidate {
  layoutId: string
  name: string
  layoutFingerprint: string
  zone: ZoneObject
  objects: OfficeObject[]
  metrics: {
    furnitureCount: number
    seatCount: number
    observerSeatCount?: number
    reuseCount?: number
    purchaseCount?: number
    mainTableName?: string
    mainTableWidthMm?: number
    mainTableDepthMm?: number
    layoutDescription?: string
    morphologyKey?: 'BOARDROOM' | 'VIDEO' | 'HIGH_TABLE' | string
    morphologyLabel?: string
    score?: number
    scoreReasons?: string[]
    scorePenalties?: string[]
    scoreDimensions?: Record<string, number>
    scoreRuleVersion?: string
    productAvailability?: 'AVAILABLE' | 'UNAVAILABLE'
    features?: string[]
    roles: MeetingWizardRole[]
  }
}
export interface MeetingWizardLayoutCandidatesResult {
  wizard: MeetingWizardState
  candidates: MeetingWizardLayoutCandidate[]
  issues: Array<{ code: string; severity: string; message: string }>
}
export interface MeetingWizardProductCandidate {
  match: {
    product: { id: string; rspuId: string; variantId: string; name: string; variant?: string; variantName?: string; widthMm?: number; depthMm?: number; heightMm?: number; price?: number; imageUrl?: string; colorPrimaryName?: string; desc?: string }
    matchReason: string
    remainingWidthMm?: number
    remainingDepthMm?: number
  }
  quantity: number
  unitPrice?: number
  subtotal?: number
  matchReasons: string[]
}
export interface MeetingWizardProductCandidatesResult {
  groupId: string
  constraintFingerprint: string
  catalogFingerprint: string
  nextCursor?: string
  hasMore: boolean
  candidates: MeetingWizardProductCandidate[]
  filterSummary: Record<string, number>
  excludedByReason: Record<string, number>
  issues: Array<{ code: string; severity: string; message: string }>
}
export interface MeetingWizardProcurementLine {
  groupId: string
  roleCode: string
  productId?: string
  variantId?: string
  name?: string
  demandQty: number
  reuseQty: number
  netQty: number
  unitPrice?: number
  subtotal?: number
  status: string
}
export interface MeetingWizardValidationResult extends MeetingWizardGroupsResult {
  canConfirm: boolean
  procurement: MeetingWizardProcurementLine[]
  goodsTotal: number
  priceComplete: boolean
  budgetRemaining?: number | null
  budgetMode?: 'NONE' | 'SOFT' | 'HARD'
  deliveryStatus?: 'NOT_REQUIRED' | 'PENDING' | 'SATISFIED'
  canvas: MeetingWizardCanvas
  cartItems: CartItem[]
}


