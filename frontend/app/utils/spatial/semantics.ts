import type { ZoneObject } from '~/types/office'
import type { LayoutChannel } from '~/types/layoutPlanning'

export interface SemanticVector { x: number; y: number }
export interface SemanticRect {
  id: string
  minX: number
  minY: number
  maxX: number
  maxY: number
  rotation: number
  centerX: number
  centerY: number
}
export interface ResolvedMeetingRoomSemantics {
  screenNormal: SemanticVector | null
  screenAnchor: SemanticVector | null
  screenWallKey: string | null
  podium: SemanticRect | null
  entrances: SemanticRect[]
  mainEntrance: SemanticRect | null
  channels: LayoutChannel[]
  podiumGapMm: number
}

export function meetingRoomSemantics(zone: ZoneObject): ResolvedMeetingRoomSemantics {
  const input = zone.meetingSemantics
  if (input != null && (typeof input !== 'object' || Array.isArray(input))) throw new Error('会议空间语义格式无效')
  let screenNormal: SemanticVector | null = null
  let screenAnchor: SemanticVector | null = null
  let screenWallKey: string | null = null
  if (input?.screenWall) {
    const { vertexA: a, vertexB: b } = input.screenWall
    const polygon = zone.polygon || []
    if (!Number.isInteger(a) || !Number.isInteger(b) || a < 0 || b < 0 || a >= polygon.length || b >= polygon.length || a === b
      || ((a + 1) % polygon.length !== b && (b + 1) % polygon.length !== a)) throw new Error('屏幕墙必须选择同一条房间边')
    const first = polygon[a], second = polygon[b]
    const dx = second[0] - first[0], dy = second[1] - first[1], length = Math.hypot(dx, dy)
    if (length < 0.01) throw new Error('屏幕墙所在边长度无效')
    let area = 0
    polygon.forEach((point, index) => {
      const next = polygon[(index + 1) % polygon.length]
      area += point[0] * next[1] - next[0] * point[1]
    })
    const direction = area >= 0 ? 1 : -1
    const normal = value => Math.abs(value) < 1e-9 ? 0 : value
    screenNormal = { x: normal(-dy / length * direction), y: normal(dx / length * direction) }
    screenAnchor = { x: (first[0] + second[0]) / 2, y: (first[1] + second[1]) / 2 }
    screenWallKey = `SCREEN_${a}_${b}`
  }

  let podium: SemanticRect | null = null
  if (input?.podium) {
    const { x, y, w, h, rotation } = input.podium
    if (![x, y, w, h, rotation].every(Number.isFinite) || w <= 0 || h <= 0) throw new Error('讲台坐标、尺寸或角度无效')
    const radians = rotation * Math.PI / 180
    const centerX = x + w / 2, centerY = y + h / 2
    const halfW = Math.abs(Math.cos(radians)) * w / 2 + Math.abs(Math.sin(radians)) * h / 2
    const halfH = Math.abs(Math.sin(radians)) * w / 2 + Math.abs(Math.cos(radians)) * h / 2
    podium = { id: 'PODIUM', minX: centerX - halfW, minY: centerY - halfH, maxX: centerX + halfW, maxY: centerY + halfH, rotation, centerX, centerY }
  }

  const entrances: SemanticRect[] = []
  for (const obstacle of zone.obstacles || []) {
    if (obstacle.kind !== 'DOOR_CLEARANCE') continue
    const outer = obstacle.geometry?.outer
    if (!outer || outer.length < 3) throw new Error('门洞标注缺少有效几何')
    const points = outer.map(([x, y]) => {
      if (![x, y].every(Number.isFinite)) throw new Error('门洞标注坐标无效')
      return { x, y: -y }
    })
    const xs = points.map(point => point.x), ys = points.map(point => point.y)
    const minX = Math.min(...xs), maxX = Math.max(...xs), minY = Math.min(...ys), maxY = Math.max(...ys)
    entrances.push({ id: obstacle.obstacleId, minX, minY, maxX, maxY, rotation: 0, centerX: (minX + maxX) / 2, centerY: (minY + maxY) / 2 })
  }
  const mainEntrance = entrances.find(item => item.id === input?.mainEntranceObstacleId) || entrances[0] || null
  const podiumGapMm = input?.podiumGapMm ?? 1200
  if (!Number.isFinite(podiumGapMm) || podiumGapMm < 0) throw new Error('讲台到首排距离无效')
  return {
    screenNormal, screenAnchor, screenWallKey, podium, entrances, mainEntrance,
    channels: zone.layoutPreferences?.channels || [], podiumGapMm,
  }
}
