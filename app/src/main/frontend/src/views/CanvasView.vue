<template>
  <div class="views-layout">

    <ViewListPanel
        :active-view="activeView"
        @deleted="activeView = store.views[0] ?? null"
        @select="selectView"
    />

    <EntityPicker :active-view="activeView" @label-added="onLabelAddedFromPicker" @rel-added="onRelAddedFromPicker"/>

    <div
        class="canvas-area"
        @drop="onCanvasDrop"
        @dragover.prevent
    >
      <SchemaGraph
          v-if="activeView"
          :key="activeView.name"
          ref="graphRef"
          :view="activeView"
          @select="onEntitySelect"
          @multi-select="onMultiSelect"
      />
      <div v-if="!activeView" class="canvas-hint">
        <span v-if="store.views.length === 0">Use the <strong>+</strong> button to create a view, then drag labels onto the canvas.</span>
        <span v-else>Select a view from the list.</span>
      </div>
      <div v-else-if="activeView.labels.length === 0" class="canvas-hint">
        Drag labels or relationships from the picker to build this view.
      </div>
    </div>

    <aside v-if="selectedLabelNames.length > 1" class="bulk-colour-panel">
      <div class="bulk-header">
        <span>{{ selectedLabelNames.length }} labels selected</span>
        <button class="bulk-close" title="Clear selection" @click="clearMultiSelect">✕</button>
      </div>
      <div class="section-label">Colour</div>
      <div class="colour-palette">
        <button class="palette-clear" title="No colour" @click="applyBulkColour(null)"/>
        <button
            v-for="c in COLOR_PALETTE"
            :key="c"
            :style="{ background: c }"
            class="palette-swatch"
            @click="applyBulkColour(c)"
        />
        <label class="palette-custom" title="Custom colour">
          <input type="color" value="#888888" @change="applyBulkColour($event.target.value)"/>
        </label>
      </div>
    </aside>

    <AnnotationPanel
        v-else-if="selectedEntity"
        :entity="selectedEntity"
        :is-label="selectedIsLabel"
        :reset-routing="relName => graphRef?.clearRelWaypoints(relName)"
        @close="closePanel"
    />

  </div>
</template>

<script setup>
import {nextTick, onMounted, onUnmounted, ref, watch} from 'vue'
import {useSchemaStore} from '../stores/schema.js'
import ViewListPanel from '../components/ViewListPanel.vue'
import EntityPicker from '../components/EntityPicker.vue'
import SchemaGraph from '../components/SchemaGraph.vue'
import AnnotationPanel from '../components/AnnotationPanel.vue'
import {createDeferredSelection} from '../utils/deferredSelection.js'
import {setLabelColour} from '../utils/display.js'

const store = useSchemaStore()

const COLOR_PALETTE = [
  '#2d6a4f', '#1d4e89', '#6b3d1e', '#6a1e6b',
  '#6b6b1e', '#1e6b6b', '#6b1e1e', '#3d4a5c',
  '#1e4a6b', '#4a3d6b',
]

const activeView = ref(store.views[0] ?? null)
const selectedEntity = ref(null)
const selectedIsLabel = ref(true)
const selectedLabelNames = ref([])
const graphRef = ref(null)

// Selection work deferred to the next tick belongs to the selection and the view that queued it. Closing the panel, selecting an edge, switching view, restoring or unmounting invalidates it before it can select a node or ask for a reveal.
const selectionWork = createDeferredSelection(nextTick)

function invalidateSelectionWork() {
  selectionWork.cancel()
  graphRef.value?.cancelReveal()
}

// Re-sync reactive references when the store document is replaced (e.g. after Restore).
watch(() => store.document, () => {
  invalidateSelectionWork()
  if (activeView.value) {
    activeView.value = store.views.find(v => v.name === activeView.value.name) ?? null
  }
  if (selectedEntity.value) {
    const name = selectedEntity.value.name
    selectedEntity.value = selectedIsLabel.value
        ? (store.labels.find(l => l.name === name) ?? null)
        : (store.relationshipTypes.find(r => r.name === name) ?? null)
  }
})

function selectView(view) {
  activeView.value = view
  selectedEntity.value = null
  selectedLabelNames.value = []
  invalidateSelectionWork()
}

function onEntitySelect(selection) {
  if (!selection) {
    selectedEntity.value = null
    invalidateSelectionWork()
    return
  }
  selectedLabelNames.value = []
  selectedEntity.value = selection.entity
  selectedIsLabel.value = selection.isLabel
  if (selection.isLabel) revealSelectedLabel(selection.entity.name)
  else invalidateSelectionWork()
}

function closePanel() {
  selectedEntity.value = null
  invalidateSelectionWork()
}

/**
 * Asks the graph to keep a newly selected label inside the canvas.
 *
 * The annotation panel narrows the canvas. A label visible under the click can then sit outside it.
 * The graph answers with the smallest pan that shows the node at the current zoom. It pans only
 * when the node is clipped.
 *
 * Ownership is captured before the callback is queued. Closing the panel, changing selection,
 * switching view or unmounting cancels the queued callback. A cancelled callback cannot reveal a
 * label that is not selected.
 */
function revealSelectedLabel(labelName) {
  if (!labelName) return
  const viewName = activeView.value?.name
  selectionWork.schedule(
      () => graphRef.value?.revealSelected(labelName),
      () => activeView.value?.name === viewName
          && selectedIsLabel.value
          && selectedEntity.value?.name === labelName)
}

/**
 * Selects a label, opens its panel and requests the reveal.
 *
 * The picker click and drop paths both use this method. They share one policy: keep the zoom and
 * framing, and pan only to show the new label. The queued callback has the same guard as
 * {@link revealSelectedLabel}, which also covers a stale `selectNode` call.
 */
function selectAndRevealLabel(labelName) {
  const label = store.labels.find(l => l.name === labelName)
  if (!label) return
  selectedEntity.value = label
  selectedIsLabel.value = true
  const viewName = activeView.value?.name
  selectionWork.schedule(
      () => {
        graphRef.value?.selectNode(labelName)
        graphRef.value?.revealSelected(labelName)
      },
      () => activeView.value?.name === viewName
          && selectedIsLabel.value
          && selectedEntity.value?.name === labelName)
}

function onMultiSelect(labelNames) {
  selectedLabelNames.value = labelNames
  if (labelNames.length > 0) {
    selectedEntity.value = null
    invalidateSelectionWork()
  }
}

function applyBulkColour(colour) {
  for (const name of selectedLabelNames.value) {
    const label = store.labels.find(l => l.name === name)
    if (label) setLabelColour(label, colour)
  }
  store.markEdited()
}

function clearMultiSelect() {
  selectedLabelNames.value = []
  invalidateSelectionWork()
  graphRef.value?.clearSelection()
}

function onLabelAddedFromPicker(labelName) {
  // Covered add-and-select: no full-graph reframe. The reveal keeps the user zoom.
  graphRef.value?.afterLabelAdded(labelName)
  selectAndRevealLabel(labelName)
}

function onRelAddedFromPicker(relName) {
  const rel = store.relationshipTypes.find(r => r.name === relName)
  if (rel) onEntitySelect({entity: rel, isLabel: false})
}

function onCanvasDrop(event) {
  if (!activeView.value) return
  const raw = event.dataTransfer.getData('text/plain')
  if (!raw) return
  const [type, name] = raw.split(':')
  if (type === 'LABEL') {
    const isNew = !activeView.value.labels.includes(name)
    graphRef.value?.addLabelToView(name, {fit: false})
    if (isNew) {
      store.markEdited()
      selectAndRevealLabel(name)
    }
  }
}

function onKeyDown(event) {
  if (event.key !== 'Delete') return
  const tag = document.activeElement?.tagName
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return
  if (!activeView.value || !selectedEntity.value) return

  const name = selectedEntity.value.name
  if (selectedIsLabel.value) {
    const idx = activeView.value.labels.indexOf(name)
    if (idx !== -1) activeView.value.labels.splice(idx, 1)
  } else {
    const idx = activeView.value.relationshipTypes.indexOf(name)
    if (idx !== -1) activeView.value.relationshipTypes.splice(idx, 1)
  }
  selectedEntity.value = null
  invalidateSelectionWork()
  store.markEdited()
}

onMounted(() => document.addEventListener('keydown', onKeyDown))
onUnmounted(() => {
  document.removeEventListener('keydown', onKeyDown)
  invalidateSelectionWork()
})
</script>

<style scoped>
.views-layout {
  display: flex;
  width: 100%;
  height: 100%;
  overflow: hidden;
  background: var(--bg-base);
}

.canvas-area {
  flex: 1;
  position: relative;
  overflow: hidden;
}

.canvas-hint {
  display: flex;
  height: 100%;
  align-items: center;
  justify-content: center;
  color: var(--text-muted);
  font-size: 14px;
  text-align: center;
  padding: 0 40px;
  pointer-events: none;
  position: absolute;
  inset: 0;
}

.bulk-colour-panel {
  width: 270px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px 12px;
  border-left: 1px solid var(--border);
  background: var(--bg-surface);
  overflow-y: auto;
}

.bulk-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

.bulk-close {
  border: none;
  background: transparent;
  color: var(--text-muted);
  cursor: pointer;
  font-size: 14px;
  line-height: 1;
  padding: 2px 4px;
  border-radius: 4px;
}

.bulk-close:hover {
  background: var(--bg-elevated);
  color: var(--text-primary);
}

.section-label {
  font-size: 11px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.06em;
  color: var(--text-muted);
}

.colour-palette {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
}

.palette-swatch {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  border: 2px solid transparent;
  cursor: pointer;
  padding: 0;
  transition: transform 0.1s, border-color 0.1s;
}

.palette-swatch:hover {
  transform: scale(1.2);
}

.palette-clear {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  border: 2px solid var(--border);
  background: transparent;
  cursor: pointer;
  padding: 0;
  position: relative;
}

.palette-clear::after {
  content: '×';
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 14px;
  color: var(--text-muted);
  line-height: 1;
}

.palette-custom {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  border: 2px dashed var(--border);
  cursor: pointer;
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: center;
}

.palette-custom input[type="color"] {
  opacity: 0;
  width: 100%;
  height: 100%;
  cursor: pointer;
}
</style>
