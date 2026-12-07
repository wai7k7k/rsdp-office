import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { createServer } from 'node:net'
import { once } from 'node:events'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'
import { createReviewConfirmMock, fulfillReviewConfirm, confirmAllReviews } from './helpers/review-confirm-mock.mjs'

const cwd = fileURLToPath(new URL('../', import.meta.url))
const reservation = createServer()
await new Promise(resolve => reservation.listen(0, '127.0.0.1', resolve))
const port = reservation.address().port
await new Promise(resolve => reservation.close(resolve))
const baseUrl = 'http://127.0.0.1:' + port
const app = spawn(process.execPath, ['.output/server/index.mjs'], { cwd, env: { ...process.env, PORT: String(port), NITRO_PORT: String(port), HOST: '127.0.0.1', NITRO_HOST: '127.0.0.1' }, stdio: 'ignore' })
let browser
try {
  for (let attempt = 0; ; attempt++) {
    try { if ((await fetch(baseUrl)).ok) break } catch {}
    if (attempt >= 75 || app.exitCode !== null) throw new Error('请先执行 pnpm build；独立预览服务未就绪')
    await new Promise(resolve => setTimeout(resolve, 100))
  }
  browser = await chromium.launch({ headless: true, executablePath: process.env.PLAYWRIGHT_EXECUTABLE_PATH || undefined })
  const context = await browser.newContext({ viewport: { width: 1440, height: 1000 } })
  await context.route('**/api/auth/me', route => route.fulfill({ json: { code: 200, data: { userId: 'MOCK-USER', username: 'test', displayName: '测试用户', role: 'USER' } } }))
  const reviewMock = createReviewConfirmMock()
  await context.route('**/api/v1/**', route => {
    if (fulfillReviewConfirm(reviewMock, route)) return
    const path = new URL(route.request().url()).pathname
    const data = path === '/api/v1/office/projects' ? [{ projectId: 'OFFICE-PROJECT-001', name: '门窗门禁测试', leader: { userId: 'MOCK-USER', role: 'LEADER', permissions: ['READ', 'EDIT'] }, floors: [{ projectId: 'OFFICE-PROJECT-001', floorId: 'OFFICE-PROJECT-001', name: '一层' }] }] : null
    return route.fulfill({ contentType: 'application/json', body: JSON.stringify({ code: 200, data }) })
  })
  const page = await context.newPage()
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  const storageKey = 'rsdp-office-v01:MOCK-USER:OFFICE-PROJECT-001'
  const stored = () => page.evaluate(key => JSON.parse(localStorage.getItem(key)), storageKey)
  await page.goto(baseUrl + '/canvas', { waitUntil: 'networkidle' })
  await page.getByRole('button', { name: '加载工装示例（可撤销）', exact: true }).click()
  await page.waitForTimeout(250)
  await page.evaluate(async key => {
    const state = JSON.parse(localStorage.getItem(key))
    state.objects = state.objects.map(item => item.kind === 'zone' ? { ...item, obstacles: [], reviewConfirmation: undefined } : item)
    state.canvasMode = 'overview'
    state.designZoneId = null
    localStorage.setItem(key, JSON.stringify(state))
  }, storageKey)
  await page.reload({ waitUntil: 'networkidle' })
  await page.evaluate(async () => {
    const key = 'rsdp-office-v01:MOCK-USER:OFFICE-PROJECT-001'
    const state = JSON.parse(localStorage.getItem(key))
    await fetch('/api/v1/office/projects/OFFICE-PROJECT-001/canvas', { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ objects: state.objects, files: [], mode: 'overview', revision: state.canvasRevision, blank: false }) })
  })
  const advance = page.getByTestId('advance-layout')
  await confirmAllReviews(page)
  const moreRooms = page.locator('.review-rooms .show-more-rooms')
  if (await moreRooms.count()) await moreRooms.click()
  await page.locator('.review-rooms').getByRole('button', { name: '选择空间 会议室一', exact: true }).click()
  assert.equal(await advance.getAttribute('aria-disabled'), 'true', '复核完成后缺门仍拦截')
  await advance.dispatchEvent('click')
  await page.locator('.review-toast').getByText('尚未标注门洞').waitFor()
  assert.doesNotMatch(page.url(), /mode=design/)

  await page.getByTestId('review-tool-DOOR_CLEARANCE').click()
  await page.waitForTimeout(300)
  const roomPath = page.locator('[data-space-id="ROOM-009"] path').first()
  const box = await roomPath.boundingBox()
  assert.ok(box)
  await page.mouse.click(box.x + box.width / 2, box.y + 1)
  await page.waitForTimeout(250)
  let zone = (await stored()).objects.find(item => item.id === 'ROOM-009')
  assert.equal(zone.obstacles.length, 1)
  assert.equal(zone.obstacles[0].kind, 'DOOR_CLEARANCE')
  assert.equal(zone.obstacles[0].source, 'MANUAL')
  await page.getByTestId('door-window-review').getByText('1 项', { exact: true }).waitFor()

  await page.getByTestId('meeting-semantics').locator('summary').click()
  await page.getByLabel('屏幕墙').selectOption('0-1')
  await page.getByTestId('apply-default-podium').click()
  await page.waitForTimeout(200)
  zone = (await stored()).objects.find(item => item.id === 'ROOM-009')
  assert.deepEqual(zone.meetingSemantics.screenWall, { vertexA: 0, vertexB: 1 })
  assert.equal(zone.meetingSemantics.podium.w, 1200)
  assert.equal(zone.meetingSemantics.podiumGapMm, undefined, '缺省间距不污染旧数据')

  assert.equal(await advance.getAttribute('aria-disabled'), 'false', '会议室一标门后可排版，会议室二缺门不影响')
  await page.locator('.review-rooms').getByRole('button', { name: '选择空间 会议室二', exact: true }).click()
  assert.equal(await advance.getAttribute('aria-disabled'), 'true', '所选会议室缺门仍拦截')
  await page.locator('.review-rooms').getByRole('button', { name: '选择空间 会议室一', exact: true }).click()
  await advance.click()
  await page.waitForURL(url => url.searchParams.get('mode') === 'design' && url.searchParams.get('zoneId') === 'ROOM-009')
  const unmarkedRoomUrl = new URL(page.url())
  unmarkedRoomUrl.searchParams.set('zoneId', 'ROOM-010')
  await page.goto(unmarkedRoomUrl.toString())
  await page.waitForURL(url => url.searchParams.get('mode') !== 'design')
  await page.getByTestId('advance-layout').getAttribute('aria-disabled').then(value => assert.equal(value, 'true'))
  assert.deepEqual(errors, [])
  console.log('门窗门禁 UI 通过：缺门拦截、点击墙边生成 900mm 门、门窗复核、屏幕墙/讲台持久化、标门后进入排版；API 均为模拟。')
} finally {
  try { await browser?.close() } finally {
    if (app.exitCode === null) { const exited = once(app, 'exit'); app.kill('SIGTERM'); await exited }
  }
}
