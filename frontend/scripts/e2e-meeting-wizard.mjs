import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { createServer } from 'node:net'
import { once } from 'node:events'
import { mkdir, readFile } from 'node:fs/promises'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'
import { createReviewConfirmMock, fulfillReviewConfirm, confirmAllReviews } from './helpers/review-confirm-mock.mjs'

const cwd = fileURLToPath(new URL('../', import.meta.url))
const decisionTree = JSON.parse(await readFile(new URL('../../backend/src/main/resources/office/meeting-wizard/v1.3/decision-tree.json', import.meta.url), 'utf8'))
const presentations = JSON.parse(await readFile(new URL('../../backend/src/main/resources/office/meeting-wizard/v1.3/card-presentations.json', import.meta.url), 'utf8'))
const screenshotDir = process.env.MEETING_WIZARD_SCREENSHOT_DIR || fileURLToPath(new URL('../.tmp/meeting-wizard/', import.meta.url))
await mkdir(screenshotDir, { recursive: true })
const reservation = createServer()
await new Promise(resolve => reservation.listen(0, '127.0.0.1', resolve))
const port = reservation.address().port
await new Promise(resolve => reservation.close(resolve))
const baseUrl = 'http://127.0.0.1:' + port
const app = spawn(process.execPath, ['.output/server/index.mjs'], {
  cwd,
  env: { ...process.env, PORT: String(port), NITRO_PORT: String(port), HOST: '127.0.0.1', NITRO_HOST: '127.0.0.1' },
  stdio: 'ignore',
})

let browser
try {
  for (let attempt = 0; ; attempt++) {
    try { if ((await fetch(baseUrl)).ok) break } catch {}
    if (attempt >= 75 || app.exitCode !== null) throw new Error('请先 pnpm build；预览服务未就绪')
    await new Promise(resolve => setTimeout(resolve, 100))
  }
  browser = await chromium.launch({ headless: true, executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH || undefined })
  const context = await browser.newContext({ viewport: { width: 1700, height: 1100 }, deviceScaleFactor: 1 })
  const page = await context.newPage()
  const pageErrors = []
  page.on('pageerror', error => pageErrors.push(error.message))

  const source = {
    analysisId: 'MEETING-WIZARD', analysisRevision: 1, status: 'awaiting_confirm', sourceName: '小型会议室.dxf',
    inputMode: 'cad', geometrySource: 'cad_geometry', evidenceKind: 'REAL_SERVICE',
    unitResolution: { canonicalUnit: 'mm', confirmed: true },
    rooms: [{ roomId: 'MEETING-ROOM', label: '小型会议室', roomType: 'MEETING_ROOM', geometrySource: 'cad_geometry', polygon: [[0, 0], [3000, 0], [3000, 4000], [0, 4000]] }],
  }
  let wizard = null
  let conflictNextAnswer = false

  let invalidSpace = false
  let conflictNextLayout = false
  let candidateGenerations = 0
  let canvasWrites = 0
  let canvasObjects = []

  function path() {
    const visited = ['usage']
    const usage = wizard?.answers?.usage?.optionIds?.[0]
    if (!usage) return { current: 'usage', visited }
    const usageOption = decisionTree.nodes.usage.options.find(option => option.id === usage)
    let current = decisionTree.branches['SMALL:' + usageOption.usage].rootNodeId
    while (true) {
      visited.push(current)
      const selected = wizard.answers[current]?.optionIds?.[0]
      if (!selected) return { current, visited }
      const option = decisionTree.nodes[current].options.find(item => item.id === selected)
      if (option.next === 'REVIEW') return { current: 'REVIEW', visited }
      current = option.next
    }
  }

  function choiceCard(nodeId) {
    const sourceCard = decisionTree.nodes[nodeId]
    const presentation = nodeId === 'usage' ? presentations.nodes.usage.byAreaBand.SMALL : presentations.nodes[nodeId]
    return {
      nodeId,
      type: sourceCard.type,
      title: sourceCard.title,
      stepType: sourceCard.stepType,
      question: presentation?.question,
      intro: presentation?.intro,
      sourcePage: presentation?.sourcePage,
      trialHint: presentation?.trialHint,
      options: sourceCard.options.filter(option => !option.areaBands || option.areaBands.includes('SMALL')).map(option => ({
        id: option.id,
        label: option.label,
        effects: option.effects,
        ...(presentation?.options?.[option.id] || {}),
      })),
    }
  }

  function reviewCard() {
    const usage = wizard.answers.usage.optionIds[0]
    const variants = presentations.reviews['SMALL:' + usage].variants
    return { ...variants[0], nodeId: 'REVIEW', usage, areaBand: 'SMALL' }
  }

  function state(displayNodeId) {
    if (!wizard) return null
    const currentPath = path()
    const nodeId = displayNodeId || currentPath.current
    return {
      wizardId: wizard.wizardId,
      floorId: 'OFFICE-PROJECT-001',
      zoneId: 'MEETING-ROOM',
      ruleVersion: 'V1.3',
      latestRuleVersion: 'V1.3',
      status: wizard.status || 'DRAFT',
      displayStatus: invalidSpace ? 'INVALID' : wizard.status === 'COMPLETED' ? 'COMPLETED' : wizard.status === 'SELECTING' ? 'PRODUCT_SELECTION' : wizard.layoutCandidates ? 'LAYOUT_SELECTION' : wizard.review ? 'READY_TO_GENERATE' : 'COLLECTING',
      revision: wizard.revision,
      currentNodeId: currentPath.current,
      currentCard: invalidSpace ? null : nodeId === 'REVIEW' ? reviewCard() : choiceCard(nodeId),
      visitedNodeIds: currentPath.visited,
      answers: wizard.answers,
      review: wizard.review,
      canvasRevision: wizard.canvasRevision || 1,
      schemeToken: wizard.schemeToken || null,
      appliedCanvasRevision: wizard.appliedCanvasRevision || null,
      selectedLayoutId: wizard.selectedLayoutId || null,
      existingFurniturePolicy: wizard.existingFurniturePolicy || 'ERROR',
      space: { areaSquareMeters: 12, areaBand: 'SMALL', spaceFingerprint: invalidSpace ? 'changed' : 'small-3000-4000' },
      issues: invalidSpace ? [{ code: 'SPACE_CHANGED', severity: 'BLOCKER', message: '空间几何或现场约束已变化，旧答案已保留，但不能继续作为当前方案' }] : [],
      availableActions: [nodeId === 'REVIEW' ? 'SAVE_REVIEW' : 'SAVE_ANSWER'],
    }
  }

  function normalizeReview(input) {
    assert.ok(input.normalAttendees >= 0 && input.normalAttendees <= input.peakAttendees)
    assert.ok(input.peakAttendees >= 1)
    const confirmedReuse = role => (input.reuseItems || []).filter(item => item.roleCode === role && item.dimensionsConfirmed).reduce((sum, item) => sum + item.qty, 0)
    const requestedReuse = role => (input.reuseItems || []).filter(item => item.roleCode === role).reduce((sum, item) => sum + item.qty, 0)
    const role = (roleCode, demandQty) => {
      const reused = confirmedReuse(roleCode)
      const included = input.purchaseRoles.includes(roleCode)
      return {
        roleCode, demandQty, reuseQty: Math.min(demandQty, reused), unallocatedReuseQty: Math.max(0, reused - demandQty),
        purchaseIncluded: included, netQty: included ? Math.max(0, demandQty - reused) : 0,
        hasUnconfirmedReuse: requestedReuse(roleCode) > reused,
      }
    }
    return {
      reviewInput: input,
      areaBand: 'SMALL',
      usage: wizard.answers.usage.optionIds[0],
      observerMode: 'NONE',
      roles: [role('MAIN_TABLE', 1), role('MAIN_CHAIR', input.peakAttendees)],
    }
  }

  function selectionGroups() {
    return wizard.review.roles.map(role => ({
      groupId: 'meeting-wizard:MW-UI-001:' + role.roleCode,
      roleCode: role.roleCode,
      name: { MAIN_TABLE: '主桌', MAIN_CHAIR: '主桌会议椅' }[role.roleCode] || role.roleCode,
      moduleIds: wizard.generatedObjects.filter(item => item.meetingWizard.roleCode === role.roleCode).map(item => item.id),
      requiredCount: role.demandQty,
      reuseCount: role.reuseQty,
      purchaseCount: role.netQty,
      selectedCount: wizard.selections?.[role.roleCode] ? role.netQty : 0,
      required: role.demandQty > 0,
      status: role.netQty > 0 ? (wizard.selections?.[role.roleCode] ? 'SELECTED' : 'PENDING') : role.reuseQty > 0 ? 'REUSE' : 'EXCLUDED',
      reservedFootprint: role.roleCode === 'MAIN_TABLE'
        ? { templateId: 'table-conference-four', name: '矩形会议桌', widthMm: 2100, depthMm: 800, sizeSource: 'V1.3 图块预留' }
        : { templateId: 'chair-meeting-upholstered', name: '紧凑软包会议椅', widthMm: 600, depthMm: 630, sizeSource: 'V1.3 图块预留' },
      selectedProduct: wizard.selections?.[role.roleCode] || null,
      hardConstraintFingerprint: '0123456789abcdef',
      issues: [],
    }))
  }

  function groupsResult() {
    const groups = selectionGroups()
    return {
      wizard: state(), groups,
      summary: {
        totalGroups: groups.length,
        pendingGroups: groups.filter(group => group.status === 'PENDING').length,
        selectedGroups: groups.filter(group => group.status === 'SELECTED').length,
        requiredCount: groups.reduce((sum, group) => sum + group.requiredCount, 0),
        purchaseCount: groups.reduce((sum, group) => sum + group.purchaseCount, 0),
        selectedCount: groups.reduce((sum, group) => sum + group.selectedCount, 0),
      },
      issues: [],
    }
  }

  function generateObjects() {
    const zone = canvasObjects.find(item => item.kind === 'zone' && item.id === 'MEETING-ROOM')
    const xs = zone.polygon.map(point => point[0])
    const ys = zone.polygon.map(point => point[1])
    const minX = Math.min(...xs), minY = Math.min(...ys)
    const metadata = roleCode => ({ wizardId: wizard.wizardId, scenarioKey: 'DEFAULT', groupId: 'meeting-wizard:MW-UI-001:' + roleCode,
      roleCode, required: true, inventoryUnitKey: roleCode, hardConstraintFingerprint: '0123456789abcdef', sourceRuleVersion: 'V1.3', allocation: 'PURCHASE' })
    const item = (id, roleCode, templateId, label, x, y, w, h, rotation = 0) => ({ id, kind: 'furniture', zoneId: 'MEETING-ROOM', productId: '',
      furnitureTemplateId: templateId, x, y, w, h, rotation, label, layoutConfirmed: true,
      layoutGroupId: 'meeting-wizard:MW-UI-001:' + roleCode, layoutRole: roleCode === 'MAIN_TABLE' ? 'primary' : 'seat',
      layoutSettings: { mode: 'auto', layoutContext: 'meeting', spacing: { wallMm: 0, aisleMm: 900, gapMm: 100 } },
      moduleSnapshot: { custom: true, id: templateId, glyphTemplateId: templateId, name: label, category: roleCode === 'MAIN_TABLE' ? '会议与洽谈' : '座椅',
        kind: roleCode === 'MAIN_TABLE' ? 'table' : 'chair', widthMm: w, depthMm: h, sizeSource: 'V1.3 图块预留' }, meetingWizard: metadata(roleCode) })
    const result = [item('MWF-MAIN-TABLE', 'MAIN_TABLE', 'table-conference-four', '矩形会议桌', minX + 450, minY + 1600, 2100, 800)]
    const chairs = wizard.review.roles.find(role => role.roleCode === 'MAIN_CHAIR').demandQty
    for (let index = 0; index < chairs; index++) {
      const side = index < Math.ceil(chairs / 2) ? -1 : 1
      const position = side < 0 ? index : index - Math.ceil(chairs / 2)
      const count = side < 0 ? Math.ceil(chairs / 2) : Math.floor(chairs / 2)
      const centerX = minX + 1500 + (position - (count - 1) / 2) * 700
      const centerY = minY + 2000 + side * (400 + 400 + 315)
      result.push(item('MWF-MAIN-CHAIR-' + index, 'MAIN_CHAIR', 'chair-meeting-upholstered', '紧凑软包会议椅', centerX - 300, centerY - 315, 600, 630, side > 0 ? 180 : 0))
    }
    return result
  }

  function layoutResult() {
    const zone = canvasObjects.find(item => item.kind === 'zone' && item.id === 'MEETING-ROOM')
    return { wizard: state(), candidates: wizard.layoutCandidates || [], issues: [] }
  }
  function productBatch(groupId, cursor) {
    const roleCode = groupId.split(':').at(-1)
    const group = selectionGroups().find(item => item.roleCode === roleCode)
    const offset = cursor ? 6 : 0
    const count = offset ? 1 : 6
    const candidates = Array.from({ length: count }, (_, index) => {
      const sequence = offset + index
      const product = { id: `SKU-${roleCode}-${sequence}`, rspuId: `RSPU-${roleCode}`, variantId: `VARIANT-${roleCode}-${sequence}`,
        name: roleCode === 'MAIN_TABLE' ? `矩形会议桌 ${sequence + 1}` : `紧凑会议椅 ${sequence + 1}`,
        variantName: '标准配置', widthMm: group.reservedFootprint.widthMm, depthMm: group.reservedFootprint.depthMm, price: roleCode === 'MAIN_TABLE' ? 2800 : 680 }
      return { match: { product, matchReason: '同品类 · 商品分类', remainingWidthMm: 0, remainingDepthMm: 0 }, quantity: group.purchaseCount,
        unitPrice: product.price, subtotal: product.price * group.purchaseCount, matchReasons: ['同品类 · 商品分类', '真实尺寸适配当前布局预留'] }
    })
    return { groupId, constraintFingerprint: '0123456789abcdef', catalogFingerprint: 'CATALOG-1', nextCursor: offset ? null : 'PAGE-2', hasMore: !offset,
      candidates, filterSummary: { availableVariantCount: 20, eligibleCount: 7 }, excludedByReason: {}, issues: [] }
  }
  function validationResult(canvas = null) {
    const groups = selectionGroups()
    const procurement = groups.filter(group => group.purchaseCount > 0).map(group => {
      const selected = wizard.selections?.[group.roleCode]
      const product = selected?.match?.product
      return { groupId: group.groupId, roleCode: group.roleCode, productId: product?.id, variantId: product?.variantId, name: product?.name,
        demandQty: group.requiredCount, reuseQty: group.reuseCount, netQty: group.purchaseCount, unitPrice: product?.price,
        subtotal: product ? product.price * group.purchaseCount : null, status: product ? 'READY' : 'PENDING' }
    })
    const canConfirm = procurement.every(line => line.productId)
    return { ...groupsResult(), canConfirm, procurement, goodsTotal: procurement.reduce((sum, line) => sum + (line.subtotal || 0), 0), priceComplete: true,
      budgetMode: 'NONE', budgetRemaining: null, deliveryStatus: 'NOT_REQUIRED',
      canvas: canvas || { revision: 1, objects: canvasObjects }, cartItems: [], issues: canConfirm ? [] : [{ code: 'REQUIRED_GROUP_PENDING', severity: 'BLOCKER', message: '仍有必需家具未选择' }] }
  }
  await context.route('**/api/auth/me', route => route.fulfill({ json: { code: 200, data: { userId: 'MOCK-USER', username: 'test', displayName: '测试用户', role: 'USER' } } }))
  const reviewMock = createReviewConfirmMock()
  await context.route('**/api/v1/**', async route => {
    const request = route.request()
    const method = request.method()
    const url = new URL(request.url())
    const pathname = url.pathname
    const wizardPath = '/api/v1/office/floors/OFFICE-PROJECT-001/spaces/MEETING-ROOM/meeting-wizard'
    if (pathname === wizardPath && method === 'GET') {
      return route.fulfill({ json: { code: 200, data: state(url.searchParams.get('nodeId') || undefined) } })
    }
    if (pathname === wizardPath && method === 'POST') {
      if (!wizard) wizard = { wizardId: 'MW-UI-001', revision: 1, answers: {}, review: null }
      return route.fulfill({ json: { code: 200, data: state() } })
    }
    if (pathname.startsWith(wizardPath + '/answers/') && method === 'PUT') {
      if (conflictNextAnswer) {
        conflictNextAnswer = false
        return route.fulfill({ status: 409, json: { code: 409, message: '向导已在其他页面更新，请刷新后继续' } })
      }
      const nodeId = decodeURIComponent(pathname.slice((wizardPath + '/answers/').length))
      const payload = request.postDataJSON()
      assert.equal(payload.wizardRevision, wizard.revision)
      wizard.answers[nodeId] = { optionIds: payload.optionIds }
      wizard.review = null
      wizard.revision++
      return route.fulfill({ json: { code: 200, data: state() } })
    }
    if (pathname === wizardPath + '/review' && method === 'PUT') {
      const payload = request.postDataJSON()
      assert.equal(payload.wizardRevision, wizard.revision)
      wizard.review = normalizeReview(payload.reviewInput)
      wizard.revision++
      return route.fulfill({ json: { code: 200, data: state() } })
    }
    if (pathname === wizardPath + '/layout/candidates' && method === 'POST') {
      const payload = request.postDataJSON()
      assert.equal(payload.wizardRevision, wizard.revision)
      if (conflictNextLayout && payload.existingFurniturePolicy === 'ERROR') return route.fulfill({ status: 409, json: { code: 409, message: '当前空间已有家具。请明确确认替换本空间现有家具后再生成；其他空间不会受影响' } })
      assert.ok(['REPLACE_ZONE', 'REPLACE_WIZARD_LAYOUT'].includes(payload.existingFurniturePolicy)); conflictNextLayout = false
      wizard.generatedObjects = generateObjects(); wizard.selections = {}
      candidateGenerations++
      wizard.existingFurniturePolicy = payload.existingFurniturePolicy
      wizard.status = 'DRAFT'; wizard.selectedLayoutId = null
      const zone = canvasObjects.find(item => item.kind === 'zone' && item.id === 'MEETING-ROOM')
      wizard.layoutCandidates = [{ layoutId: 'ML-A', name: '方案 A · 横向 · 董事会议 · 87 分', layoutFingerprint: 'LAYOUT-A', zone, objects: wizard.generatedObjects,
        metrics: { furnitureCount: 7, seatCount: 6, observerSeatCount: 0, reuseCount: 2, purchaseCount: 5,
          mainTableName: '矩形会议桌', mainTableWidthMm: 2100, mainTableDepthMm: 800, productAvailability: 'AVAILABLE',
          layoutDescription: '桌椅位于房间中心区域，四周预留相对均衡', morphologyKey: 'BOARDROOM', morphologyLabel: '董事会议', score: 87,
          scoreReasons: ['满足 6/6 个主要席位需求', '主入口至全部座位均有采样通路'], scorePenalties: ['组合偏离房间中心，周边留白不均'], scoreDimensions: { fulfillment: 30, circulation: 20 },
          features: ['6 个席位', '复用 2 件', '空间、通道与重叠校验通过'], roles: wizard.review.roles } }]
      wizard.revision++
      return route.fulfill({ json: { code: 200, data: layoutResult() } })
    }
    if (pathname === wizardPath + '/layout/candidates' && method === 'GET') return route.fulfill({ json: { code: 200, data: layoutResult() } })
    if (pathname === wizardPath + '/layout/selection' && method === 'PUT') {
      const payload = request.postDataJSON(); assert.equal(payload.wizardRevision, wizard.revision)
      wizard.selectedLayoutId = payload.layoutId; wizard.status = 'SELECTING'; wizard.revision++
      return route.fulfill({ json: { code: 200, data: groupsResult() } })
    }
    if (pathname === wizardPath + '/groups' && method === 'GET') return route.fulfill({ json: { code: 200, data: groupsResult() } })
    if (pathname.includes('/groups/') && pathname.endsWith('/candidates') && method === 'POST') {
      const groupId = decodeURIComponent(pathname.split('/groups/')[1].split('/candidates')[0]); const payload = request.postDataJSON()
      return route.fulfill({ json: { code: 200, data: productBatch(groupId, payload.cursor) } })
    }
    if (pathname.includes('/groups/') && pathname.endsWith('/selection') && method === 'PUT') {
      const groupId = decodeURIComponent(pathname.split('/groups/')[1].split('/selection')[0]); const roleCode = groupId.split(':').at(-1); const payload = request.postDataJSON()
      wizard.selections[roleCode] = productBatch(groupId).candidates.find(item => item.match.product.variantId === payload.variantId)
      wizard.revision++
      return route.fulfill({ json: { code: 200, data: groupsResult() } })
    }
    if (pathname.includes('/groups/') && pathname.endsWith('/selection') && method === 'DELETE') {
      const groupId = decodeURIComponent(pathname.split('/groups/')[1].split('/selection')[0]); const roleCode = groupId.split(':').at(-1)
      const payload = request.postDataJSON(); assert.equal(payload.wizardRevision, wizard.revision)
      delete wizard.selections[roleCode]; wizard.revision++
      return route.fulfill({ json: { code: 200, data: groupsResult() } })
    }
    if (pathname === wizardPath + '/validation' && method === 'POST') return route.fulfill({ json: { code: 200, data: validationResult() } })
    if (pathname === wizardPath + '/confirm' && method === 'POST') {
      wizard.status = 'COMPLETED'; wizard.canvasRevision = 2; wizard.schemeToken = 'MEETING-LAYOUT-SCHEME'; wizard.appliedCanvasRevision = 2; wizard.revision++
      const bound = wizard.generatedObjects.map(item => { const selected = wizard.selections[item.meetingWizard.roleCode]; return selected ? { ...item, productId: selected.match.product.id, productSelection: selected.match } : item })
      const manual = { id: 'MANUAL-KEEP', kind: 'furniture', zoneId: 'MEETING-ROOM', productId: '', x: 100, y: 100, w: 300, h: 300, rotation: 0, layoutConfirmed: false }
      const objects = [...canvasObjects.filter(item => !(item.kind === 'furniture' && item.zoneId === 'MEETING-ROOM')), ...bound, manual]
      canvasObjects = objects
      const canvas = { canvasId: 2, projectId: 'OFFICE-PROJECT-001', revision: 2, schemeToken: wizard.schemeToken, mode: 'design', designZoneId: 'MEETING-ROOM', objects, files: [], blank: false }
      return route.fulfill({ json: { code: 200, data: validationResult(canvas) } })
    }
    if (fulfillReviewConfirm(reviewMock, route)) return
    if (pathname === '/api/v1/office/projects' && method === 'GET') {
      const project = { projectId: 'OFFICE-PROJECT-001', name: '会议向导测试项目', customerRequirements: '', requirementsRevision: 1, leader: { userId: 'MOCK-USER', username: 'test', displayName: '测试用户', role: 'LEADER', permissions: ['READ', 'EDIT'] }, collaborators: [], referenceImages: [], floors: [{ projectId: 'OFFICE-PROJECT-001', floorId: 'OFFICE-PROJECT-001', name: '默认楼层', sortOrder: 1 }] }
      return route.fulfill({ json: { code: 200, data: [project] } })
    }
    if (pathname === '/api/v1/office/projects/OFFICE-PROJECT-001/canvas' && method === 'PUT') {
      canvasWrites++
      const payload = request.postDataJSON()
      canvasObjects = payload.objects || []
      return route.fulfill({ json: { code: 200, data: { ...payload, schemeToken: payload.schemeToken ?? null } } })
    }
    const data = pathname.endsWith('/floor-plan/MEETING-WIZARD') ? source : pathname.endsWith('/OFFICE-PROJECT-001') || pathname.endsWith('/canvas') ? null : []
    return route.fulfill({ json: { code: 200, data } })
  })

  await page.goto(baseUrl + '/canvas?analysisId=MEETING-WIZARD', { waitUntil: 'networkidle' })
  await page.locator('.review-rooms').getByRole('button', { name: '选择空间 小型会议室', exact: true }).waitFor()
  await confirmAllReviews(page)
  await page.getByTestId('review-tool-DOOR_CLEARANCE').click()
  await page.waitForTimeout(250)
  const meetingPath = await page.locator('[data-space-id="MEETING-ROOM"] path').first().boundingBox()
  await page.mouse.click(meetingPath.x + meetingPath.width / 2, meetingPath.y + 1)
  await page.getByTestId('door-window-review').getByText('1 项', { exact: true }).waitFor()
  await page.getByRole('button', { name: '进入家具排版 →', exact: true }).click()
  const entry = page.getByTestId('meeting-wizard-entry')
  await entry.waitFor()
  assert.equal(await entry.getByTestId('meeting-wizard-start').innerText(), '开始向导')
  assert.equal(await entry.getByTestId('meeting-wizard-start').evaluate(element => getComputedStyle(element).backgroundColor), 'rgb(129, 70, 183)')
  const roomType = page.getByText('房间类型', { exact: true })
  const functional = page.getByRole('heading', { name: '功能模块', exact: true })
  assert.ok(await entry.evaluate((element, room) => !!(room.compareDocumentPosition(element) & Node.DOCUMENT_POSITION_FOLLOWING), await roomType.elementHandle()))
  assert.ok(await entry.evaluate((element, heading) => !!(element.compareDocumentPosition(heading) & Node.DOCUMENT_POSITION_FOLLOWING), await functional.elementHandle()))
  await page.getByLabel('布局房间类型', { exact: true }).selectOption('EXECUTIVE_OFFICE')
  await expectCount(entry, 0)
  await page.getByLabel('布局房间类型', { exact: true }).selectOption('MEETING_ROOM')
  await entry.waitFor()

  await page.waitForTimeout(1000) // 等待既有排版 800ms 防抖自动保存完成，再开始统计向导写入。
  canvasWrites = 0 // 只统计进入向导后的写入；进入前的空间复核/排版初始化不属于本断言。
  conflictNextAnswer = true
  await entry.getByTestId('meeting-wizard-start').click()
  const panel = page.getByTestId('meeting-wizard-panel')
  try {
    await panel.waitFor({ timeout: 5000 })
  } catch (error) {
    await page.screenshot({ path: screenshotDir + '/debug-start.png', fullPage: true })
    console.log('Entry at start failure: ' + await entry.innerText())
    throw error
  }
  const workspaceBox = await page.getByTestId('meeting-wizard-workspace').boundingBox()
  const panelBox = await panel.boundingBox()
  assert.ok(panelBox.width > 700 && Math.abs(panelBox.width - workspaceBox.width) < 2, '向导应覆盖中央画布而非侧栏')
  await page.screenshot({ path: screenshotDir + '/01-usage-options.png', fullPage: true })
  await assertImagesLoaded(panel)
  const usageImageSources = await panel.locator('.wizard-option img').evaluateAll(images => images.map(image => image.getAttribute('src')))
  assert.deepEqual(usageImageSources, [
    '/office/meeting-wizard/v1.3/p013-card01-a02.webp',
    '/office/meeting-wizard/v1.3/p013-card03-c01.webp',
    '/office/meeting-wizard/v1.3/p013-card04-m01.webp',
    '/office/meeting-wizard/v1.3/p013-card02-b01.webp',
  ])
  await panel.getByRole('button', { name: /正式会议/ }).click()
  await page.getByText('向导已在其他页面更新，已加载最新进度，请确认后再操作。', { exact: true }).waitFor()
  await panel.getByRole('button', { name: /正式会议/ }).click()
  await panel.getByRole('button', { name: /双侧对坐矩形桌/ }).waitFor()
  await assertImagesLoaded(panel)
  await panel.getByRole('button', { name: /双侧对坐矩形桌/ }).click()
  await panel.getByRole('button', { name: /窄身网背会议椅/ }).waitFor()
  await assertImagesLoaded(panel)
  assert.match(await entry.innerText(), /已填写 2 步/)
  await page.screenshot({ path: screenshotDir + '/02-chair-options.png', fullPage: true })
  await panel.getByRole('button', { name: /窄身网背会议椅/ }).click()
  await page.getByTestId('meeting-wizard-review').waitFor()
  await assertImagesLoaded(panel)

  await panel.getByRole('button', { name: '返回上一步', exact: true }).click()
  await page.getByText('正在查看已填写卡片，修改后会重新确认不兼容的后续答案。', { exact: true }).waitFor()
  await panel.getByRole('button', { name: '返回当前进度', exact: true }).click()
  await page.getByTestId('meeting-wizard-review').waitFor()
  await panel.getByRole('button', { name: '返回上一步', exact: true }).click()
  await panel.getByRole('button', { name: /紧凑软包会议椅/ }).click()
  await page.getByTestId('meeting-wizard-review').waitFor()

  await page.setViewportSize({ width: 1100, height: 760 })
  const narrowReview = await panel.evaluate(element => {
    const summary = element.querySelector('.wizard-review__summary').getBoundingClientRect()
    const form = element.querySelector('.wizard-review__form').getBoundingClientRect()
    return { panelWidth: element.getBoundingClientRect().width, summaryBottom: summary.bottom, formTop: form.top, formWidth: form.width }
  })
  assert.ok(narrowReview.panelWidth < 600, JSON.stringify(narrowReview))
  assert.ok(narrowReview.summaryBottom <= narrowReview.formTop + 1, '窄中央面板应将参考图与表单改为上下单栏')
  assert.ok(narrowReview.formWidth >= 450, '需求核对表单应保留可读宽度，不能挤成逐字竖排')
  await page.screenshot({ path: screenshotDir + '/03a-requirements-review-narrow.png', fullPage: true })
  await page.setViewportSize({ width: 1700, height: 1100 })

  await page.getByTestId('wizard-normal-attendees').fill('4')
  await page.getByTestId('wizard-peak-attendees').fill('6')
  const chairReuse = panel.locator('.wizard-reuse-row').filter({ hasText: '主桌会议椅' })
  await chairReuse.getByLabel('原家具数量').fill('2')
  await chairReuse.getByLabel('规格已确认').check()
  await page.getByTestId('wizard-save-review').click()
  await page.getByText('需求核对已保存，现在可以生成当前空间的试排布局。', { exact: true }).waitFor()
  const chairResult = panel.locator('.wizard-role-row').filter({ hasText: '主桌会议椅' })
  assert.match(await chairResult.innerText(), /6\s+2\s+4/)
  await page.getByText('数量已保存，待生成空间试排', { exact: false }).waitFor()
  await assertImagesLoaded(panel)
  await page.screenshot({ path: screenshotDir + '/03-requirements-review.png', fullPage: true })

  await page.getByTestId('meeting-wizard-close').click()
  await panel.waitFor({ state: 'detached' })
  await page.getByText('需求核对已保存', { exact: true }).waitFor()
  assert.equal(await entry.getByTestId('meeting-wizard-start').innerText(), '查看需求核对')
  await page.screenshot({ path: screenshotDir + '/04-sidebar-entry-saved.png', fullPage: true })
  await page.setViewportSize({ width: 1100, height: 640 })
  const autoScroll = page.getByTestId('auto-layout-scroll')
  const scrollMetrics = await autoScroll.evaluate(element => {
    const style = getComputedStyle(element)
    return { clientHeight: element.clientHeight, scrollHeight: element.scrollHeight, overflowY: style.overflowY, sidebarWidth: element.closest('[data-testid="design-workflow-sidebar"]').getBoundingClientRect().width }
  })
  assert.equal(scrollMetrics.overflowY, 'auto')
  assert.ok(scrollMetrics.scrollHeight > scrollMetrics.clientHeight, JSON.stringify(scrollMetrics))
  assert.equal(scrollMetrics.sidebarWidth, 320)
  await autoScroll.evaluate(element => { element.scrollTop = element.scrollHeight })
  assert.ok(await autoScroll.evaluate(element => element.scrollTop > 0), '自动布局入口卡、功能模块和组合方案应在同一滚动区内可达')
  await page.screenshot({ path: screenshotDir + '/04a-sidebar-auto-scroll-narrow.png', fullPage: true })
  await page.setViewportSize({ width: 1700, height: 1100 })
  await entry.getByTestId('meeting-wizard-start').click()
  await page.getByTestId('meeting-wizard-review').waitFor()
  assert.equal(await page.getByTestId('wizard-normal-attendees').inputValue(), '4')
  assert.equal(await page.getByTestId('wizard-peak-attendees').inputValue(), '6')

  conflictNextLayout = true
  await page.getByTestId('wizard-generate-layout').click()
  const existingChoice = page.getByTestId('wizard-existing-layout-choice')
  await existingChoice.waitFor()
  await page.getByText('当前空间已有家具，需要确认处理方式', { exact: true }).waitFor()
  await page.screenshot({ path: screenshotDir + '/05-existing-furniture-confirmation.png', fullPage: true })
  const viewExistingRefresh = page.waitForResponse(response => response.url().endsWith('/meeting-wizard') && response.request().method() === 'GET')
  await page.getByTestId('wizard-view-existing-layout').click()
  await viewExistingRefresh
  await panel.waitFor({ state: 'detached' })
  assert.equal(await page.locator('[data-id^="MWF-"]').count(), 0, '返回查看现有布局不得生成或清除家具')
  await entry.getByTestId('meeting-wizard-start').click()
  await page.getByTestId('meeting-wizard-review').waitFor()
  await page.getByTestId('wizard-generate-layout').click()
  await existingChoice.waitFor()
  await page.getByTestId('wizard-clear-layout-generate').click()
  await page.waitForTimeout(1000)
  if (!await page.getByTestId('wizard-layout-card').count()) { console.log('DEBUG ERRORS', pageErrors); console.log('DEBUG BODY', (await page.locator('body').innerText()).slice(-4000)); await page.screenshot({ path: screenshotDir + '/debug-layout.png', fullPage: true }) }
  await page.getByTestId('wizard-layout-card').first().waitFor({ timeout: 5000 })
  assert.equal(wizard.existingFurniturePolicy, 'REPLACE_ZONE')
  assert.equal(await page.locator('[data-id^="MWF-"]').count(), 0)
  assert.equal(await page.getByTestId('wizard-layout-card').count(), 1)
  assert.equal(await page.getByTestId('wizard-layout-card').first().getByText('桌椅位于房间中心区域，四周预留相对均衡', { exact: true }).count(), 1)
  assert.equal(await page.getByTestId('wizard-layout-score').getByText('87 分', { exact: true }).count(), 1)
  assert.equal(await page.getByTestId('wizard-layout-card').first().getByText('主入口至全部座位均有采样通路', { exact: true }).count(), 1)
  assert.equal(await page.getByTestId('wizard-layout-card').first().getByText('失分：组合偏离房间中心，周边留白不均', { exact: true }).count(), 1)
  await page.screenshot({ path: screenshotDir + '/06-layout-cards.png', fullPage: true })
  const regenerated = page.waitForResponse(response => response.url().endsWith('/meeting-wizard/layout/candidates') && response.request().method() === 'POST')
  await page.getByTestId('wizard-regenerate-layout').click()
  await regenerated
  await page.waitForFunction(() => {
    const button = document.querySelector('[data-testid="wizard-regenerate-layout"]')
    return button instanceof HTMLButtonElement && !button.disabled
  })
  await page.getByTestId('wizard-layout-card').first().waitFor()
  assert.equal(candidateGenerations, 2)
  assert.equal(canvasWrites, 0, '创建向导、生成和重新生成候选不得调用正式画布 PUT')
  assert.equal(await page.locator('[data-id^="MWF-"]').count(), 0, '重新生成候选也不得写正式画布')
  await page.getByTestId('wizard-layout-card').first().click()
  await page.getByTestId('wizard-select-layout').click()
  await page.getByTestId('meeting-wizard-groups').waitFor()
  const chairGroup = page.locator('.group-tabs button').filter({ hasText: '主桌会议椅' })
  assert.match(await chairGroup.innerText(), /待选 4 件/)
  assert.equal(await page.getByTestId('wizard-select-product').count(), 6)
  await page.getByRole('button', { name: '下一批', exact: true }).click()
  await page.waitForFunction(() => document.querySelectorAll('[data-testid="wizard-select-product"]').length === 1)
  assert.equal(await page.getByTestId('wizard-select-product').count(), 1)
  await page.getByRole('button', { name: '上一批', exact: true }).click()
  await page.waitForFunction(() => document.querySelectorAll('[data-testid="wizard-select-product"]').length === 6)
  assert.equal(await page.getByTestId('wizard-select-product').count(), 6)
  await page.getByRole('button', { name: '下一批', exact: true }).click()
  await page.waitForFunction(() => document.querySelectorAll('[data-testid="wizard-select-product"]').length === 1)
  await page.getByRole('button', { name: '上一批', exact: true }).click()
  await page.waitForFunction(() => document.querySelectorAll('[data-testid="wizard-select-product"]').length === 6)
  const firstSelection = page.waitForResponse(response => response.url().includes('/groups/') && response.url().endsWith('/selection') && response.request().method() === 'PUT')
  await page.getByTestId('wizard-select-product').first().click()
  await firstSelection
  await page.waitForFunction(() => Array.from(document.querySelectorAll('.group-tabs button')).some(button => button.classList.contains('active') && button.textContent?.includes('主桌会议椅')))
  await chairGroup.click()
  await page.getByTestId('wizard-defer-group').click()
  await page.getByRole('heading', { name: '项目清单预览', exact: true }).waitFor()
  assert.equal(await page.getByTestId('wizard-confirm-project').isDisabled(), true, '暂不确定的必需组必须阻断最终确认')
  assert.match(await panel.innerText(), /暂不确定，待确认商品/)
  assert.equal(await page.locator('[data-id^="MWF-"]').count(), 0)
  await page.screenshot({ path: screenshotDir + '/07-deferred-project-list.png', fullPage: true })
  await page.getByRole('button', { name: '返回调整选品', exact: true }).click()
  const finalSelection = page.waitForResponse(response => response.url().includes('/groups/') && response.url().endsWith('/selection') && response.request().method() === 'PUT')
  await page.getByTestId('wizard-select-product').first().click()
  await finalSelection
  await page.getByTestId('wizard-project-list').click()
  await page.getByRole('heading', { name: '项目清单预览', exact: true }).waitFor()
  assert.equal(await page.locator('[data-id^="MWF-"]').count(), 0)
  await page.screenshot({ path: screenshotDir + '/07-project-list.png', fullPage: true })
  await page.setViewportSize({ width: 1100, height: 760 })
  const procurementLayout = await panel.locator('.procurement__row').evaluateAll(rows => rows.map(row => {
    const cells = Array.from(row.children)
    const boxes = cells.map(cell => cell.getBoundingClientRect())
    return {
      cellCount: cells.length,
      columnCount: getComputedStyle(row).gridTemplateColumns.split(' ').length,
      ordered: boxes.every((box, index) => index === 0 || box.left > boxes[index - 1].left),
      centeredOnOneRow: boxes.every(box => Math.abs((box.top + box.height / 2) - (boxes[0].top + boxes[0].height / 2)) < 1),
      detailWrap: getComputedStyle(row.querySelector('small') || row.firstElementChild).overflowWrap,
      numericWhitespace: getComputedStyle(cells[1]).whiteSpace,
    }
  }))
  assert.ok(procurementLayout.length > 0)
  for (const row of procurementLayout) {
    assert.equal(row.cellCount, 6)
    assert.equal(row.columnCount, 6, '清单必须显式定义六列，小计不能落入下一行')
    assert.equal(row.ordered, true, JSON.stringify(row))
    assert.equal(row.centeredOnOneRow, true, '商品、单价和小计必须保持在同一数据行')
    assert.equal(row.numericWhitespace, 'nowrap')
  }
  assert.equal(procurementLayout[1].detailWrap, 'anywhere', '长商品名称和 variantId 必须允许断行')
  assert.equal(await panel.locator('.procurement').evaluate(element => getComputedStyle(element).overflowX), 'auto')
  await page.screenshot({ path: screenshotDir + '/07a-project-list-narrow.png', fullPage: true })
  await page.setViewportSize({ width: 1700, height: 1100 })
  await page.getByTestId('wizard-confirm-project').click()
  await page.getByRole('heading', { name: '项目清单已生成', exact: true }).waitFor()
  await page.getByRole('button', { name: '查看画布', exact: true }).click()
  await panel.waitFor({ state: 'detached' })
  await page.locator('[data-id^="MWF-"]').first().waitFor()
  assert.equal(await page.locator('[data-id^="MWF-"]').count(), 7)
  assert.equal(canvasWrites, 0, '正式画布仅由 confirm 服务端提交，前端不额外 PUT')
  await page.screenshot({ path: screenshotDir + '/08-generated-canvas.png', fullPage: true })

  invalidSpace = true
  await entry.getByTestId('meeting-wizard-start').click()
  await page.getByRole('heading', { name: '当前空间需要重新核对', exact: true }).waitFor()
  await page.getByText('空间几何或现场约束已变化，旧答案已保留，但不能继续作为当前方案', { exact: true }).waitFor()
  assert.equal(await panel.locator('.wizard-option').count(), 0)
  const invalidClosedRefresh = page.waitForResponse(response => response.url().endsWith('/meeting-wizard') && response.request().method() === 'GET')
  await page.getByRole('button', { name: '返回自动布局', exact: true }).click()
  await invalidClosedRefresh
  await panel.waitFor({ state: 'detached' })
  invalidSpace = false
  // 第二轮向导应直接识别并替换上一轮结果，不再先返回一次“已有家具”409。
  await entry.getByTestId('meeting-wizard-start').click()
  await page.getByRole('heading', { name: '项目清单已生成', exact: true }).waitFor()
  await page.getByRole('button', { name: '继续调整选品', exact: true }).click()
  await page.getByRole('button', { name: '更换布局', exact: true }).click()
  await page.getByRole('button', { name: '返回需求核对', exact: true }).first().click()
  const previousLayout = page.getByTestId('wizard-existing-layout-choice')
  await previousLayout.waitFor()
  assert.match(await previousLayout.innerText(), /8 件家具/)
  assert.equal(await page.getByTestId('wizard-generate-layout').count(), 0, '已有布局时应先让用户选择，不再提供会直接 409 的普通生成按钮')
  await previousLayout.scrollIntoViewIfNeeded()
  await page.screenshot({ path: screenshotDir + '/05b-existing-layout-choice.png', fullPage: true })
  const viewPreviousRefresh = page.waitForResponse(response => response.url().endsWith('/meeting-wizard') && response.request().method() === 'GET')
  await page.getByTestId('wizard-view-existing-layout').click()
  await viewPreviousRefresh
  await panel.waitFor({ state: 'detached' })
  assert.equal(await page.locator('[data-id^="MWF-"]').count(), 7)
  assert.equal(await page.locator('[data-id="MANUAL-KEEP"]').count(), 1)
  await entry.getByTestId('meeting-wizard-start').click()
  await page.getByRole('heading', { name: '项目清单已生成', exact: true }).waitFor()
  await page.getByRole('button', { name: '继续调整选品', exact: true }).click()
  await page.getByRole('button', { name: '更换布局', exact: true }).click()
  await page.getByRole('button', { name: '返回需求核对', exact: true }).first().click()
  await previousLayout.waitFor()
  await page.getByTestId('wizard-peak-attendees').fill('5')
  await page.getByRole('button', { name: '更新需求核对', exact: true }).click()
  await page.getByText('需求核对已保存，现在可以生成当前空间的试排布局。', { exact: true }).waitFor()
  const generationsBeforeRestart = candidateGenerations
  await page.getByTestId('wizard-clear-layout-generate').click()
  await page.getByTestId('wizard-layout-card').first().waitFor()
  assert.equal(candidateGenerations, generationsBeforeRestart + 1)
  assert.equal(wizard.existingFurniturePolicy, 'REPLACE_ZONE', '混合家具时，用户明确选择清除本空间现有布局')
  assert.equal(canvasWrites, 0, '第二轮生成候选仍不得额外写正式画布')
  assert.equal(await page.locator('[data-id^="MWF-"]').count(), 7, '新一轮最终确认前保留上一轮正式布局')
  assert.equal(await page.locator('[data-id="MANUAL-KEEP"]').count(), 1, '生成候选时不得提前清除手工家具')
  const closedRefresh = page.waitForResponse(response => response.url().endsWith('/meeting-wizard') && response.request().method() === 'GET')
  await page.getByRole('button', { name: '退出并保存进度', exact: true }).click()
  await closedRefresh
  await panel.waitFor({ state: 'detached' })


  assert.deepEqual(pageErrors, [])
  console.log('PASS: guided layout cards, batched SKU selection, project list, atomic canvas commit and stale-space blocking')
  console.log('Screenshots: ' + screenshotDir)
} finally {
  try { await browser?.close() } finally {
    if (app.exitCode === null) { const exited = once(app, 'exit'); app.kill('SIGTERM'); await exited }
  }
}

async function assertImagesLoaded(panel) {
  await panel.locator('img').first().waitFor()
  await panel.page().waitForFunction(() => Array.from(document.querySelectorAll('[data-testid="meeting-wizard-panel"] img')).every(image => image.complete && image.naturalWidth > 0))
}

async function expectCount(locator, count) {
  await locator.page().waitForFunction(({ selector, expected }) => document.querySelectorAll(selector).length === expected, { selector: '[data-testid="meeting-wizard-entry"]', expected: count })
}





