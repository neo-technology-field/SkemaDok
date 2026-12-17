<!--
  Custom edge that renders a straight-segment polyline with user-moveable bend points (waypoints).

  Waypoints are stored in the parent SchemaGraph via provide/inject rather than in Vue Flow's
  edge data, which avoids triggering a full edge re-init on every drag event.

  Start and end points are computed from node bounding-box intersections so lines touch
  the node border cleanly on whichever side faces the other node (or the first/last waypoint).

  The arrowhead is a plain <polygon> computed in script — no SVG <marker>, so it can never
  lose its reference when the edge re-renders.

  Interactions:
  - Drag a waypoint handle to move the bend point
  - Hover the edge and drag a midpoint handle to insert a new waypoint in one motion
  - Double-click a waypoint handle to remove it
-->
<template>
  <g v-if="nodeGeometry" class="polyline-edge">

    <!-- Wide transparent hit area so the user can click the line more easily -->
    <polyline
        :points="svgPoints"
        class="edge-hitarea"
        fill="none"
        stroke="transparent"
        stroke-width="14"
    />

    <!-- Visible route — rounded corners, lands flush on the node border -->
    <path
        :d="svgPath"
        :style="{ stroke: selected ? 'var(--accent-bright)' : 'var(--amber)' }"
        fill="none"
        stroke-width="1.5"
        stroke-linejoin="round"
    />

    <!-- Arrowhead polygon — always rendered, no marker reference needed -->
    <polygon
        v-if="arrowPolygon"
        :points="arrowPolygon"
        :style="{ fill: selected ? 'var(--accent-bright)' : 'var(--amber)' }"
    />

    <!-- Waypoint handles (draggable; double-click to remove). Hidden for self-loops:
         the badge drag is the only repositioning mechanism there, and showing
         individual handles would let the user break the rectangular shape. -->
    <circle
        v-for="(wp, i) in (isSelfLoop ? [] : waypoints)"
        :key="`wp-${i}`"
        :cx="wp.x"
        :cy="wp.y"
        :style="{ fill: 'var(--bg-elevated)', stroke: selected ? 'var(--accent-bright)' : 'var(--amber)' }"
        class="waypoint-handle"
        r="5"
        stroke-width="1.5"
        @mousedown.stop.prevent="startWaypointDrag(i, $event)"
        @dblclick.stop="removeWaypoint(i)"
    ><title>Drag to move · Double-click to remove</title></circle>

    <!--
      Edge label: rendered before midpoint handles so handles sit on top in SVG z-order.
      Group centred on the label segment midpoint, rotated to follow the exact
      segment angle (clamped to avoid upside-down text). The opaque background rect
      "interrupts" the visible line. When displayProperties is non-empty the rect grows
      downward with a divider and one row per property.
    -->
    <g
        v-if="data?.label"
        :style="isSelfLoop ? { cursor: isDraggingLoop ? 'grabbing' : 'grab' } : {}"
        :transform="`translate(${labelPos.x}, ${labelPos.y}) rotate(${labelAngle})`"
        class="edge-badge"
        @pointerdown="onBadgePointerDown"
    >
      <rect
          :height="labelBgHeight"
          :style="{ fill: selected ? 'var(--accent-dim)' : 'var(--bg-elevated)', stroke: 'var(--amber)' }"
          :width="labelBgWidth"
          :x="-labelBgWidth / 2"
          rx="3"
          stroke-width="0.5"
          y="-9"
      />
      <text
          :style="{ fill: selected ? 'var(--accent-bright)' : 'var(--text-secondary)' }"
          class="edge-label-text"
          dominant-baseline="central"
          font-size="11"
          text-anchor="middle"
          x="0"
          y="0"
      >{{ data.label }}
      </text>
      <template v-if="annotatedDisplayProps.length">
        <line
            :style="{ stroke: 'var(--border-strong)' }"
            :x1="-labelBgWidth / 2 + 4"
            :x2="labelBgWidth / 2 - 4"
            stroke-width="0.75"
            y1="9"
            y2="9"
        />
        <text
            v-for="(prop, i) in annotatedDisplayProps"
            :key="prop.name"
            :style="{
            fill: 'var(--text-muted)',
            textDecoration: prop.marker === 'constrained' ? 'underline solid' : prop.marker === 'indexed' ? 'underline dotted' : 'none'
          }"
            :y="22 + i * 16"
            class="edge-label-text"
            font-size="10"
            text-anchor="middle"
            x="0"
        >{{ prop.name }}
        </text>
      </template>
    </g>

    <!-- Segment midpoint handles — rendered after the badge so they sit on top.
         pointer-events inactive when edge is not hovered so invisible handles
         never silently block badge clicks. -->
    <circle
        v-for="(mp, i) in (isSelfLoop ? [] : segmentMidpoints)"
        :key="`mp-${i}`"
        :cx="mp.x"
        :cy="mp.y"
        :style="{ fill: 'var(--bg-elevated)', stroke: 'var(--amber)' }"
        class="midpoint-handle"
        r="5"
        stroke-width="1.5"
        @mousedown.stop.prevent="insertAndDrag(i, mp, $event)"
    />
  </g>
</template>

<script setup>
import {computed, inject, ref} from 'vue'
import {useVueFlow} from '@vue-flow/core'
import {projectOntoBorder, resolveAnchor} from '../composables/useConnectionPoints.js'
import {chooseLabelSegment, labelAnchor} from '../composables/useEdgeLabel.js'

const props = defineProps({
  id: {type: String, required: true},
  source: String,
  target: String,
  sourceX: {type: Number, required: true},
  sourceY: {type: Number, required: true},
  targetX: {type: Number, required: true},
  targetY: {type: Number, required: true},
  data: Object,
  selected: {type: Boolean, default: false}
})

const {screenToFlowCoordinate, findNode} = useVueFlow()

const localWaypoints = inject('localWaypoints')
const setWaypoints = inject('setWaypoints')

const annotatedDisplayProps = computed(() =>
    props.data?.annotatedDisplayProps
    ?? (props.data?.displayProperties ?? []).map(n => ({name: n, marker: null}))
)

const waypoints = computed(() => localWaypoints?.value?.[props.id] ?? [])

const isSelfLoop = computed(() => props.source === props.target)

// Node geometry (centres + dimensions) — drives all other edge calculations. GroupNodes carry pre-computed dimensions in data to avoid waiting for DOM measurement.
const nodeGeometry = computed(() => {
  const srcNode = findNode(props.source)
  const tgtNode = findNode(props.target)
  const sw = srcNode?.data?.groupWidth ?? srcNode?.dimensions?.width
  const sh = srcNode?.data?.groupHeight ?? srcNode?.dimensions?.height
  const tw = tgtNode?.data?.groupWidth ?? tgtNode?.dimensions?.width
  const th = tgtNode?.data?.groupHeight ?? tgtNode?.dimensions?.height
  if (!sw || !sh || !tw || !th) return null
  return {
    scx: srcNode.position.x + sw / 2,
    scy: srcNode.position.y + sh / 2,
    sw, sh,
    tcx: tgtNode.position.x + tw / 2,
    tcy: tgtNode.position.y + th / 2,
    tw, th
  }
})

// Resolved connection-point anchors (see useConnectionPoints.js) — the per-side attachment points computed with full-graph visibility. Used when the edge has no route of its own; a routed edge derives its endpoints from its own waypoints instead (see projectedEndpoints). The parallel-offset waypoints below are computed relative to THIS specific line rather than the box-centre line, so an asymmetric pair still fans out cleanly instead of crossing.
const resolvedAnchors = computed(() => {
  const geo = nodeGeometry.value
  const sourceAnchor = props.data?.sourceAnchor
  const targetAnchor = props.data?.targetAnchor
  if (!geo || !sourceAnchor || !targetAnchor) return null
  return {
    start: resolveAnchor({cx: geo.scx, cy: geo.scy, w: geo.sw, h: geo.sh}, sourceAnchor),
    end: resolveAnchor({cx: geo.tcx, cy: geo.tcy, w: geo.tw, h: geo.th}, targetAnchor)
  }
})

// Endpoints from the edge own bend points. They take priority before the shared anchor for any non-self-loop with waypoints, from ELK or from a user bend.
const projectedEndpoints = computed(() => {
  const geo = nodeGeometry.value
  const pts = waypoints.value
  if (!geo || isSelfLoop.value || pts.length === 0) return null
  return {
    start: projectOntoBorder({cx: geo.scx, cy: geo.scy, w: geo.sw, h: geo.sh}, pts[0]),
    end: projectOntoBorder({cx: geo.tcx, cy: geo.tcy, w: geo.tw, h: geo.th}, pts[pts.length - 1])
  }
})

const LOOP_SIDES = ['right', 'bottom', 'left', 'top']

/**
 * Returns four waypoints for a rectangular self-loop on the given side.
 *
 * The far leg (WP2 to WP3) is the middle segment, so `labelPos` lands at its centre. The badge box
 * renders there. The x or y of that leg puts the badge centre on the path. The attachment points
 * WP1 and WP4 share one coordinate and sit inside the node bounds. Endpoint logic uses that to
 * select the opposite node faces.
 *
 * For the automatic right side, `stackIndex` moves each loop on the same node further right. That
 * keeps the badges apart. Left, top and bottom loops use stored user waypoints and ignore the
 * stack index.
 */
function loopWaypointsForSide(side, cx, cy, w, h, stackIndex = 0) {
  const STUB = 20                      // minimum clearance between box edge and path corner
  const lbw = labelBgWidth.value      // reltype box width (= vertical extent when rotated 90°)
  const lbh = labelBgHeight.value     // reltype box height
  const halfW = w / 2, halfH = h / 2
  const ax = w * 0.25, ay = h * 0.25   // attachment offset from centre

  switch (side) {
    case 'right': {
      // Vertical far leg: rotated box occupies lbw px vertically — GAP_V must give STUB clearance above/below. Use sharedSelfLoopLbw (max across all co-located self-loops) so every loop on this node gets the same GAP_V → horizontal stub lines are colinear and merge visually.
      const effectiveLbw = props.data?.sharedSelfLoopLbw ?? lbw
      const GAP_V = Math.max(20, effectiveLbw / 2 - halfH + STUB)
      const GAP_H = 20 + stackIndex * (lbh + 10)   // constant increment matching top/bottom
      const rx = cx + halfW + GAP_H + effectiveLbw / 2
      return [
        {x: cx + ax, y: cy - halfH - GAP_V},
        {x: rx, y: cy - halfH - GAP_V},
        {x: rx, y: cy + halfH + GAP_V},
        {x: cx + ax, y: cy + halfH + GAP_V},
      ]
    }
    case 'left': {
      const effectiveLbw = props.data?.sharedSelfLoopLbw ?? lbw
      const GAP_V = Math.max(20, effectiveLbw / 2 - halfH + STUB)
      const GAP_H = 20 + stackIndex * (lbh + 10)
      const rx = cx - halfW - GAP_H - effectiveLbw / 2
      return [
        {x: cx - ax, y: cy + halfH + GAP_V},
        {x: rx, y: cy + halfH + GAP_V},
        {x: rx, y: cy - halfH - GAP_V},
        {x: cx - ax, y: cy - halfH - GAP_V},
      ]
    }
    case 'top': {
      // Horizontal far leg: unrotated box occupies lbw px horizontally — GAP_H gives STUB clearance left/right.
      const GAP_H = Math.max(20, lbw / 2 - halfW + STUB)
      const GAP_V = 20 + stackIndex * (lbh + 10)
      const ry = cy - halfH - GAP_V - lbh / 2
      return [
        {x: cx - halfW - GAP_H, y: cy - ay},
        {x: cx - halfW - GAP_H, y: ry},
        {x: cx + halfW + GAP_H, y: ry},
        {x: cx + halfW + GAP_H, y: cy - ay},
      ]
    }
    case 'bottom': {
      const GAP_H = Math.max(20, lbw / 2 - halfW + STUB)
      const GAP_V = 20 + stackIndex * (lbh + 10)
      const ry = cy + halfH + GAP_V + lbh / 2
      return [
        {x: cx + halfW + GAP_H, y: cy + ay},
        {x: cx + halfW + GAP_H, y: ry},
        {x: cx - halfW - GAP_H, y: ry},
        {x: cx - halfW - GAP_H, y: cy + ay},
      ]
    }
  }
}

/** Returns which side of the node (at cx, cy) the point (px, py) is closest to. */
function nearestSide(cx, cy, px, py) {
  return Math.abs(px - cx) >= Math.abs(py - cy)
      ? (px >= cx ? 'right' : 'left')
      : (py >= cy ? 'bottom' : 'top')
}

/**
 * Virtual waypoints for an edge with no user waypoints.
 *
 * A self-loop uses four waypoints around one side of the node. Automatic loops appear on the right.
 * Each later loop moves further right so the badges stay apart. A user drag stores waypoints on a
 * new side, and stored waypoints replace virtual ones.
 *
 * For parallel edges, two perpendicular offsets separate the bundle and centre its label.
 *
 * Manual waypoints always replace virtual waypoints.
 */
const virtualWaypoints = computed(() => {
  if (isSelfLoop.value) {
    if (waypoints.value.length > 0) return null
    const geo = nodeGeometry.value
    if (!geo) return null
    const stackIndex = props.data?.selfLoopIndex ?? 0
    return loopWaypointsForSide('right', geo.scx, geo.scy, geo.sw, geo.sh, stackIndex)
  }
  const offset = props.data?.parallelOffset ?? 0
  if (offset === 0 || waypoints.value.length > 0) return null
  const geo = nodeGeometry.value
  if (!geo) return null
  const anchors = resolvedAnchors.value
  const start = anchors?.start ?? {x: geo.scx, y: geo.scy}
  const end = anchors?.end ?? {x: geo.tcx, y: geo.tcy}
  const dx = end.x - start.x
  const dy = end.y - start.y
  const len = Math.sqrt(dx * dx + dy * dy)
  if (len < 1) return null
  // Right-hand perpendicular in screen space (y-axis points down)
  const px = dy / len
  const py = -dx / len
  const ox = px * offset
  const oy = py * offset
  return [
    {x: start.x + dx / 3 + ox, y: start.y + dy / 3 + oy},
    {x: start.x + dx * 2 / 3 + ox, y: start.y + dy * 2 / 3 + oy}
  ]
})

/**
 * Computes the start and end points on node borders.
 *
 * A self-loop uses an orthogonal border attachment. The waypoints relative to the node box identify
 * that attachment.
 *
 * Every other edge lands perpendicular on the border. An edge with bends projects the adjacent bend
 * onto the facing side. This recovers the port position of a route. An edge with no bends uses the
 * shared anchor that `SchemaGraph.vue` assigns (see `useConnectionPoints.js`).
 */
const edgeEndpoints = computed(() => {
  const geo = nodeGeometry.value
  if (!geo) {
    return {
      start: {x: props.sourceX, y: props.sourceY},
      end: {x: props.targetX, y: props.targetY}
    }
  }
  const {scx, scy, sw, sh, tcx, tcy, tw, th} = geo

  if (isSelfLoop.value) {
    const pts = waypoints.value.length > 0 ? waypoints.value : virtualWaypoints.value
    if (pts) {
      const first = pts[0]
      const last = pts[pts.length - 1]
      const top = scy - sh / 2
      const bottom = scy + sh / 2
      const right = scx + sw / 2
      const left = scx - sw / 2

      // 4-waypoint rectangular format: WP1 and WP4 share x (right/left loops) or y (top/bottom loops), and that coordinate falls inside the node bounds. Route start/end to the correct opposite faces of the node.
      const sameX = Math.abs(first.x - last.x) < 1
      const sameY = Math.abs(first.y - last.y) < 1
      if (sameX && first.x > left && first.x < right) {
        return first.y < scy
            ? {start: {x: first.x, y: top}, end: {x: last.x, y: bottom}}  // right loop
            : {start: {x: first.x, y: bottom}, end: {x: last.x, y: top}}  // left loop
      }
      if (sameY && first.y > top && first.y < bottom) {
        return first.x < scx
            ? {start: {x: left, y: first.y}, end: {x: right, y: last.y}}  // top loop
            : {start: {x: right, y: first.y}, end: {x: left, y: last.y}}  // bottom loop
      }

      // A routed self-loop (ELK) arrives as an arbitrary orthogonal route whose first and last
      // waypoints sit beside the node on the border. Project them like any routed edge.
      if (pts.length > 2) {
        const geom = {cx: scx, cy: scy, w: sw, h: sh}
        return {
          start: projectOntoBorder(geom, pts[0]),
          end: projectOntoBorder(geom, pts[pts.length - 1])
        }
      }

      // Legacy 2-waypoint fallback for old user-saved layouts
      if (Math.abs(first.x - last.x) < Math.abs(first.y - last.y)) {
        return first.x > scx
            ? {start: {x: right, y: first.y}, end: {x: right, y: last.y}}
            : {start: {x: left, y: first.y}, end: {x: left, y: last.y}}
      } else {
        return first.y < scy
            ? {start: {x: first.x, y: top}, end: {x: last.x, y: top}}
            : {start: {x: first.x, y: bottom}, end: {x: last.x, y: bottom}}
      }
    }
  }

  // Anchor not yet computed (e.g. mid-transition before SchemaGraph.vue's flowEdges recomputes) — fall back to box centres rather than nothing.
  return projectedEndpoints.value ?? resolvedAnchors.value ?? {
    start: {x: scx, y: scy},
    end: {x: tcx, y: tcy}
  }
})

const allPoints = computed(() => {
  const {start, end} = edgeEndpoints.value
  if (waypoints.value.length > 0) return [start, ...waypoints.value, end]
  if (virtualWaypoints.value) return [start, ...virtualWaypoints.value, end]
  return [start, end]
})

const svgPoints = computed(() =>
    allPoints.value.map(p => `${p.x},${p.y}`).join(' ')
)

const CORNER_RADIUS = 8

// Draws the route with rounded corners. Zero-length steps (a projected endpoint that equals the
// first waypoint) are dropped first so they do not consume a corner.
const svgPath = computed(() => {
  const pts = []
  for (const p of allPoints.value) {
    const prev = pts[pts.length - 1]
    if (prev && Math.hypot(p.x - prev.x, p.y - prev.y) < 0.5) continue
    pts.push(p)
  }
  if (pts.length < 2) return ''
  let d = `M ${pts[0].x} ${pts[0].y}`
  for (let i = 1; i < pts.length - 1; i++) {
    const prev = pts[i - 1], cur = pts[i], next = pts[i + 1]
    const inLen = Math.hypot(cur.x - prev.x, cur.y - prev.y)
    const outLen = Math.hypot(next.x - cur.x, next.y - cur.y)
    const r = Math.min(CORNER_RADIUS, inLen / 2, outLen / 2)
    if (r < 0.5) {
      d += ` L ${cur.x} ${cur.y}`
      continue
    }
    const inX = cur.x + (prev.x - cur.x) * r / inLen
    const inY = cur.y + (prev.y - cur.y) * r / inLen
    const outX = cur.x + (next.x - cur.x) * r / outLen
    const outY = cur.y + (next.y - cur.y) * r / outLen
    d += ` L ${inX} ${inY} Q ${cur.x} ${cur.y} ${outX} ${outY}`
  }
  const last = pts[pts.length - 1]
  return `${d} L ${last.x} ${last.y}`
})

// Arrowhead polygon. The tip sits exactly on the target border and the body extends backwards from it, so the whole arrowhead is outside the node's HTML element (which Vue Flow renders above the SVG layer) with no trim needed.
const arrowPolygon = computed(() => {
  const pts = allPoints.value
  if (pts.length < 2) return null
  const tip = pts[pts.length - 1]
  const prev = pts[pts.length - 2]
  const dx = tip.x - prev.x
  const dy = tip.y - prev.y
  const len = Math.sqrt(dx * dx + dy * dy)
  if (len < 1) return null
  const nx = dx / len
  const ny = dy / len
  const size = 10
  const theta = Math.PI / 5  // 36° half-angle
  const cos = Math.cos(theta)
  const sin = Math.sin(theta)
  const lx = tip.x - size * (nx * cos + ny * sin)
  const ly = tip.y - size * (ny * cos - nx * sin)
  const rx = tip.x - size * (nx * cos - ny * sin)
  const ry = tip.y - size * (ny * cos + nx * sin)
  return `${tip.x},${tip.y} ${lx},${ly} ${rx},${ry}`
})

const labelBgWidth = computed(() => {
  const nameWidth = (props.data?.label?.length ?? 4) * 7.5 + 12
  const propWidth = annotatedDisplayProps.value.length > 0
      ? Math.max(...annotatedDisplayProps.value.map(p => p.name.length * 6.5 + 12))
      : 0
  return Math.max(nameWidth, propWidth)
})

const labelBgHeight = computed(() => {
  const n = annotatedDisplayProps.value.length
  return n > 0 ? 18 + n * 16 + 4 : 18
})

// Badge placement lives in useEdgeLabel.js so its rules can be unit-tested.
const labelSegment = computed(() =>
    chooseLabelSegment(allPoints.value, labelBgWidth.value, isSelfLoop.value))

const labelPos = computed(() => labelAnchor(
    labelSegment.value,
    props.data?.siblingIndex ?? 0,
    props.data?.siblingCount ?? 1,
    labelBgWidth.value))

// Exact segment angle clamped to (-90°, 90°] — text never appears upside-down
const labelAngle = computed(() => {
  const seg = labelSegment.value
  if (!seg) return 0
  let angle = Math.atan2(seg.b.y - seg.a.y, seg.b.x - seg.a.x) * 180 / Math.PI
  if (angle > 90) angle -= 180
  if (angle < -90) angle += 180
  return angle
})

// Midpoints of each segment, used as insertion handles
const segmentMidpoints = computed(() => {
  const pts = allPoints.value
  const result = []
  for (let i = 0; i < pts.length - 1; i++) {
    result.push({
      x: (pts[i].x + pts[i + 1].x) / 2,
      y: (pts[i].y + pts[i + 1].y) / 2
    })
  }
  return result
})

function insertAndDrag(segmentIndex, position, event) {
  const updated = [...waypoints.value]
  updated.splice(segmentIndex, 0, {x: position.x, y: position.y})
  setWaypoints?.(props.id, updated)
  startWaypointDrag(segmentIndex, event)
}

function removeWaypoint(index) {
  const updated = [...waypoints.value]
  updated.splice(index, 1)
  setWaypoints?.(props.id, updated)
}

function startWaypointDrag(index, event) {
  event.preventDefault()

  function onMouseMove(e) {
    const pos = screenToFlowCoordinate({x: e.clientX, y: e.clientY})
    const updated = [...waypoints.value]
    updated[index] = {x: pos.x, y: pos.y}
    setWaypoints?.(props.id, updated)
  }

  function onMouseUp() {
    window.removeEventListener('mousemove', onMouseMove)
    window.removeEventListener('mouseup', onMouseUp)
  }

  window.addEventListener('mousemove', onMouseMove)
  window.addEventListener('mouseup', onMouseUp)
}

const isDraggingLoop = ref(false)

/**
 * Intercepts pointerdown on the badge for self-loops. Uses pointer events (not
 * mouse events) so it fires before Vue Flow's canvas-pan handler, which also
 * uses pointerdown.
 */
function onBadgePointerDown(event) {
  if (!isSelfLoop.value) return
  event.stopPropagation()
  startLoopDrag(event)
}

/**
 * Drag handler for the self-loop badge. The arc updates as the mouse moves. On release, the handler
 * stores the waypoints and replaces the virtual defaults.
 *
 * The handler listens on `window`, like `startWaypointDrag`, so it receives events on any SVG
 * element under the cursor.
 *
 * Use **Reset routing** in the annotation panel or double-click a handle to remove it.
 */
function startLoopDrag(event) {
  isDraggingLoop.value = true

  function computeAndApply(e) {
    const geo = nodeGeometry.value
    if (!geo) return
    const flowPos = screenToFlowCoordinate({x: e.clientX, y: e.clientY})
    const side = nearestSide(geo.scx, geo.scy, flowPos.x, flowPos.y)
    const stackIndex = props.data?.selfLoopIndex ?? 0
    setWaypoints?.(props.id, loopWaypointsForSide(side, geo.scx, geo.scy, geo.sw, geo.sh, stackIndex))
  }

  function onMouseMove(e) {
    computeAndApply(e)
  }

  function onMouseUp(e) {
    window.removeEventListener('mousemove', onMouseMove)
    window.removeEventListener('mouseup', onMouseUp)
    isDraggingLoop.value = false
    computeAndApply(e)
  }

  window.addEventListener('mousemove', onMouseMove)
  window.addEventListener('mouseup', onMouseUp)
}
</script>

<style scoped>
.midpoint-handle {
  opacity: 0;
  cursor: crosshair;
  pointer-events: none;
  transition: opacity 0.15s;
}

.polyline-edge:hover .midpoint-handle {
  opacity: 1;
  pointer-events: all;
}

.waypoint-handle {
  opacity: 0;
  cursor: move;
  pointer-events: none;
  transition: opacity 0.15s;
}

.polyline-edge:hover .waypoint-handle {
  opacity: 1;
  pointer-events: all;
}

.edge-hitarea {
  cursor: pointer;
  pointer-events: stroke;
}

.edge-badge {
  pointer-events: all;
}

.edge-label-text {
  pointer-events: none;
  user-select: none;
  font-family: var(--font-mono, monospace);
}
</style>
