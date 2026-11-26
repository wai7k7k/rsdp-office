<script setup lang="ts">
import type { MeetingWizardLayoutCandidate } from '~/types/meetingWizard'
const props = defineProps<{ candidate: MeetingWizardLayoutCandidate }>()
const bounds = computed(() => {
  const xs = props.candidate.zone.polygon.map(p => p[0]); const ys = props.candidate.zone.polygon.map(p => p[1])
  const minX = Math.min(...xs); const minY = Math.min(...ys)
  return { minX, minY, width: Math.max(1, Math.max(...xs) - minX), height: Math.max(1, Math.max(...ys) - minY) }
})
const viewBox = computed(() => { const b = bounds.value; const pad = Math.max(b.width, b.height) * .08; return `${b.minX-pad} ${b.minY-pad} ${b.width+pad*2} ${b.height+pad*2}` })
const points = computed(() => (props.candidate.zone.polygon || []).map(p => p.join(',')).join(' '))
const obstacles = computed(() => (props.candidate.zone.obstacles || []).map(item => ({ id: item.obstacleId, points: item.geometry?.outer?.map(p => p.join(',')).join(' ') || '', label: item.label || item.kind })))
const regions = computed(() => (props.candidate.zone.layoutRegions || []).filter(item => item.enabled).map(item => ({ id: item.regionId, points: item.polygonMm.map(p => p.join(',')).join(' ') })))
function table(item: MeetingWizardLayoutCandidate['objects'][number]) { return /TABLE|DESK/.test(item.meetingWizard?.roleCode || '') }
</script>
<template>
  <svg class="layout-preview" :viewBox="viewBox" role="img" :aria-label="candidate.name">
    <polygon :points="points" class="layout-preview__room" />
    <polygon v-for="region in regions" :key="region.id" :points="region.points" class="layout-preview__region" />
    <polygon v-for="obstacle in obstacles" :key="obstacle.id" :points="obstacle.points" class="layout-preview__obstacle"><title>{{ obstacle.label }}</title></polygon>
    <g v-for="item in candidate.objects" :key="item.id" :transform="`rotate(${item.rotation || 0} ${item.x+item.w/2} ${item.y+item.h/2})`">
      <rect :x="item.x" :y="item.y" :width="item.w" :height="item.h" :rx="table(item) ? item.h*.06 : item.w*.22"
        :class="table(item) ? 'layout-preview__table' : 'layout-preview__chair'" />
    </g>
  </svg>
</template>
<style scoped>
.layout-preview { display:block;width:100%;aspect-ratio:1.65;background:#fafafc;border-radius:6px; }
.layout-preview__room { fill:#fff;stroke:#aaaab5;stroke-width:18; }
.layout-preview__region { fill:#f1ecf7;stroke:#b6a4ca;stroke-width:8;stroke-dasharray:35 20; }
.layout-preview__obstacle { fill:#d8d5dc;stroke:#817b89;stroke-width:10; }
.layout-preview__table { fill:#e8e1f2;stroke:#8063a9;stroke-width:12; }
.layout-preview__chair { fill:#dcebe4;stroke:#668777;stroke-width:10; }
</style>
