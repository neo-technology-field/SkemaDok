<!--
  Inheritance edge — rendered for label "extends" relationships.

  Visually distinct from relationship type edges:
  - Dashed stroke
  - Hollow open-triangle arrowhead (UML generalisation style)
  - Muted colour so it reads as structural metadata, not data flow

  Routed the same way as a relationship edge: when the layout has produced
  bend points for it the line follows them as a polyline and lands flush on
  the border, otherwise it runs straight to the anchor SchemaGraph.vue
  assigned it (see useConnectionPoints.js). Bends are not user-editable here —
  an inheritance edge is structural, so it is only ever routed by the layout.
-->
<template>
  <g v-if="nodeGeometry" class="inheritance-edge">
    <polyline
      :points="svgPoints"
      fill="none"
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
import { computed, inject } from 'vue'
import { useVueFlow } from '@vue-flow/core'
import { resolveAnchor, projectOntoBorder } from '../composables/useConnectionPoints.js'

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

const localWaypoints = inject('localWaypoints')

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

const waypoints = computed(() => localWaypoints?.value?.[props.id] ?? [])

// A routed edge derives its endpoints from its own bend points, which recovers
// the port position the route was drawn for. Otherwise it terminates on the
// anchor SchemaGraph.vue assigned it, falling back to box centres while the
// anchors are still being computed.
const endpoints = computed(() => {
  const g = nodeGeometry.value
  if (!g) {
    return {
      start: { x: props.sourceX, y: props.sourceY },
      end:   { x: props.targetX, y: props.targetY }
    }
  }
  const sourceBox = { cx: g.scx, cy: g.scy, w: g.sw, h: g.sh }
  const targetBox = { cx: g.tcx, cy: g.tcy, w: g.tw, h: g.th }

  const pts = waypoints.value
  if (pts.length > 0) {
    return {
      start: projectOntoBorder(sourceBox, pts[0]),
      end:   projectOntoBorder(targetBox, pts[pts.length - 1])
    }
  }

  const sourceAnchor = props.data?.sourceAnchor
  const targetAnchor = props.data?.targetAnchor
  if (sourceAnchor && targetAnchor) {
    return {
      start: resolveAnchor(sourceBox, sourceAnchor),
      end:   resolveAnchor(targetBox, targetAnchor)
    }
  }
  return {
    start: { x: g.scx, y: g.scy },
    end:   { x: g.tcx, y: g.tcy }
  }
})

const allPoints = computed(() => [endpoints.value.start, ...waypoints.value, endpoints.value.end])

const svgPoints = computed(() => allPoints.value.map(p => `${p.x},${p.y}`).join(' '))

// Hollow open triangle — UML generalisation arrowhead, aligned to the final
// segment so it points correctly on a routed (bent) edge too.
const arrowPolygon = computed(() => {
  const pts = allPoints.value
  const s = pts[pts.length - 2]
  const e = pts[pts.length - 1]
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
