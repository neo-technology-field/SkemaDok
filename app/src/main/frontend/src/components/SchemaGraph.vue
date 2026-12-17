<!--
  Schema graph canvas built on Vue Flow.

  Each label in the view is a draggable rectangle node (LabelNode).
  Relationship types become directed polyline edges (PolylineEdge).

  Label hierarchy (classification.parent) can be shown in two modes, toggled by the
  toolbar in the top-left corner:
  - "Edges"  — dashed InheritanceEdge from child to parent (UML open triangle)
  - "Boxes"  — translucent GroupNode container rendered behind child nodes

  Node positions and edge waypoints are persisted to view.layout on every
  change (debounced 600 ms). The layout is loaded from view.layout on mount.
-->
<template>
  <div ref="graphRoot" class="graph-root">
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
        <div class="direction-toggle">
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
import {computed, markRaw, nextTick, onUnmounted, provide, ref, watch} from 'vue'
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
import {constraintsFor, indexesFor, isPropertyConstrained, isPropertyIndexed} from '../utils/constraints.js'
import {buildParentChildMap} from '../utils/hierarchy.js'
import {computeHierarchyBounds, translateSubtree} from '../utils/hierarchyBounds.js'
import {panToReveal} from '../utils/viewportReveal.js'
import {createRevealScheduler} from '../utils/revealScheduler.js'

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

// Snapshots

const savedPositions = ref({})
const localWaypoints = ref({})
const hierarchyMode = ref('none')
const isLayingOut = ref(false)

const layoutDirection = ref('LR')

const contextMenuRef = ref(null)
const contextMenuItems = ref([])

// Views loaded from disk keep stored routes so hand-placed bends stay. A view with no route gets one pass after node measurement. Declared before the watch below, which runs immediately.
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

// Hierarchy mode

function setHierarchyMode(mode) {
  if (mode === 'boxes') {
    // Bootstrap savedPositions from the current None-mode node positions before hierarchyMode changes so GroupNode sizing has positions for all children, even those never dragged. flowNodes.value still reflects the None-mode layout here.
    for (const node of flowNodes.value) {
      if (!savedPositions.value[node.id]) {
        savedPositions.value[node.id] = {x: node.position.x, y: node.position.y}
      }
    }
  }
  hierarchyMode.value = mode
  ensureLayout()
  props.view.layout.hierarchyMode = mode
  // Boxes mode replaces parent labels with containers, so the box set for routing changes.
  requestRouting()
}

// Parent → [children] map for labels in this view
const parentChildMap = computed(() =>
    buildParentChildMap(store.labels, props.view.labels))

// Layout init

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

/**
 * Annotates an array of property names with constraint/index markers.
 * Returns objects { name, marker } where marker is 'constrained', 'indexed', or null.
 * Constraints and indexes are looked up at the root by entity kind, so a
 * relationship type never inherits a same-named node label's metadata.
 */
function annotateProps(kind, entityName, propNames) {
  if (!propNames?.length) return []
  const entityConstraints = constraintsFor(store.constraints, kind, entityName)
  const entityIndexes = indexesFor(store.indexes, kind, entityName)
  return propNames.map(name => {
    if (isPropertyConstrained(entityConstraints, name)) return {name, marker: 'constrained'}
    return {name, marker: isPropertyIndexed(entityIndexes, name) ? 'indexed' : null}
  })
}

// Flow nodes

// Node dimensions — updated from drag-stop and from Vue Flow's ResizeObserver via onNodesChange.
const nodeDimensions = ref({})

// TAGs whose taggedEntities overlap with the view are shown as chips on those entity nodes rather than as standalone graph nodes.
const absorbedTags = computed(() => {
  const viewLabelSet = new Set(props.view.labels)
  const absorbed = new Set()
  for (const label of store.labels.filter(l => viewLabelSet.has(l.name))) {
    if (label.classification.role === 'TAG' && label.classification.taggedEntities.length
        && label.classification.taggedEntities.some(e => viewLabelSet.has(e))) {
      absorbed.add(label.name)
    }
  }
  return absorbed
})

// A TAG chip appears on each of its taggedEntities that is present in the view.
const chipTagsByEntity = computed(() => {
  const viewLabelSet = new Set(props.view.labels)
  const chipsByEntity = {}
  for (const label of store.labels) {
    if (!absorbedTags.value.has(label.name)) continue
    for (const entityName of label.classification.taggedEntities) {
      if (viewLabelSet.has(entityName)) {
        ;(chipsByEntity[entityName] ??= []).push(label.name)
      }
    }
  }
  for (const chips of Object.values(chipsByEntity)) {
    chips.sort()
  }
  return chipsByEntity
})

// Effective bounds of every label in boxes mode: leaves get their own measured box, hierarchy labels get a group box around their whole subtree. Empty in the other hierarchy modes, where no group boxes render.
const hierarchyBounds = computed(() => {
  if (hierarchyMode.value !== 'boxes' || parentChildMap.value.size === 0) {
    return new Map()
  }
  const labelByName = new Map(store.labels.map(l => [l.name, l]))
  const displayPropCount = new Map()
  const chipRowCount = new Map()
  for (const parent of parentChildMap.value.keys()) {
    displayPropCount.set(parent, labelByName.get(parent)?.display.properties.length ?? 0)
    chipRowCount.set(parent, (chipTagsByEntity.value[parent]?.length ?? 0) > 0 ? 1 : 0)
  }
  return computeHierarchyBounds(parentChildMap.value, savedPositions.value,
      nodeDimensions.value, displayPropCount, chipRowCount)
})

const flowNodes = computed(() => {
  const viewLabelSet = new Set(props.view.labels)
  const allViewLabels = store.labels.filter(l => viewLabelSet.has(l.name))
  const labels = allViewLabels.filter(l => !absorbedTags.value.has(l.name))

  if (hierarchyMode.value !== 'boxes' || parentChildMap.value.size === 0) {
    return labels.map((label, i) => {
      const saved = savedPositions.value[label.name]
      return {
        id: label.name,
        type: 'labelNode',
        position: saved ? {x: saved.x, y: saved.y} : gridPosition(i, labels.length),
        data: {
          label,
          chipTags: chipTagsByEntity.value[label.name] ?? [],
          annotatedDisplayProps: annotateProps('NODE', label.name, label.display.properties),
        },
        // Reset width and height. After leaving Boxes mode, Vue Flow keeps the wrapper width and height from the groupNode style.
        style: {width: 'auto', height: 'auto'}
      }
    })
  }

  // Boxes mode: hierarchy labels render as GroupNodes at their computed subtree bounds, so a mid-chain label (a child of a wider group and the parent of a narrower one) nests inside its own parent's box. Children stay regular LabelNodes at their absolute positions — the group box is placed around them. Group ids match the parent label names, so relationship edges can be rerouted to the container in flowEdges.
  return labels.map((label, i) => {
    const bounds = hierarchyBounds.value.get(label.name)
    if (bounds?.isGroup) {
      return {
        id: label.name,
        type: 'groupNode',
        position: {x: bounds.x, y: bounds.y},
        style: {width: `${bounds.w}px`, height: `${bounds.h}px`},
        data: {
          label,
          groupWidth: bounds.w,
          groupHeight: bounds.h,
          chipTags: chipTagsByEntity.value[label.name] ?? [],
          annotatedDisplayProps: annotateProps('NODE', label.name, label.display.properties)
        },
        // Nested groups stack above their ancestors; leaves sit above all boxes.
        zIndex: bounds.depth,
        selectable: true,
        draggable: true
      }
    }
    const saved = savedPositions.value[label.name]
    return {
      id: label.name,
      type: 'labelNode',
      position: saved ? {x: saved.x, y: saved.y} : gridPosition(i, labels.length),
      data: {
        label,
        chipTags: chipTagsByEntity.value[label.name] ?? [],
        annotatedDisplayProps: annotateProps('NODE', label.name, label.display.properties)
      },
      // Reset width/height — a label that has just stopped being a group keeps the groupNode style Vue Flow merged into its wrapper while another group still keeps this branch active.
      style: {width: 'auto', height: 'auto'},
      zIndex: 1001
    }
  })
})

// Flow edges

const flowEdges = computed(() => {
  const viewLabelSet = new Set(props.view.labels)

  // In boxes mode, relationship edges are rerouted to the GroupNode (outer box) rather than the child LabelNode, so the visual terminus is the container border. Only leaf children are remapped: a child that renders as its own group box keeps its edges, so the terminus is the visible sub-box.
  const childToParent = new Map()
  if (hierarchyMode.value === 'boxes') {
    for (const [parent, children] of parentChildMap.value) {
      for (const child of children) {
        if (!hierarchyBounds.value.get(child)?.isGroup) {
          childToParent.set(child, parent)
        }
      }
    }
  }

  // Relationship type edges with parallel-offset detection
  const seen = new Set()
  const candidates = []
  for (const relName of props.view.relationshipTypes) {
    const rel = store.relationshipTypes.find(r => r.name === relName)
    if (!rel) continue
    for (const conn of rel.statistics.connections) {
      for (const startLabel of conn.startLabels.filter(l => viewLabelSet.has(l))) {
        for (const endLabel of conn.endLabels.filter(l => viewLabelSet.has(l))) {
          const effectiveStart = childToParent.get(startLabel) ?? startLabel
          const effectiveEnd = childToParent.get(endLabel) ?? endLabel
          // Skip only when box-mode remapping collapsed two *different* labels onto the same group node. Genuine self-loops (start end already) must pass through.
          if (effectiveStart === effectiveEnd && startLabel !== endLabel) continue
          const key = `${relName}|${effectiveStart}|${effectiveEnd}`
          if (seen.has(key)) continue
          seen.add(key)
          candidates.push({
            relName,
            displayName: relDisplayName(rel),
            start: effectiveStart,
            end: effectiveEnd,
            displayProperties: rel.display.properties,
            annotatedDisplayProps: annotateProps('RELATIONSHIP', relName, rel.display.properties)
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

    // Pre-compute the shared lbw for self-loops in this group so that all loops on the same node use the same GAP_V and the same far-leg offset — this makes the horizontal stub lines colinear (they merge visually) and gives equal spacing between stacked loops on right/left sides.
    const selfLoops = group.filter(c => c.start === c.end)
    const sharedSelfLoopLbw = selfLoops.length > 0
        ? Math.max(...selfLoops.map(c => Math.max(
            c.displayName.length * 7.5 + 12,
            ...(c.displayProperties.length
                ? c.displayProperties.map(p => p.length * 6.5 + 12)
                : [0])
        )))
        : null

    // Badge staggering counts only the edges the router actually pairs up, which excludes self-loops — they are placed around their own node.
    const linked = group.filter(c => c.start !== c.end)

    group.forEach((c, idx) => {
      const isSelf = c.start === c.end
      let parallelOffset = (!isSelf && n > 1) ? (idx - (n - 1) / 2) * SPACING : 0
      // Reverse-direction edges have their perpendicular vector flipped in virtualWaypoints; negate the scalar so the absolute displacement is symmetric about the centre line regardless of edge direction.
      if (parallelOffset !== 0 && c.start !== canonical) {
        parallelOffset = -parallelOffset
      }
      // No sourceHandle/targetHandle: PolylineEdge computes its own endpoints from the node geometry and the edge's own bend points, so pinning them to a fixed side would only fight the route.
      edges.push({
        id: `${c.relName}--${c.start}--${c.end}`,
        source: c.start,
        target: c.end,
        type: 'polylineEdge',
        // Routes can cross endpoint ancestors, whose opaque fills must not hide their inner segments. Leaves retain their higher zIndex of 1001.
        zIndex: hierarchyMode.value === 'boxes' ? 1000 : 0,
        data: {
          relName: c.relName,
          label: c.displayName, parallelOffset,
          selfLoopIndex: isSelf ? idx : undefined,
          sharedSelfLoopLbw: isSelf ? sharedSelfLoopLbw : undefined,
          displayProperties: c.displayProperties,
          annotatedDisplayProps: c.annotatedDisplayProps,
          // Position within the group of edges joining this pair of labels. PolylineEdge staggers the badges along the run so they do not land on top of each other (see labelPos).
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

  // Connection-point assignment: edges attach to the side nearest their other endpoint and are spread evenly along it in an order that keeps edges sharing a side from crossing. Computed once here because it needs full-graph visibility. A routed edge overrides this with its own bend points; this governs hand-placed nodes and the position-only algorithms.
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

// Save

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
  // A held routing request usually waits for this: the size of a box added a moment ago.
  if (measured && _routeRequested) requestRouting()
  if (measured && _layoutPending) nextTick(tryRunPendingLayeredLayout)
}

// GroupNode drag: the whole subtree follows in real-time

// Snapshot taken at drag-start so onNodeDrag can compute exact deltas.
const groupDragSnapshot = ref(null)

function onNodeDragStart({node}) {
  if (hierarchyMode.value !== 'boxes' || !parentChildMap.value.has(node.id)) return
  const childPositions = translateSubtree(parentChildMap.value, savedPositions.value, node.id, 0, 0)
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
  Object.assign(savedPositions.value,
      translateSubtree(parentChildMap.value, snap.childPositions, node.id, dx, dy))
}

// Snaps the dropped node's centre Y to the nearest other node's centre Y if within this threshold.
const CENTRE_SNAP_PX = 12

/**
 * Moves stored self-loop routes with their node. A routed self-loop (or one the user dragged to a
 * side) is absolute geometry, so a node drag would otherwise leave it behind.
 */
function translateSelfLoops(nodeId, dx, dy) {
  if (dx === 0 && dy === 0) return
  const moved = {}
  for (const edge of flowEdges.value) {
    if (edge.source !== nodeId || edge.target !== nodeId) continue
    const waypoints = localWaypoints.value[edge.id]
    if (!waypoints?.length) continue
    moved[edge.id] = waypoints.map(p => ({x: p.x + dx, y: p.y + dy}))
  }
  if (Object.keys(moved).length === 0) return
  ensureLayout()
  localWaypoints.value = {...localWaypoints.value, ...moved}
  Object.assign(props.view.layout.edgeWaypoints, moved)
}

function onNodeDragStop({node}) {
  ensureLayout()

  if (hierarchyMode.value === 'boxes' && parentChildMap.value.has(node.id)) {
    const snap = groupDragSnapshot.value
    if (snap && snap.groupId === node.id) {
      const dx = node.position.x - snap.naturalX
      const dy = node.position.y - snap.naturalY
      const moved = translateSubtree(parentChildMap.value, snap.childPositions, node.id, dx, dy)
      for (const childId of Object.keys(moved)) translateSelfLoops(childId, dx, dy)
      Object.assign(props.view.layout.nodes, moved)
      Object.assign(savedPositions.value, moved)
    } else {
      // No snapshot because the drag started before Boxes mode. Commit the current state.
      Object.assign(props.view.layout.nodes,
          translateSubtree(parentChildMap.value, savedPositions.value, node.id, 0, 0))
    }
    groupDragSnapshot.value = null
    requestRouting()
    return
  }

  // LabelNode drag: record position, then centre-snap if close to another node's centre Y.
  const nodeH = node.dimensions?.height
  const previous = savedPositions.value[node.id]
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

  if (previous) translateSelfLoops(node.id, pos.x - previous.x, pos.y - previous.y)
  props.view.layout.nodes[node.id] = pos
  savedPositions.value[node.id] = pos
  if (node.dimensions) {
    nodeDimensions.value[node.id] = {width: node.dimensions.width, height: node.dimensions.height}
  }
  // The node stays where the user dropped it. Only the edges redraw.
  requestRouting()
}

// External label addition

/**
 * Builds the ELK input from the rendered graph, not from `view.labels` or `view.relationshipTypes`.
 *
 * This matters in Boxes mode. There `flowEdges` moves relationship edges onto GroupNode ids. Keys
 * from `view.*` would not match any rendered edge, so its route would not appear. The rendered graph
 * also includes inheritance edges, so Edges mode places and routes them like other edges.
 *
 * The code submits no GroupNode together with its children. A group position derives from its child
 * bounds, not from storage. ELK placement of both would create overlap that the next recompute
 * removes. The code submits top-level shapes only: groups at their derived size and ungrouped labels.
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
      .filter(edge => nodeIds.has(edge.source) && nodeIds.has(edge.target))
      .map(edge => {
        // The badge size must match PolylineEdge's labelBgWidth/labelBgHeight, so ELK reserves
        // room for the whole badge, including any display-property rows.
        const name = edge.data?.label
        const props = edge.data?.annotatedDisplayProps ?? []
        const width = Math.max(
            (name?.length ?? 4) * 7.5 + 12,
            ...props.map(p => p.name.length * 6.5 + 12))
        const height = props.length > 0 ? 18 + props.length * 16 + 4 : 18
        return {id: edge.id, source: edge.source, target: edge.target, label: name, labelWidth: width, labelHeight: height}
      })

  return {nodes: topLevel.map(node => ({id: node.id})), edges, dimensions, positions, unmeasured, groupIds}
}

/**
 * Commits the ELK positions. A GroupNode has no stored position. The method moves it by moving its
 * children, and its derived bounds change with them.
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
      const moved = translateSubtree(parentChildMap.value, savedPositions.value, id, dx, dy)
      Object.assign(savedPositions.value, moved)
      Object.assign(props.view.layout.nodes, moved)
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
  // Port spacing is computed from the node height, so an unmeasured node does not merely land in the wrong place — it makes every edge on it attach in the wrong place. Better to do nothing and let the user click again once the DOM has settled.
  if (graph.unmeasured.length > 0) {
    console.warn('Auto-layout skipped: node dimensions not measured yet', graph.unmeasured)
    return
  }

  isLayingOut.value = true
  try {
    const {nodes: newPositions, edges: elkRoutes} = await computeElkLayout(
        graph.nodes, graph.edges, graph.dimensions, layoutDirection.value)

    ensureLayout()
    applyLayoutPositions(newPositions, graph)

    // The layered run brings its own routes, computed with the placement and including self-loops.
    localWaypoints.value = {}
    props.view.layout.edgeWaypoints = {}
    props.view.layout.routeDirection = layoutDirection.value

    await nextTick()
    if (elkRoutes && Object.keys(elkRoutes).length > 0) {
      localWaypoints.value = {...elkRoutes}
      props.view.layout.edgeWaypoints = {...elkRoutes}
      debouncedSave()
    }
    _routedOnce = true

    await nextTick()
    fitViewWithLoops(0.15)
  } finally {
    isLayingOut.value = false
    if (_layoutPending) nextTick(tryRunPendingLayeredLayout)
  }
}

/**
 * Node rectangles exactly as rendered, which is what the router needs. A
 * GroupNode carries its size in data because it is applied as a CSS style
 * rather than measured.
 */
function renderedBoxes(skip = new Set()) {
  const boxes = {}
  const parentById = new Map()
  if (hierarchyMode.value === 'boxes') {
    const groups = new Set(flowNodes.value.filter(node => node.type === 'groupNode').map(node => node.id))
    for (const [parent, children] of parentChildMap.value) {
      if (!groups.has(parent)) continue
      for (const child of children) parentById.set(child, parent)
    }
  }
  for (const node of flowNodes.value) {
    if (skip.has(node.id)) continue
    const width = node.data?.groupWidth ?? nodeDimensions.value[node.id]?.width
    const height = node.data?.groupHeight ?? nodeDimensions.value[node.id]?.height
    if (width && height) {
      boxes[node.id] = {x: node.position.x, y: node.position.y, width, height, parentId: parentById.get(node.id)}
    }
  }
  return boxes
}

/**
 * Reroutes every edge for the current node positions.
 *
 * This runs after any change that moves a box: a layout run, a drag, a label add or remove, or a
 * hierarchy-mode switch. The layout algorithms only place nodes. Routing applies the same rules
 * whatever placed the boxes.
 *
 * Self-loops stay with `PolylineEdge`, which draws them around one node side.
 *
 * Returns false when a box has no measured size yet.
 */
function routeAllEdges() {
  const nodes = flowNodes.value
  if (nodes.length === 0) return true

  const boxes = renderedBoxes()
  // A freshly added label has no measured size until Vue Flow's ResizeObserver fires. Routing against a partial set would drop every edge touching it, so wait for the measurement rather than write a half-empty result.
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

// Routing is requested by everything that moves a box, but it can only run once every box has a measured size. The request is therefore held until it can be satisfied, and onNodesChange retries it as measurements arrive.
let _routeRequested = false
let _fitAfterRouting = false

/**
 * @param {boolean} [fit] reframe the viewport after routing. The code uses this when labels are
 *   added, because their ring placement usually lands off-screen.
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

// The layered layout is the view's automatic arrangement. Every membership change runs it again,
// so a view built label by label never drifts into the accumulated relayout that a local placement
// probe produces. The request waits for box measurements, as routing does.
let _layoutPending = false

function requestLayeredLayout() {
  _layoutPending = true
  nextTick(tryRunPendingLayeredLayout)
}

function tryRunPendingLayeredLayout() {
  if (!_layoutPending || isLayingOut.value) return
  const graph = buildLayoutGraph()
  if (graph.unmeasured.length > 0) return
  _layoutPending = false
  runAutoLayout()
}

watch(
    () => [props.view.name, props.view.labels.join('\u0000'), props.view.relationshipTypes.join('\u0000')],
    (now, before) => {
      // A different view brings its stored layout. Only an edit to the same view re-lays it out.
      if (!before || now[0] !== before[0]) return
      if (now[1] === before[1] && now[2] === before[2]) return
      requestLayeredLayout()
    }
)

/**
 * Runs after any path adds a label to `props.view.labels`. It adds each relationship type whose
 * endpoints are in the view, including self-loops, and requests the automatic layout.
 *
 * The second argument is accepted for the picker and drop callers and is ignored; the layered
 * layout frames the view when it finishes.
 *
 * @param {string} labelName the added label
 */
function afterLabelAdded(labelName) {
  ensureLayout()
  const labelSet = new Set(props.view.labels)
  for (const rel of store.relationshipTypes) {
    if (props.view.relationshipTypes.includes(rel.name)) continue
    if (rel.statistics.connections.some(conn =>
        conn.startLabels.some(l => labelSet.has(l)) &&
        conn.endLabels.some(l => labelSet.has(l)))) {
      props.view.relationshipTypes.push(rel.name)
    }
  }
  // The new label and its edges are only in flowNodes/flowEdges after the next tick, which is
  // when the layout reads those.
  requestLayeredLayout()
}

function addLabelToView(labelName) {
  if (props.view.labels.includes(labelName)) return
  props.view.labels.push(labelName)
  afterLabelAdded(labelName)
}

// SchemaGraph is the parent of VueFlow. useVueFlow() here creates a separate empty store because inject(VueFlow) cannot see a child provider. Use vfRef for node and viewport operations.
const {getSelectedNodes} = useVueFlow()
const vfRef = ref(null)
const graphRoot = ref(null)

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
 * are placed on the right side by default. SelfLoopIndex K pushes the far leg further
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
  // Mirror the right-side geometry from PolylineEdge's loopWaypointsForSide. GAP_H uses lbh + 10 (constant) so spacing matches top/bottom and is equal across loops.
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
 * Fits the viewport to the full content bounding box: node rectangles extended
 * by the actual self-loop waypoint extents. Uses the VueFlow instance from @init
 * (vfRef) rather than useVueFlow() which returns a separate empty store when
 * called from a parent component.
 *
 * @param {number} [padding=0.1] - fractional padding applied uniformly on each side
 */
function fitViewWithLoops(padding = 0.05) {
  const vf = vfRef.value
  if (!vf) return
  // vfRef.value is wrapped with proxyRefs by Vue's __expose, so ref properties are auto-unwrapped: access vf.getNodes directly (not vf.getNodes.value), same for dimensions, minZoom, maxZoom.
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
    // Any bend can sit outside the node bounds — an orthogonal channel run routinely does — so every stored waypoint has to be bounded, not just a self-loop's. PNG export captures a fixed-size frame from this viewport, so a bend left out here is a bend clipped out of the image.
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
  cancelReveal()
  for (const n of (vfRef.value?.getNodes ?? [])) n.selected = false
  emit('multi-select', [])
  emit('select', null)
}

function selectNode(labelName) {
  cancelReveal()
  for (const n of (vfRef.value?.getNodes ?? [])) n.selected = false
  const node = vfRef.value?.findNode?.(labelName)
  if (node) node.selected = true
}

// Keeping the selected label visible

const positiveSize = value => (typeof value === 'number' && value > 0 ? value : null)

/**
 * Owns the pending viewport reveal for the selected label.
 *
 * The sample is the readiness gate. Vue Flow must measure the canvas at the current element size.
 * The label must have dimensions. A group uses its declared size before measurement, and reports not
 * ready while both values are absent. No routing pass can still await the viewport. Two identical
 * samples complete the request.
 */
const revealScheduler = createRevealScheduler({
  defer: fn => {
    nextTick(fn)
  },
  requestFrame: fn => requestAnimationFrame(fn),
  cancelFrame: id => cancelAnimationFrame(id),
  sample: (labelName) => {
    const vf = vfRef.value
    const el = graphRoot.value
    const dims = vf?.dimensions
    const viewport = vf?.getViewport?.()
    if (!vf || !el || !viewport || !dims?.width || !dims?.height) return null
    const node = vf.findNode?.(labelName)
    const width = positiveSize(node?.dimensions?.width) ?? positiveSize(node?.data?.groupWidth)
    const height = positiveSize(node?.dimensions?.height) ?? positiveSize(node?.data?.groupHeight)
    if (!node || !width || !height) return null
    return {
      ready: !(_routeRequested && _fitAfterRouting)
          && Math.abs(dims.width - el.clientWidth) <= 1
          && Math.abs(dims.height - el.clientHeight) <= 1,
      canvas: {width: dims.width, height: dims.height},
      viewport,
      box: {x: node.position.x, y: node.position.y, width, height},
    }
  },
  apply: (labelName, state) => {
    if (!labelName || !vfRef.value) return
    const next = panToReveal(state.box,
        {...state.viewport, width: state.canvas.width, height: state.canvas.height}, 40)
    if (next) vfRef.value.setViewport({x: next.x, y: next.y, zoom: state.viewport.zoom})
  },
})

/**
 * Requests the minimal pan that brings the selected label into the canvas.
 *
 * The annotation panel narrows the canvas in the same update that opens it. A new label can also
 * have routing work outstanding. The scheduler waits for both to settle. It keeps the zoom and node
 * positions. A new selection cancels the request. See {@link createRevealScheduler}.
 */
function revealSelected(labelName) {
  revealScheduler.request(labelName)
}

/** Drops any queued reveal. Called whenever the selection changes or clears. */
function cancelReveal() {
  revealScheduler.cancel()
}

// A reveal belongs to one selection in one view. A view switch or unmount must not leave a pan queued for nodes that do not exist.
watch(() => props.view.name, () => cancelReveal())
onUnmounted(() => cancelReveal())

defineExpose({addLabelToView, afterLabelAdded, clearRelWaypoints, selectNode, clearSelection, fitViewWithLoops, revealSelected, cancelReveal})

// Selection

function onNodeClick({node, event}) {
  // The getSelectedNodes watcher handles multi-select emission. For a plain (non-shift) click, also open the annotation panel.
  if (event.shiftKey) {
    // Multi-select replaces the annotation panel with the bulk panel. A queued single-label reveal then does not match the selection.
    cancelReveal()
    return
  }
  const label = store.labels.find(l => l.name === node.id)
  if (label) emit('select', {entity: label, isLabel: true})
}

function onEdgeClick({edge}) {
  cancelReveal()
  if (edge.id.startsWith('__extends__')) return
  const rel = store.relationshipTypes.find(r => r.name === edge.data?.relName)
  if (rel) {
    emit('multi-select', [])
    emit('select', {entity: rel, isLabel: false})
  }
}

function onPaneClick() {
  cancelReveal()
  for (const n of (vfRef.value?.getNodes ?? [])) n.selected = false
  emit('multi-select', [])
  emit('select', null)
}

// Context menu

/**
 * Returns rel-type-grouped peer labels reachable from labelName that are not
 * yet present in viewLabels. Each group carries the rel name and a sorted list
 * of addable peer label names.
 *
 * @param {string}   labelName    - the clicked node id
 * @param {string[]} viewLabels   - labels currently in the view
 * @param {object[]} allRelTypes  - store.relationshipTypes
 * @param {Set<string>} entityNames - label names with role ENTITY. Peers outside this set are skipped
 * @returns {{ relName: string, peers: string[] }[]}
 */
function connectedPeerGroups(labelName, viewLabels, allRelTypes, entityNames) {
  const inView = new Set(viewLabels)
  const groups = []
  for (const rel of allRelTypes) {
    const peers = new Set()
    for (const conn of rel.statistics.connections) {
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

function addConnected(peerLabel) {
  addLabelToView(peerLabel)
}

function addAllConnected(peers) {
  peers.forEach(addLabelToView)
}

/**
 * Collects the additions for one label: every relationship type that touches it, every other label
 * on either end of those connections, every TAG whose tagged entities include it, and its direct
 * hierarchy neighbours. Nothing cascades: a label brought in by one of these is not expanded again.
 */
function allConnectedFor(labelName) {
  const relNames = []
  const labelNames = new Set()

  for (const rel of store.relationshipTypes) {
    let touches = false
    for (const conn of rel.statistics.connections) {
      if (!conn.startLabels.includes(labelName) && !conn.endLabels.includes(labelName)) continue
      touches = true
      for (const l of [...conn.startLabels, ...conn.endLabels]) {
        if (l !== labelName) labelNames.add(l)
      }
    }
    if (touches && !props.view.relationshipTypes.includes(rel.name)) relNames.push(rel.name)
  }

  for (const label of store.labels) {
    const cls = label.classification
    if (cls.role === 'TAG' && cls.taggedEntities.includes(labelName)) {
      labelNames.add(label.name)
    }
    if (cls.role === 'HIERARCHY' && cls.parent === labelName) {
      labelNames.add(label.name)
    }
    if (label.name === labelName && cls.role === 'HIERARCHY' && cls.parent) {
      labelNames.add(cls.parent)
    }
  }

  const missingLabels = [...labelNames]
      .filter(name => name !== labelName && !props.view.labels.includes(name))
      .sort()

  return {relNames, labelNames: missingLabels}
}

function onNodeContextMenu({node, event}) {
  event.preventDefault()
  const labelName = node.id
  const entityNames = new Set(
      store.labels.filter(l => l.classification.role === 'ENTITY').map(l => l.name)
  )
  const groups = connectedPeerGroups(labelName, props.view.labels, store.relationshipTypes, entityNames)
  const allConnected = allConnectedFor(labelName)
  const connectedItem = groups.length > 0
      ? {
        label: 'Add Connected…',
        items: groups.map(({relName, peers}) => ({
          label: relName,
          items: [
            {
              label: `Add all (${peers.length} label${peers.length === 1 ? '' : 's'})`,
              command: () => addAllConnected(peers)
            },
            {separator: true},
            ...peers.map(peer => ({
              label: peer,
              command: () => addConnected(peer)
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
        }
      }
    },
    {
      label: 'Add Related Relationships',
      command: () => {
        for (const r of store.relationshipTypes) {
          if (props.view.relationshipTypes.includes(r.name)) continue
          if (r.statistics.connections.some(conn =>
              conn.startLabels.includes(labelName) || conn.endLabels.includes(labelName))) {
            props.view.relationshipTypes.push(r.name)
          }
        }
        debouncedSave()
      }
    },
    {
      label: 'Add All Connected',
      disabled: allConnected.relNames.length === 0 && allConnected.labelNames.length === 0,
      command: () => {
        for (const relName of allConnected.relNames) {
          if (!props.view.relationshipTypes.includes(relName)) {
            props.view.relationshipTypes.push(relName)
          }
        }
        allConnected.labelNames.forEach(addLabelToView)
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
  const relName = edge.data?.relName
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
          for (const conn of rel.statistics.connections) {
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
