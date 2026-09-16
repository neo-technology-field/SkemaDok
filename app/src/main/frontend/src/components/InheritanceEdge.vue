<!--
  Inheritance edge — rendered for label "extends" relationships.

  Visually distinct from relationship type edges:
  - Dashed stroke
  - Hollow open-triangle arrowhead (UML generalisation style)
  - Muted colour so it reads as structural metadata, not data flow

  Attaches to the discrete {side, point} anchor SchemaGraph.vue computed
  for it (see useConnectionPoints.js) — inheritance edges share the same
  per-node connection-point pool as relationship edges.
-->
<template>
  <g v-if="nodeGeometry" class="inheritance-edge">
    <line
      :x1="start.x" :y1="start.y"
      :x2="end.x"   :y2="end.y"
      :stroke="selected ? '#93c5fd' : '#6b7db3'"
      stroke-width="1.5"
      stroke-dasharray="6 4"
    />
    <polygon
      v-if="arrowPolygon"
      :points="arrowPolygon"
      fill="none"
      :stroke="selected ? '#93c5fd' : '#6b7db3'"
      stroke-width="1.5"
      stroke-linejoin="round"
    />
  </g>
</template>

<script setup>
import { computed } from 'vue'
import { useVueFlow } from '@vue-flow/core'
import { resolveAnchor } from '../composables/useConnectionPoints.js'

const props = defineProps({
  id:       { type: String,  required: true },
  source:   String,
  target:   String,
  sourceX:  { type: Number, required: true },
  sourceY:  { type: Number, required: true },
  targetX:  { type: Number, required: true },
  targetY:  { type: Number, required: true },
  data:     Object,
  selected: { type: Boolean, default: false }
})

const { findNode } = useVueFlow()

const nodeGeometry = computed(() => {
  const src = findNode(props.source)
  const tgt = findNode(props.target)
  const sw = src?.data?.groupWidth  ?? src?.dimensions?.width
  const sh = src?.data?.groupHeight ?? src?.dimensions?.height
  const tw = tgt?.data?.groupWidth  ?? tgt?.dimensions?.width
  const th = tgt?.data?.groupHeight ?? tgt?.dimensions?.height
  if (!sw || !sh || !tw || !th) return null
  return {
    scx: src.position.x + sw / 2,
    scy: src.position.y + sh / 2,
    sw, sh,
    tcx: tgt.position.x + tw / 2,
    tcy: tgt.position.y + th / 2,
    tw, th
  }
})

// Endpoints resolve to the discrete {side, point} anchor computed by
// SchemaGraph.vue — falls back to box centres if not yet computed.
const endpoints = computed(() => {
  const g = nodeGeometry.value
  if (!g) {
    return {
      start: { x: props.sourceX, y: props.sourceY },
      end:   { x: props.targetX, y: props.targetY }
    }
  }
  const sourceAnchor = props.data?.sourceAnchor
  const targetAnchor = props.data?.targetAnchor
  if (sourceAnchor && targetAnchor) {
    return {
      start: resolveAnchor({ cx: g.scx, cy: g.scy, w: g.sw, h: g.sh }, sourceAnchor),
      end:   resolveAnchor({ cx: g.tcx, cy: g.tcy, w: g.tw, h: g.th }, targetAnchor)
    }
  }
  return {
    start: { x: g.scx, y: g.scy },
    end:   { x: g.tcx, y: g.tcy }
  }
})

const start = computed(() => endpoints.value.start)
const end   = computed(() => endpoints.value.end)

// Hollow open triangle — UML generalisation arrowhead
const arrowPolygon = computed(() => {
  const s = start.value
  const e = end.value
  const dx = e.x - s.x
  const dy = e.y - s.y
  const len = Math.sqrt(dx * dx + dy * dy)
  if (len < 1) return null
  const nx = dx / len
  const ny = dy / len
  const size  = 12
  const theta = Math.PI / 6   // 30° half-angle → slimmer than filled arrow
  const cos   = Math.cos(theta)
  const sin   = Math.sin(theta)
  const lx = e.x - size * (nx * cos + ny * sin)
  const ly = e.y - size * (ny * cos - nx * sin)
  const rx = e.x - size * (nx * cos - ny * sin)
  const ry = e.y - size * (ny * cos + nx * sin)
  return `${e.x},${e.y} ${lx},${ly} ${rx},${ry}`
})
</script>
