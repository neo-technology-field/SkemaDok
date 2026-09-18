<!--
  Schema graph canvas built on Vue Flow.

  Each label in the view is a draggable rectangle node (LabelNode).
  Relationship types become directed polyline edges (PolylineEdge).

  Label hierarchy (extendsLabel) can be shown in two modes, toggled by the
  toolbar in the top-left corner:
  - "Edges"  — dashed InheritanceEdge from child to parent (UML open triangle)
  - "Boxes"  — translucent GroupNode container rendered behind child nodes

  Node positions and edge waypoints are persisted to view.layout on every
  change (debounced 600 ms). The layout is loaded from view.layout on mount.
-->
<template>
  <div class="graph-root">
    <VueFlow
        :key="view.name"
        ref="vfRef"
        :edge-types="edgeTypes"
        :edges="flowEdges"
        :edges-updatable="false"
        :min-zoom="0.05"
        :node-types="nodeTypes"
        :nodes="flowNodes"
        :nodes-connectable="false"
        :snap-grid="[20, 20]"
        :snap-to-grid="true"
        multi-selection-key-code="Shift"
        @pane-ready="onPaneReady"
        @nodes-initialized="onNodesInitialized"
        @nodes-change="onNodesChange"
        @node-drag-start="onNodeDragStart"
        @node-drag="onNodeDrag"
        @node-drag-stop="onNodeDragStop"
        @node-click="onNodeClick"
        @edge-click="onEdgeClick"
        @pane-click="onPaneClick"
        @node-context-menu="onNodeContextMenu"
        @edge-context-menu="onEdgeContextMenu"
    >
      <Background :gap="24" pattern-color="#3a3d60"/>
      <Controls :show-interactive="false" position="top-right">
        <template #control-fit-view>
          <ControlButton title="Fit view" @click="fitViewWithLoops()">
            <svg fill="none" height="14" stroke="currentColor" stroke-linecap="round"
                 stroke-linejoin="round" stroke-width="2" viewBox="0 0 24 24" width="14" xmlns="http://www.w3.org/2000/svg">
              <path d="M8 3H5a2 2 0 0 0-2 2v3M21 8V5a2 2 0 0 0-2-2h-3M3 16v3a2 2 0 0 0 2 2h3M16 21h3a2 2 0 0 0 2-2v-3"/>
            </svg>
          </ControlButton>
        </template>
        <ControlButton
            :disabled="isLayingOut"
            :title="isLayingOut ? 'Laying out…' : 'Auto-layout'"
            @click="runAutoLayout"
        >
          <svg fill="none" height="14" stroke="currentColor" stroke-linecap="round"
               stroke-linejoin="round" stroke-width="2.2" viewBox="0 0 24 24"
               width="14" xmlns="http://www.w3.org/2000/svg">
            <path d="M21.5 2v6h-6M2.5 22v-6h6"/>
            <path d="M2 11.5a10 10 0 0 1 18.8-4.3M22 12.5a10 10 0 0 1-18.8 4.2"/>
          </svg>
        </ControlButton>
        <select v-model="layoutAlgo" class="algo-select" title="Layout algorithm">
          <option v-for="algo in LAYOUT_ALGOS" :key="algo.value" :value="algo.value">
            {{ algo.label }}
          </option>
        </select>
        <div v-if="layoutAlgo === 'layered'" class="direction-toggle">
          <button :class="{ active: layoutDirection === 'TB' }" title="Top → Down" @click="layoutDirection = 'TB'">↓
          </button>
          <button :class="{ active: layoutDirection === 'LR' }" title="Left → Right" @click="layoutDirection = 'LR'">→
          </button>
        </div>
      </Controls>

      <Panel class="hierarchy-toolbar" position="top-left">
        <span class="toolbar-label">Hierarchy</span>
        <div class="toolbar-toggle">
          <button
              v-for="mode in HIERARCHY_MODES"
              :key="mode.value"
              :class="{ active: hierarchyMode === mode.value }"
              @click="setHierarchyMode(mode.value)"
          >{{ mode.label }}
          </button>
        </div>
      </Panel>
    </VueFlow>
    <ContextMenu ref="contextMenuRef" :model="contextMenuItems"/>
  </div>
</template>

<script setup>
import {computed, markRaw, nextTick, provide, ref, watch} from 'vue'
import {Panel, useVueFlow, VueFlow} from '@vue-flow/core'
import {Background} from '@vue-flow/background'
import {ControlButton, Controls} from '@vue-flow/controls'
import LabelNode from './LabelNode.vue'
import PolylineEdge from './PolylineEdge.vue'
import InheritanceEdge from './InheritanceEdge.vue'
import GroupNode from './GroupNode.vue'
import {useSchemaStore} from '../stores/schema.js'
import ContextMenu from 'primevue/contextmenu'
import {computeElkLayout} from '../composables/useElkLayout.js'
import {computeAnchors} from '../composables/useConnectionPoints.js'
import {routeEdges} from '../composables/useOrthogonalRouter.js'
import {relDisplayName} from '../utils/format.js'

const props = defineProps({
  view: {type: Object, required: true},
  showCounts: {type: Boolean, default: true}
})

const emit = defineEmits(['select', 'multi-select'])

const store = useSchemaStore()
const nodeTypes = {labelNode: markRaw(LabelNode), groupNode: markRaw(GroupNode)}
const edgeTypes = {polylineEdge: markRaw(PolylineEdge), inheritanceEdge: markRaw(InheritanceEdge)}

const HIERARCHY_MODES = [
  {value: 'none', label: 'None'},
  {value: 'edges', label: 'Edges'},
  {value: 'boxes', label: 'Boxes'}
]

// ---- Snapshots ---------------------------------------------------------

const savedPositions = ref({})
const localWaypoints = ref({})
const hierarchyMode = ref('none')
const isLayingOut = ref(false)

const LAYOUT_ALGOS = [
  {value: 'force', label: 'Force'},
  {value: 'layered', label: 'Hierarchical'},
  {value: 'tree', label: 'Tree'},
  {value: 'stress', label: 'Stress'},
]
const layoutAlgo = ref('force')
const layoutDirection = ref('LR')

const contextMenuRef = ref(null)
const contextMenuItems = ref([])

// Views loaded from disk keep their stored routes so hand-placed bends are not
// thrown away. A view that has never been routed gets one pass once its nodes
// have been measured. Declared before the watch below, which runs immediately.
let _routedOnce = false

watch(() => props.view.name, () => {
  savedPositions.value = Object.assign({}, props.view.layout?.nodes ?? {})
  localWaypoints.value = Object.assign({}, props.view.layout?.edgeWaypoints ?? {})
  hierarchyMode.value = props.view.layout?.hierarchyMode ?? 'none'
  layoutDirection.value = props.view.layout?.routeDirection ?? 'LR'
  _routedOnce = false
}, {immediate: true})

provide('showCounts', computed(() => props.showCounts))
provide('localWaypoints', localWaypoints)
provide('setWaypoints', (edgeId, waypoints) => {
  localWaypoints.value[edgeId] = waypoints
  ensureLayout()
  props.view.layout.edgeWaypoints[edgeId] = waypoints
  debouncedSave()
})

function clearRelWaypoints(relName) {
  const prefix = `${relName}--`
  for (const edgeId of Object.keys(localWaypoints.value)) {
    if (edgeId.startsWith(prefix)) delete localWaypoints.value[edgeId]
  }
  ensureLayout()
  for (const edgeId of Object.keys(props.view.layout.edgeWaypoints)) {
    if (edgeId.startsWith(prefix)) delete props.view.layout.edgeWaypoints[edgeId]
  }
  debouncedSave()
}

provide('clearRelWaypoints', clearRelWaypoints)

// ---- Hierarchy mode ------------------------------------------------

function setHierarchyMode(mode) {
  if (mode === 'boxes') {
    // Bootstrap savedPositions from the current None-mode node positions before
    // hierarchyMode changes so GroupNode sizing has positions for all children,
    // even those never dragged.  flowNodes.value still reflects the None-mode layout here.
    for (const node of flowNodes.value) {
      if (!savedPositions.value[node.id]) {
        savedPositions.value[node.id] = {x: node.position.x, y: node.position.y}
      }
    }
  }
  hierarchyMode.value = mode
  ensureLayout()
  props.view.layout.hierarchyMode = mode
  // Boxes mode replaces parent labels with containers, so every box the router
  // has to avoid is different now.
  requestRouting()
}

// Parent → [children] map for labels in this view
const parentChildMap = computed(() => {
  const map = new Map()
  const viewSet = new Set(props.view.labels)
  for (const label of store.labels) {
    const parent = label.extends ?? label.extendsLabel   // handle both JS and JSON key names
    if (parent && viewSet.has(label.name) && viewSet.has(parent)) {
      if (!map.has(parent)) map.set(parent, [])
      map.get(parent).push(label.name)
    }
  }
  return map
})

// ---- Layout init -------------------------------------------------------

function ensureLayout() {
  if (!props.view.layout) {
    props.view.layout = {nodes: {}, edgeWaypoints: {}, zoom: 1.0, panX: 0.0, panY: 0.0}
  }
  props.view.layout.nodes = props.view.layout.nodes ?? {}
  props.view.layout.edgeWaypoints = props.view.layout.edgeWaypoints ?? {}
}

function gridPosition(index, total) {
  const cols = Math.max(1, Math.ceil(Math.sqrt(total)))
  return {
    x: (index % cols) * 220,
    y: Math.floor(index / cols) * 140
  }
}

// Constraint types that enforce uniqueness — displayed with a solid underline.
// Neo4j 5.x uses the NODE_PROPERTY_UNIQUENESS / RELATIONSHIP_PROPERTY_UNIQUENESS names;
// older versions used the shorter UNIQUENESS / RELATIONSHIP_UNIQUENESS forms.
const UNIQUE_CONSTRAINT_TYPES = new Set([
  'NODE_PROPERTY_UNIQUENESS', 'NODE_KEY',
  'RELATIONSHIP_PROPERTY_UNIQUENESS', 'RELATIONSHIP_KEY',
  'UNIQUENESS', 'RELATIONSHIP_UNIQUENESS',
])

/**
 * Annotates an array of property names with constraint/index markers.
 * Returns objects { name, marker } where marker is 'constrained', 'indexed', or null.
 * LOOKUP indexes are skipped — they cover all tokens, not specific properties.
 */
function annotateProps(entityName, propNames) {
  if (!propNames?.length) return []
  const allConstraints = store.constraints
  const allIndexes = store.indexes
  return propNames.map(name => {
    const hasConstraint = allConstraints.some(c =>
        UNIQUE_CONSTRAINT_TYPES.has(c.type) &&
        c.labelsOrTypes.includes(entityName) &&
        c.properties.includes(name)
    )
    if (hasConstraint) return {name, marker: 'constrained'}
    const hasIndex = allIndexes.some(idx =>
        idx.type !== 'LOOKUP' &&
        idx.state === 'ONLINE' &&
        idx.labelsOrTypes.includes(entityName) &&
        idx.properties.includes(name)
    )
    return {name, marker: hasIndex ? 'indexed' : null}
  })
}

// ---- Flow nodes --------------------------------------------------------

// Node dimensions — updated from drag-stop and from Vue Flow's ResizeObserver via onNodesChange.
const nodeDimensions = ref({})

const flowNodes = computed(() => {
  const viewLabelSet = new Set(props.view.labels)
  const allViewLabels = store.labels.filter(l => viewLabelSet.has(l.name))

  // TAGs whose taggedEntities overlap with the view are shown as chips on those entity nodes — not standalone.
  const absorbedTags = new Set()
  for (const label of allViewLabels) {
    if (label.role === 'TAG' && label.taggedEntities?.length) {
      if (label.taggedEntities.some(e => viewLabelSet.has(e))) {
        absorbedTags.add(label.name)
      }
    }
  }

  // A TAG chip appears on each of its taggedEntities that is present in the view.
  const chipTagsByEntity = {}
  for (const label of allViewLabels) {
    if (absorbedTags.has(label.name)) {
      for (const entityName of label.taggedEntities) {
        if (viewLabelSet.has(entityName)) {
          ;(chipTagsByEntity[entityName] ??= []).push(label.name)
        }
      }
    }
  }
  for (const chips of Object.values(chipTagsByEntity)) {
    chips.sort()
  }

  const labels = allViewLabels.filter(l => !absorbedTags.has(l.name))

  if (hierarchyMode.value !== 'boxes' || parentChildMap.value.size === 0) {
    return labels.map((label, i) => {
      const saved = savedPositions.value[label.name]
      return {
        id: label.name,
        type: 'labelNode',
        position: saved ? {x: saved.x, y: saved.y} : gridPosition(i, labels.length),
        data: {
          label,
          chipTags: chipTagsByEntity[label.name] ?? [],
          annotatedDisplayProps: annotateProps(label.name, label.displayProperties),
        },
        // Reset width/height — when switching out of boxes mode, Vue Flow keeps
        // the wrapper's previously-applied width/height from the groupNode style.
        style: {width: 'auto', height: 'auto'}
      }
    })
  }

  // Boxes mode: parent labels become GroupNodes (same id, sized to contain children).
  // Children remain regular LabelNodes at their absolute positions.
  // Relationship edges are rerouted to the GroupNode in flowEdges, so the GroupNode
  // id must match the parent label name — which it does.
  const parentNames = new Set(parentChildMap.value.keys())
  const PAD_L = 14   // small left margin — child appears left-aligned in the container
  const PAD_R = 36
  const PAD_T = 14   // gap between last section and first child
  const PAD_B = 20
  const HEADER_H = 38   // approximate rendered height of the header row
  const PROP_ROW_H = 21   // row pitch: 18px height + 3px gap (matches LabelNode CSS)

  return labels.map((label, i) => {
    const saved = savedPositions.value[label.name]

    if (parentNames.has(label.name)) {
      // Extra vertical space above children for the header and any displayProperties.
      const propsH = (label.displayProperties?.length ?? 0) * PROP_ROW_H
      const topOffset = HEADER_H + propsH + PAD_T

      const childBounds = (parentChildMap.value.get(label.name) ?? [])
          .map(n => {
            const pos = savedPositions.value[n]
            const dims = nodeDimensions.value[n]
            return pos ? {x: pos.x, y: pos.y, w: dims?.width ?? 160, h: dims?.height ?? 80} : null
          })
          .filter(Boolean)

      if (childBounds.length > 0) {
        const minX = Math.min(...childBounds.map(p => p.x)) - PAD_L
        const minY = Math.min(...childBounds.map(p => p.y)) - topOffset
        const maxX = Math.max(...childBounds.map(p => p.x + p.w)) + PAD_R
        const maxY = Math.max(...childBounds.map(p => p.y + p.h)) + PAD_B
        const groupWidth = Math.max(maxX - minX, 200)
        const groupHeight = Math.max(maxY - minY, 80)
        return {
          id: label.name,
          type: 'groupNode',
          position: {x: minX, y: minY},
          style: {width: `${groupWidth}px`, height: `${groupHeight}px`},
          data: {
            label,
            groupWidth,
            groupHeight,
            chipTags: chipTagsByEntity[label.name] ?? [],
            annotatedDisplayProps: annotateProps(label.name, label.displayProperties)
          },
          zIndex: 0,
          selectable: true,
          draggable: true
        }
      }
    }

    return {
      id: label.name,
      type: 'labelNode',
      position: saved ? {x: saved.x, y: saved.y} : gridPosition(i, labels.length),
      data: {
        label,
        chipTags: chipTagsByEntity[label.name] ?? [],
        annotatedDisplayProps: annotateProps(label.name, label.displayProperties)
      },
      zIndex: 1001
    }
  })
})

// ---- Flow edges --------------------------------------------------------

const flowEdges = computed(() => {
  const viewLabelSet = new Set(props.view.labels)

  // In boxes mode, relationship edges are rerouted to the GroupNode (outer box)
  // rather than the child LabelNode, so the visual terminus is the container border.
  const childToParent = new Map()
  if (hierarchyMode.value === 'boxes') {
    for (const [parent, children] of parentChildMap.value) {
      for (const child of children) {
        childToParent.set(child, parent)
      }
    }
  }

  // Relationship type edges with parallel-offset detection
  const seen = new Set()
  const candidates = []
  for (const relName of props.view.relationshipTypes) {
    const rel = store.relationshipTypes.find(r => r.name === relName)
    if (!rel) continue
    for (const conn of (rel.connections ?? [])) {
      for (const startLabel of conn.startLabels.filter(l => viewLabelSet.has(l))) {
        for (const endLabel of conn.endLabels.filter(l => viewLabelSet.has(l))) {
          const effectiveStart = childToParent.get(startLabel) ?? startLabel
          const effectiveEnd = childToParent.get(endLabel) ?? endLabel
          // Skip only when box-mode remapping collapsed two *different* labels onto the same
          // group node. Genuine self-loops (start === end already) must pass through.
          if (effectiveStart === effectiveEnd && startLabel !== endLabel) continue
          const key = `${relName}|${effectiveStart}|${effectiveEnd}`
          if (seen.has(key)) continue
          seen.add(key)
          candidates.push({
            relName,
            displayName: relDisplayName(rel),
            start: effectiveStart,
            end: effectiveEnd,
            displayProperties: rel.displayProperties ?? [],
            annotatedDisplayProps: annotateProps(relName, rel.displayProperties)
          })
        }
      }
    }
  }

  const groups = {}
  for (const c of candidates) {
    const sorted = [c.start, c.end].sort()
    const key = sorted.join('||')
    ;(groups[key] ??= {canonical: sorted[0], items: []}).items.push(c)
  }

  const SPACING = 50
  const edges = []
  for (const {canonical, items: group} of Object.values(groups)) {
    const n = group.length

    // Pre-compute the shared lbw for self-loops in this group so that all loops
    // on the same node use the same GAP_V and the same far-leg offset — this
    // makes the horizontal stub lines colinear (they merge visually) and gives
    // equal spacing between stacked loops on right/left sides.
    const selfLoops = group.filter(c => c.start === c.end)
    const sharedSelfLoopLbw = selfLoops.length > 0
        ? Math.max(...selfLoops.map(c => Math.max(
            c.displayName.length * 7.5 + 12,
            ...(c.displayProperties.length
                ? c.displayProperties.map(p => p.length * 6.5 + 12)
                : [0])
        )))
        : null

    // Badge staggering counts only the edges the router actually pairs up,
    // which excludes self-loops — they are placed around their own node.
    const linked = group.filter(c => c.start !== c.end)

    group.forEach((c, idx) => {
      const isSelf = c.start === c.end
      let parallelOffset = (!isSelf && n > 1) ? (idx - (n - 1) / 2) * SPACING : 0
      // Reverse-direction edges have their perpendicular vector flipped in
      // virtualWaypoints; negate the scalar so the absolute displacement is
      // symmetric about the centre line regardless of edge direction.
      if (parallelOffset !== 0 && c.start !== canonical) {
        parallelOffset = -parallelOffset
      }
      // No sourceHandle/targetHandle: PolylineEdge computes its own endpoints
      // from the node geometry and the edge's own bend points, so pinning them
      // to a fixed side would only fight the route.
      edges.push({
        id: `${c.relName}--${c.start}--${c.end}`,
        source: c.start,
        target: c.end,
        type: 'polylineEdge',
        data: {
          label: c.displayName, parallelOffset,
          selfLoopIndex: isSelf ? idx : undefined,
          sharedSelfLoopLbw: isSelf ? sharedSelfLoopLbw : undefined,
          displayProperties: c.displayProperties,
          annotatedDisplayProps: c.annotatedDisplayProps,
          // Position within the group of edges joining this pair of labels.
          // PolylineEdge staggers the badges along the run so they do not
          // land on top of each other (see labelPos).
          siblingIndex: isSelf ? 0 : linked.indexOf(c),
          siblingCount: isSelf ? 1 : linked.length,
        }
      })
    })
  }

  // Inheritance edges (only in 'edges' mode, only when both endpoints are in the view)
  if (hierarchyMode.value === 'edges') {
    for (const [parentName, childNames] of parentChildMap.value) {
      if (!viewLabelSet.has(parentName)) continue
      for (const childName of childNames) {
        if (!viewLabelSet.has(childName)) continue
        edges.push({
          id: `__extends__${childName}`,
          source: childName,
          target: parentName,
          type: 'inheritanceEdge',
          data: {}
        })
      }
    }
  }

  // Connection-point assignment: edges attach to the side nearest their other
  // endpoint and are spread evenly along it in an order that keeps edges
  // sharing a side from crossing. Computed once here because it needs
  // full-graph visibility. A routed edge overrides this with its own bend
  // points; this governs hand-placed nodes and the position-only algorithms.
  const nodeGeom = new Map()
  for (const node of flowNodes.value) {
    const w = node.data?.groupWidth ?? nodeDimensions.value[node.id]?.width ?? 160
    const h = node.data?.groupHeight ?? nodeDimensions.value[node.id]?.height ?? 80
    nodeGeom.set(node.id, {cx: node.position.x + w / 2, cy: node.position.y + h / 2, w, h})
  }
  const anchors = computeAnchors(
      nodeGeom,
      edges.map(e => ({id: e.id, source: e.source, target: e.target, isSelfLoop: e.source === e.target}))
  )
  for (const edge of edges) {
    const anchor = anchors.get(edge.id)
    if (!anchor) continue
    edge.data.sourceAnchor = anchor.sourceAnchor
    edge.data.targetAnchor = anchor.targetAnchor
  }

  return edges
})

// ---- Save --------------------------------------------------------------

let saveTimer = null

function debouncedSave() {
  clearTimeout(saveTimer)
  saveTimer = setTimeout(() => store.markEdited(), 600)
}

function onNodesChange(changes) {
  let measured = false
  for (const change of changes) {
    if (change.type === 'dimensions' && change.dimensions) {
      nodeDimensions.value[change.id] = {width: change.dimensions.width, height: change.dimensions.height}
      measured = true
    }
  }
  // A held routing request (see requestRouting) is usually waiting on exactly
  // this: the size of a box that was added a moment ago.
  if (measured && _routeRequested) requestRouting()
}

// ---- GroupNode drag: children follow in real-time -----------------------

// Snapshot taken at drag-start so onNodeDrag can compute exact deltas.
const groupDragSnapshot = ref(null)

function onNodeDragStart({node}) {
  if (hierarchyMode.value !== 'boxes' || !parentChildMap.value.has(node.id)) return
  const children = parentChildMap.value.get(node.id) ?? []
  const childPositions = {}
  for (const name of children) {
    const pos = savedPositions.value[name]
    if (pos) childPositions[name] = {x: pos.x, y: pos.y}
  }
  groupDragSnapshot.value = {
    groupId: node.id,
    naturalX: node.position.x,
    naturalY: node.position.y,
    childPositions
  }
}

function onNodeDrag({node}) {
  const snap = groupDragSnapshot.value
  if (!snap || snap.groupId !== node.id) return
  const dx = node.position.x - snap.naturalX
  const dy = node.position.y - snap.naturalY
  for (const [name, startPos] of Object.entries(snap.childPositions)) {
    savedPositions.value[name] = {x: Math.round(startPos.x + dx), y: Math.round(startPos.y + dy)}
  }
}

// Snaps the dropped node's centre Y to the nearest other node's centre Y if within this threshold.
const CENTRE_SNAP_PX = 12

function onNodeDragStop({node}) {
  ensureLayout()

  if (hierarchyMode.value === 'boxes' && parentChildMap.value.has(node.id)) {
    const snap = groupDragSnapshot.value
    if (snap && snap.groupId === node.id) {
      const dx = node.position.x - snap.naturalX
      const dy = node.position.y - snap.naturalY
      for (const [name, startPos] of Object.entries(snap.childPositions)) {
        const newPos = {x: Math.round(startPos.x + dx), y: Math.round(startPos.y + dy)}
        props.view.layout.nodes[name] = newPos
        savedPositions.value[name] = newPos
      }
    } else {
      // No snapshot (drag started before boxes mode was active) — commit current state.
      for (const name of parentChildMap.value.get(node.id) ?? []) {
        const pos = savedPositions.value[name]
        if (pos) props.view.layout.nodes[name] = pos
      }
    }
    groupDragSnapshot.value = null
    requestRouting()
    return
  }

  // LabelNode drag: record position, then centre-snap if close to another node's centre Y.
  const nodeH = node.dimensions?.height
  let pos = {x: node.position.x, y: node.position.y}

  if (nodeH) {
    const centreY = pos.y + nodeH / 2
    for (const [otherId, otherSaved] of Object.entries(savedPositions.value)) {
      if (otherId === node.id) continue
      const otherH = nodeDimensions.value[otherId]?.height
      if (!otherH) continue
      const otherCentreY = otherSaved.y + otherH / 2
      if (Math.abs(centreY - otherCentreY) <= CENTRE_SNAP_PX) {
        pos = {x: pos.x, y: Math.round(otherCentreY - nodeH / 2)}
        break
      }
    }
  }

  props.view.layout.nodes[node.id] = pos
  savedPositions.value[node.id] = pos
  if (node.dimensions) {
    nodeDimensions.value[node.id] = {width: node.dimensions.width, height: node.dimensions.height}
  }
  // The node stays exactly where it was dropped. Only the edges are redrawn.
  requestRouting()
}

// ---- External label addition -------------------------------------------

function findPlacement(labelName) {
  const EST_W = 240, EST_H = 60, MARGIN = 30, LOOP_EXTENT = 150

  // Identify nodes that carry a self-loop in this view
  const selfLoopNodes = new Set()
  for (const relName of props.view.relationshipTypes) {
    const rel = store.relationshipTypes.find(r => r.name === relName)
    if (!rel) continue
    for (const conn of (rel.connections ?? [])) {
      for (const l of conn.startLabels) {
        if (conn.endLabels.includes(l) && props.view.labels.includes(l)) selfLoopNodes.add(l)
      }
    }
  }

  // Build occupied bounding boxes: existing nodes + self-loop extents + stored waypoints
  const occupied = []
  for (const [id, pos] of Object.entries(savedPositions.value)) {
    const w = nodeDimensions.value[id]?.width ?? 220
    const h = nodeDimensions.value[id]?.height ?? 50
    occupied.push({x1: pos.x - MARGIN, y1: pos.y - MARGIN, x2: pos.x + w + MARGIN, y2: pos.y + h + MARGIN})
    if (selfLoopNodes.has(id)) {
      occupied.push({
        x1: pos.x - LOOP_EXTENT, y1: pos.y - LOOP_EXTENT,
        x2: pos.x + w + LOOP_EXTENT, y2: pos.y + h + LOOP_EXTENT,
      })
    }
  }
  for (const wps of Object.values(props.view.layout?.edgeWaypoints ?? {})) {
    for (const wp of wps) occupied.push({x1: wp.x - 40, y1: wp.y - 40, x2: wp.x + 40, y2: wp.y + 40})
  }

  // Prefer y near schema-adjacent labels already on the canvas
  const relatedPositions = []
  for (const rel of store.relationshipTypes) {
    for (const conn of (rel.connections ?? [])) {
      const peers = conn.startLabels.includes(labelName) ? conn.endLabels
          : conn.endLabels.includes(labelName) ? conn.startLabels : []
      for (const peer of peers) {
        const p = savedPositions.value[peer]
        if (p && peer !== labelName) relatedPositions.push(p)
      }
    }
  }

  const positions = Object.values(savedPositions.value)
  const refPositions = relatedPositions.length > 0 ? relatedPositions : positions
  const startY = refPositions.length > 0
      ? Math.round(refPositions.reduce((s, p) => s + p.y, 0) / refPositions.length / 20) * 20
      : 0

  // Start x beyond the rightmost occupied content (including self-loop extents and waypoints)
  let maxRight = 0
  for (const [id, pos] of Object.entries(savedPositions.value)) {
    const w = nodeDimensions.value[id]?.width ?? 220
    maxRight = Math.max(maxRight, pos.x + w + (selfLoopNodes.has(id) ? LOOP_EXTENT : 0))
  }
  for (const wps of Object.values(props.view.layout?.edgeWaypoints ?? {})) {
    for (const wp of wps) maxRight = Math.max(maxRight, wp.x + 40)
  }

  let startX
  if (relatedPositions.length > 0) {
    startX = Math.round(relatedPositions.reduce((s, p) => s + p.x, 0) / relatedPositions.length)
  } else {
    startX = positions.length > 0 ? maxRight + MARGIN : 0
  }

  function overlaps(x, y) {
    return occupied.some(b => x < b.x2 && x + EST_W > b.x1 && y < b.y2 && y + EST_H > b.y1)
  }

  const dxOffsets = relatedPositions.length > 0 ? [-560, -280, 0, 280, 560, 840] : [0, 280, 560, 840]
  for (const dy of [0, -140, 140, -280, 280, -420, 420]) {
    for (const dx of dxOffsets) {
      const x = startX + dx, y = startY + dy
      if (!overlaps(x, y)) return {x: Math.round(x), y: Math.round(y)}
    }
  }
  return {x: Math.round(maxRight + 300), y: Math.round(startY)}
}

/**
 * Builds the ELK input from the RENDERED graph rather than from view.labels /
 * view.relationshipTypes.
 *
 * This matters in Boxes mode, where flowEdges remaps relationship edges onto
 * GroupNode ids: building from view.* there produces waypoint keys that no
 * rendered edge ever looks up, so the routes silently vanish. Taking the
 * rendered graph also brings inheritance edges into the layout, which keeps
 * them routed the same way as everything else in Edges mode.
 *
 * A GroupNode and its children must not both be submitted. The group's
 * position is DERIVED from its children's bounds, not stored, so ELK placing
 * the two independently would just produce overlap that the next recompute
 * undoes. Only top-level shapes go in — groups (at their derived size) and
 * ungrouped labels — and a group that moves carries its children along (see
 * applyLayoutPositions).
 */
function buildLayoutGraph() {
  const groupIds = new Set(
      flowNodes.value.filter(node => node.type === 'groupNode').map(node => node.id))
  const grouped = new Set()
  for (const groupId of groupIds) {
    for (const childName of parentChildMap.value.get(groupId) ?? []) grouped.add(childName)
  }

  const topLevel = flowNodes.value.filter(node => !grouped.has(node.id))
  const nodeIds = new Set(topLevel.map(node => node.id))
  const positions = {}
  const dimensions = {}
  const unmeasured = []

  for (const node of topLevel) {
    positions[node.id] = {x: node.position.x, y: node.position.y}
    const width = node.data?.groupWidth ?? nodeDimensions.value[node.id]?.width
    const height = node.data?.groupHeight ?? nodeDimensions.value[node.id]?.height
    if (width && height) {
      dimensions[node.id] = {width, height}
    } else {
      unmeasured.push(node.id)
    }
  }

  const edges = flowEdges.value
      .filter(edge => edge.source !== edge.target)
      .filter(edge => nodeIds.has(edge.source) && nodeIds.has(edge.target))
      .map(edge => ({id: edge.id, source: edge.source, target: edge.target, label: edge.data?.label}))

  return {nodes: topLevel.map(node => ({id: node.id})), edges, dimensions, positions, unmeasured, groupIds}
}

/**
 * Commits ELK's positions. A GroupNode has no position of its own to write, so
 * it is moved by translating its children — which is what its derived bounds
 * follow.
 */
function applyLayoutPositions(newPositions, graph, onlyNodeId = null) {
  for (const [id, pos] of Object.entries(newPositions)) {
    if (onlyNodeId && id !== onlyNodeId) continue
    const before = graph.positions[id]
    if (graph.groupIds.has(id)) {
      if (!before) continue
      const dx = pos.x - before.x
      const dy = pos.y - before.y
      if (dx === 0 && dy === 0) continue
      for (const childName of parentChildMap.value.get(id) ?? []) {
        const current = savedPositions.value[childName]
        if (!current) continue
        const moved = {x: Math.round(current.x + dx), y: Math.round(current.y + dy)}
        savedPositions.value[childName] = moved
        props.view.layout.nodes[childName] = moved
      }
    } else {
      savedPositions.value[id] = pos
      props.view.layout.nodes[id] = pos
    }
  }
}

async function runAutoLayout() {
  if (isLayingOut.value || props.view.labels.length < 2) return

  const graph = buildLayoutGraph()
  if (graph.nodes.length < 2) return
  // Port spacing is computed from the node height, so an unmeasured node does
  // not merely land in the wrong place — it makes every edge on it attach in
  // the wrong place. Better to do nothing and let the user click again once
  // the DOM has settled.
  if (graph.unmeasured.length > 0) {
    console.warn('Auto-layout skipped: node dimensions not measured yet', graph.unmeasured)
    return
  }

  isLayingOut.value = true
  try {
    const {nodes: newPositions} = await computeElkLayout(
        graph.nodes, graph.edges, graph.dimensions, layoutAlgo.value,
        {direction: layoutDirection.value})

    ensureLayout()
    applyLayoutPositions(newPositions, graph)

    // Self-loops revert to their auto-placed geometry; everything else is
    // routed fresh over the new positions.
    localWaypoints.value = {}
    props.view.layout.edgeWaypoints = {}
    props.view.layout.routeDirection = layoutAlgo.value === 'layered' ? layoutDirection.value : null

    await nextTick()
    requestRouting()
    _routedOnce = true

    await nextTick()
    fitViewWithLoops(0.15)
  } finally {
    isLayingOut.value = false
  }
}

/**
 * Node rectangles exactly as rendered, which is what the router needs. A
 * GroupNode carries its size in data because it is applied as a CSS style
 * rather than measured.
 */
function renderedBoxes(skip = new Set()) {
  const boxes = {}
  for (const node of flowNodes.value) {
    if (skip.has(node.id)) continue
    const width = node.data?.groupWidth ?? nodeDimensions.value[node.id]?.width
    const height = node.data?.groupHeight ?? nodeDimensions.value[node.id]?.height
    if (width && height) {
      boxes[node.id] = {x: node.position.x, y: node.position.y, width, height}
    }
  }
  return boxes
}

/**
 * Re-routes every edge over the current node positions.
 *
 * Runs after any change that moves a box — a layout run, a drag, a label added
 * or removed, a hierarchy-mode switch — so the drawing follows one set of rules
 * regardless of how the boxes got where they are. The layout algorithms only
 * place nodes; this is what makes the edges look the way they do.
 *
 * Self-loops are left alone: PolylineEdge places them around one side of their
 * node and nothing here would improve on that.
 *
 * Returns false when it could not run because a box has not been measured yet.
 */
function routeAllEdges() {
  const nodes = flowNodes.value
  if (nodes.length === 0) return true

  const boxes = renderedBoxes()
  // A freshly added label has no measured size until Vue Flow's ResizeObserver
  // fires. Routing against a partial set would drop every edge touching it, so
  // wait for the measurement rather than write a half-empty result.
  if (Object.keys(boxes).length < nodes.length) return false

  const edges = flowEdges.value
      .filter(edge => edge.source !== edge.target)
      .map(edge => ({id: edge.id, source: edge.source, target: edge.target}))

  const routes = edges.length > 0 ? routeEdges(boxes, edges) : {}

  ensureLayout()
  const loops = {}
  for (const edge of flowEdges.value) {
    if (edge.source !== edge.target) continue
    const stored = localWaypoints.value[edge.id]
    if (stored) loops[edge.id] = stored
  }

  localWaypoints.value = {...loops, ...routes}
  props.view.layout.edgeWaypoints = {...loops, ...routes}
  debouncedSave()
  return true
}

// Routing is requested by everything that moves a box, but it can only run once
// every box has a measured size. The request is therefore held until it can be
// satisfied, and onNodesChange retries it as measurements arrive.
let _routeRequested = false
let _fitAfterRouting = false

/**
 * @param {boolean} [fit]  refit the viewport once routing succeeds. Used when
 *   labels were added, since their ring placement usually lands off-screen.
 */
function requestRouting(fit = false) {
  _routeRequested = true
  _fitAfterRouting = _fitAfterRouting || fit
  nextTick(() => {
    if (!_routeRequested) return
    if (!routeAllEdges()) return
    _routeRequested = false
    if (_fitAfterRouting) {
      _fitAfterRouting = false
      nextTick(() => fitViewWithLoops(0.12))
    }
  })
}

function routeOnceIfUnrouted() {
  if (_routedOnce) return
  const hasRoutes = flowEdges.value.some(edge =>
      edge.source !== edge.target && localWaypoints.value[edge.id]?.length > 0)
  _routedOnce = true
  if (!hasRoutes) requestRouting()
}

// Called after a label has been added to props.view.labels by any path.
// Assigns a canvas position if none is saved, and auto-adds any relationship
// type whose both endpoints are now in the view (including self-loops).
function afterLabelAdded(labelName) {
  ensureLayout()
  if (!savedPositions.value[labelName]) {
    const pos = findPlacement(labelName)
    savedPositions.value[labelName] = pos
    props.view.layout.nodes[labelName] = pos
  }
  const labelSet = new Set(props.view.labels)
  for (const rel of store.relationshipTypes) {
    if (props.view.relationshipTypes.includes(rel.name)) continue
    if ((rel.connections ?? []).some(conn =>
        conn.startLabels.some(l => labelSet.has(l)) &&
        conn.endLabels.some(l => labelSet.has(l)))) {
      props.view.relationshipTypes.push(rel.name)
    }
  }
  // The new label and its edges are only in flowNodes/flowEdges after the next
  // tick, and the router reads those.
  requestRouting(true)
}

function addLabelToView(labelName) {
  if (props.view.labels.includes(labelName)) return
  props.view.labels.push(labelName)
  afterLabelAdded(labelName)
}

// SchemaGraph is the parent of VueFlow; useVueFlow() here creates a separate empty store
// (inject(VueFlow) cannot reach what a child provides). Node-lookup and viewport operations
// use vfRef — a template ref on <VueFlow> that gives the correctly-scoped store directly.
const {getSelectedNodes} = useVueFlow()
const vfRef = ref(null)

// Plain booleans (not reactive refs) avoid reactive-dependency issues in production.
let _paneReady = false
let _nodesReady = false
let _initFitDone = false

function _attemptInitFit() {
  if (_initFitDone || !_paneReady || !_nodesReady) return
  _initFitDone = true
  routeOnceIfUnrouted()
  fitViewWithLoops()
}

function onPaneReady() {
  _paneReady = true;
  _attemptInitFit()
}

function onNodesInitialized() {
  _nodesReady = true;
  _attemptInitFit()
}

/**
 * Returns the bounding box of a single auto-placed self-loop edge. All self-loops
 * are placed on the right side by default; selfLoopIndex K pushes the far leg further
 * right by K * (lbh + 10) px to match PolylineEdge's loopWaypointsForSide stacking.
 *
 * @param {string}  source         - node id
 * @param {number}  selfLoopIndex  - per-node self-loop counter (0-based)
 * @param {string}  label          - relationship display name (fallback for lbw)
 * @param {number|null} sharedLbw  - pre-computed max lbw across all self-loops on this node
 * @returns {{ minX: number, minY: number, maxX: number, maxY: number } | null}
 */
function selfLoopBounds(source, selfLoopIndex, label, sharedLbw) {
  const node = vfRef.value?.findNode?.(source)
  if (!node) return null
  const w = node.dimensions?.width ?? 160
  const h = node.dimensions?.height ?? 40
  const cx = node.position.x + w / 2
  const cy = node.position.y + h / 2
  const halfH = h / 2
  const lbw = sharedLbw ?? ((label?.length ?? 4) * 7.5 + 12)
  const lbh = 18
  const STUB = 20
  // Mirror the right-side geometry from PolylineEdge's loopWaypointsForSide.
  // GAP_H uses lbh + 10 (constant) so spacing matches top/bottom and is equal across loops.
  const GAP_V = Math.max(20, lbw / 2 - halfH + STUB)
  const GAP_H = 20 + selfLoopIndex * (lbh + 10)
  return {
    minX: node.position.x,
    maxX: cx + w / 2 + GAP_H + lbw / 2,
    minY: cy - halfH - GAP_V,
    maxY: cy + halfH + GAP_V,
  }
}

/**
 * Fits the viewport to the full content bounding box — node rectangles extended
 * by the actual self-loop waypoint extents. Uses the VueFlow instance from @init
 * (vfRef) rather than useVueFlow() which returns a separate empty store when
 * called from a parent component.
 *
 * @param {number} [padding=0.1] - fractional padding applied uniformly on each side
 */
function fitViewWithLoops(padding = 0.05) {
  const vf = vfRef.value
  if (!vf) return
  // vfRef.value is wrapped with proxyRefs by Vue's __expose, so ref properties are
  // auto-unwrapped: access vf.getNodes directly (not vf.getNodes.value), same for
  // dimensions, minZoom, maxZoom.
  const nodes = vf.getNodes
  if (!nodes?.length) return

  let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity
  for (const node of nodes) {
    const w = node.dimensions?.width ?? 160
    const h = node.dimensions?.height ?? 40
    minX = Math.min(minX, node.position.x)
    minY = Math.min(minY, node.position.y)
    maxX = Math.max(maxX, node.position.x + w)
    maxY = Math.max(maxY, node.position.y + h)
  }

  for (const edge of flowEdges.value) {
    const stored = localWaypoints.value[edge.id]
    // Any bend can sit outside the node bounds — an orthogonal channel run
    // routinely does — so every stored waypoint has to be bounded, not just a
    // self-loop's. PNG export captures a fixed-size frame from this viewport,
    // so a bend left out here is a bend clipped out of the image.
    if (stored?.length) {
      for (const wp of stored) {
        minX = Math.min(minX, wp.x)
        minY = Math.min(minY, wp.y)
        maxX = Math.max(maxX, wp.x)
        maxY = Math.max(maxY, wp.y)
      }
    } else if (edge.data?.selfLoopIndex != null) {
      // Auto-placed on right side — compute synthetic bounds matching PolylineEdge geometry.
      const b = selfLoopBounds(edge.source, edge.data.selfLoopIndex, edge.data.label, edge.data.sharedSelfLoopLbw)
      if (!b) continue
      minX = Math.min(minX, b.minX)
      minY = Math.min(minY, b.minY)
      maxX = Math.max(maxX, b.maxX)
      maxY = Math.max(maxY, b.maxY)
    }
  }

  const vw = vf.dimensions?.width
  const vh = vf.dimensions?.height
  if (!vw || !vh) return

  const contentW = maxX - minX
  const contentH = maxY - minY
  if (contentW <= 0 || contentH <= 0) return

  const rawZoom = Math.min(
      (vw * (1 - 2 * padding)) / contentW,
      (vh * (1 - 2 * padding)) / contentH
  )
  const zoom = Math.min(Math.max(rawZoom, vf.minZoom ?? 0.05), vf.maxZoom ?? 2)
  const centerX = (minX + maxX) / 2
  const centerY = (minY + maxY) / 2
  vf.setViewport({x: vw / 2 - centerX * zoom, y: vh / 2 - centerY * zoom, zoom})
}

// Propagate multi-selection state to parent after Vue Flow commits selection changes.
watch(getSelectedNodes, (nodes) => {
  const labelIds = nodes.map(n => n.id).filter(id => store.labels.some(l => l.name === id))
  emit('multi-select', labelIds.length > 1 ? labelIds : [])
})

function clearSelection() {
  for (const n of (vfRef.value?.getNodes ?? [])) n.selected = false
  emit('multi-select', [])
  emit('select', null)
}

function selectNode(labelName) {
  for (const n of (vfRef.value?.getNodes ?? [])) n.selected = false
  const node = vfRef.value?.findNode?.(labelName)
  if (node) node.selected = true
}

defineExpose({addLabelToView, afterLabelAdded, clearRelWaypoints, selectNode, clearSelection, fitViewWithLoops})

// ---- Selection ---------------------------------------------------------

function onNodeClick({node, event}) {
  // The getSelectedNodes watcher handles multi-select emission.
  // For a plain (non-shift) click, also open the annotation panel.
  if (!event.shiftKey) {
    const label = store.labels.find(l => l.name === node.id)
    if (label) emit('select', {entity: label, isLabel: true})
  }
}

function onEdgeClick({edge}) {
  if (edge.id.startsWith('__extends__')) return
  const rel = store.relationshipTypes.find(r => r.name === edge.data?.label)
  if (rel) {
    emit('multi-select', [])
    emit('select', {entity: rel, isLabel: false})
  }
}

function onPaneClick() {
  for (const n of (vfRef.value?.getNodes ?? [])) n.selected = false
  emit('multi-select', [])
  emit('select', null)
}

// ---- Context menu ------------------------------------------------------

/**
 * Returns rel-type-grouped peer labels reachable from labelName that are not
 * yet present in viewLabels. Each group carries the rel name and a sorted list
 * of addable peer label names.
 *
 * @param {string}   labelName    - the clicked node id
 * @param {string[]} viewLabels   - labels currently in the view
 * @param {object[]} allRelTypes  - store.relationshipTypes
 * @param {Set<string>} entityNames - label names with role ENTITY; peers outside this set are skipped
 * @returns {{ relName: string, peers: string[] }[]}
 */
function connectedPeerGroups(labelName, viewLabels, allRelTypes, entityNames) {
  const inView = new Set(viewLabels)
  const groups = []
  for (const rel of allRelTypes) {
    const peers = new Set()
    for (const conn of (rel.connections ?? [])) {
      if (conn.startLabels.includes(labelName) || conn.endLabels.includes(labelName)) {
        for (const l of [...conn.startLabels, ...conn.endLabels]) {
          if (l !== labelName && !inView.has(l) && entityNames.has(l)) peers.add(l)
        }
      }
    }
    if (peers.size > 0) groups.push({relName: rel.name, peers: [...peers].sort()})
  }
  return groups
}

// Rough size for a label that has not been rendered yet. Only used to keep
// freshly placed boxes from landing on top of each other.
const EST_NODE_W = 200
const EST_NODE_H = 90
const RING_GAP = 80
const GRID = 20

/**
 * Places newly added peers on a ring around the node they were added from.
 *
 * The default placement walks a grid looking for free space, which for a hub
 * and its peers puts everything in one row — the worst arrangement there is,
 * because reaching a far peer then means tunnelling past a near one and the
 * detour has to cross something. A ring lets every edge radiate outward
 * instead, which routes without crossings.
 *
 * Positions are written before the labels are pushed into the view, so the
 * fallback placement leaves them alone.
 */
function placeAroundAnchor(anchorId, peers) {
  const anchor = flowNodes.value.find(node => node.id === anchorId)
  if (!anchor) return false

  const anchorW = anchor.data?.groupWidth ?? nodeDimensions.value[anchorId]?.width ?? EST_NODE_W
  const anchorH = anchor.data?.groupHeight ?? nodeDimensions.value[anchorId]?.height ?? EST_NODE_H
  const centreX = anchor.position.x + anchorW / 2
  const centreY = anchor.position.y + anchorH / 2

  const occupied = flowNodes.value.map(node => ({
    x: node.position.x,
    y: node.position.y,
    w: node.data?.groupWidth ?? nodeDimensions.value[node.id]?.width ?? EST_NODE_W,
    h: node.data?.groupHeight ?? nodeDimensions.value[node.id]?.height ?? EST_NODE_H,
  }))

  const overlaps = (x, y) => occupied.some(o =>
      x < o.x + o.w + RING_GAP / 2 && x + EST_NODE_W + RING_GAP / 2 > o.x &&
      y < o.y + o.h + RING_GAP / 2 && y + EST_NODE_H + RING_GAP / 2 > o.y)

  // Enough radius that the peers themselves do not collide around the ring.
  const spread = Math.max(anchorW, anchorH) / 2
      + (peers.length * (EST_NODE_W + RING_GAP)) / (2 * Math.PI)
  const snap = v => Math.round(v / GRID) * GRID

  ensureLayout()
  peers.forEach((peer, index) => {
    const base = (index / peers.length) * Math.PI * 2
    let placed = null
    for (const factor of [1, 1.35, 1.7, 2.1]) {
      for (const skew of [0, 0.5, -0.5]) {
        const angle = base + (skew / peers.length) * Math.PI * 2
        const radius = spread * factor
        const x = snap(centreX + Math.cos(angle) * radius - EST_NODE_W / 2)
        const y = snap(centreY + Math.sin(angle) * radius - EST_NODE_H / 2)
        if (!overlaps(x, y)) {
          placed = {x, y};
          break
        }
      }
      if (placed) break
    }
    if (!placed) return
    savedPositions.value[peer] = placed
    props.view.layout.nodes[peer] = placed
    occupied.push({x: placed.x, y: placed.y, w: EST_NODE_W, h: EST_NODE_H})
  })
  return true
}

function addConnected(peerLabel, anchorId) {
  placeAroundAnchor(anchorId, [peerLabel])
  addLabelToView(peerLabel)
}

function addAllConnected(peers, anchorId) {
  placeAroundAnchor(anchorId, peers.filter(p => !props.view.labels.includes(p)))
  peers.forEach(addLabelToView)
}

function onNodeContextMenu({node, event}) {
  event.preventDefault()
  const labelName = node.id
  const entityNames = new Set(
      store.labels.filter(l => !l.role || l.role === 'ENTITY').map(l => l.name)
  )
  const groups = connectedPeerGroups(labelName, props.view.labels, store.relationshipTypes, entityNames)
  const connectedItem = groups.length > 0
      ? {
        label: 'Add Connected…',
        items: groups.map(({relName, peers}) => ({
          label: relName,
          items: [
            {
              label: `Add all (${peers.length} label${peers.length === 1 ? '' : 's'})`,
              command: () => addAllConnected(peers, labelName)
            },
            {separator: true},
            ...peers.map(peer => ({
              label: peer,
              command: () => addConnected(peer, labelName)
            }))
          ]
        }))
      }
      : {label: 'Add Connected…', disabled: true}

  contextMenuItems.value = [
    {
      label: 'Delete',
      command: () => {
        const idx = props.view.labels.indexOf(labelName)
        if (idx !== -1) {
          props.view.labels.splice(idx, 1)
          emit('select', null)
          requestRouting()
        }
      }
    },
    {
      label: 'Add Related Relationships',
      command: () => {
        for (const r of store.relationshipTypes) {
          if (props.view.relationshipTypes.includes(r.name)) continue
          if ((r.connections ?? []).some(conn =>
              conn.startLabels.includes(labelName) || conn.endLabels.includes(labelName))) {
            props.view.relationshipTypes.push(r.name)
          }
        }
        debouncedSave()
      }
    },
    connectedItem
  ]
  contextMenuRef.value.show(event)
}

function onEdgeContextMenu({edge, event}) {
  if (edge.id.startsWith('__extends__')) return
  event.preventDefault()
  const relName = edge.data?.label
  const isSelfLoop = edge.source === edge.target
  contextMenuItems.value = [
    {
      label: 'Delete',
      command: () => {
        const idx = props.view.relationshipTypes.indexOf(relName)
        if (idx !== -1) {
          props.view.relationshipTypes.splice(idx, 1)
          emit('select', null)
          debouncedSave()
        }
      }
    },
    {
      label: 'Add Related Labels',
      command: () => {
        const rel = store.relationshipTypes.find(r => r.name === relName)
        if (rel) {
          for (const conn of (rel.connections ?? [])) {
            for (const labelName of [...conn.startLabels, ...conn.endLabels]) {
              addLabelToView(labelName)
            }
          }
        }
      }
    },
    ...(isSelfLoop ? [{
      label: 'Reset all loops on this node',
      command: () => {
        for (const e of flowEdges.value) {
          if (e.source !== e.target || e.source !== edge.source) continue
          delete localWaypoints.value[e.id]
          if (props.view.layout?.edgeWaypoints) delete props.view.layout.edgeWaypoints[e.id]
        }
        debouncedSave()
      }
    }] : [])
  ]
  contextMenuRef.value.show(event)
}

</script>

<style scoped>
:deep(.vue-flow),
:deep(.vue-flow__background) {
  background: var(--bg-elevated);
}

.hierarchy-toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  background: var(--bg-elevated, #2d2f4a);
  border: 1px solid var(--border-strong, #52569e);
  border-radius: 6px;
  padding: 5px 8px;
  pointer-events: all;
}

.toolbar-label {
  font-size: 10px;
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.07em;
  color: var(--text-muted, #545880);
  white-space: nowrap;
}

.toolbar-toggle {
  display: flex;
  border-radius: 4px;
  overflow: hidden;
  border: 1px solid var(--border-strong, #52569e);
}

.toolbar-toggle button {
  padding: 3px 9px;
  font-size: 11px;
  font-weight: 600;
  background: transparent;
  color: var(--text-secondary, #8b90c0);
  border: none;
  border-right: 1px solid var(--border-strong, #52569e);
  cursor: pointer;
  font-family: var(--font-sans, sans-serif);
  transition: background 0.1s, color 0.1s;
}

.toolbar-toggle button:last-child {
  border-right: none;
}

.toolbar-toggle button:hover {
  background: var(--bg-hover, #383b5e);
  color: var(--text-primary, #eaeefa);
}

.toolbar-toggle button.active {
  background: var(--accent-bright, #a5b4fc);
  color: #1a1c35;
}

.algo-select {
  width: 100%;
  padding: 4px 2px;
  background: var(--vf-controls-bg, #1e1e2e);
  color: var(--vf-controls-color, #d4d4d8);
  border: none;
  border-top: 1px solid var(--vf-controls-border, #3f3f50);
  font-size: 10px;
  font-family: var(--font-sans, sans-serif);
  cursor: pointer;
  text-align: center;
}

.algo-select:focus {
  outline: none;
}

.direction-toggle {
  display: flex;
  border-top: 1px solid var(--vf-controls-border, #3f3f50);
}

.direction-toggle button {
  flex: 1;
  padding: 4px 0;
  background: var(--vf-controls-bg, #1e1e2e);
  color: var(--vf-controls-color, #d4d4d8);
  border: none;
  border-right: 1px solid var(--vf-controls-border, #3f3f50);
  font-size: 11px;
  cursor: pointer;
  line-height: 1;
}

.direction-toggle button:last-child {
  border-right: none;
}

.direction-toggle button.active {
  background: var(--accent-dim, rgba(0, 205, 215, 0.18));
  color: var(--accent-bright, #4de8f0);
}

.direction-toggle button:hover:not(.active) {
  background: var(--bg-hover, #30363d);
}

.graph-root {
  width: 100%;
  height: 100%;
  position: relative;
}
</style>
