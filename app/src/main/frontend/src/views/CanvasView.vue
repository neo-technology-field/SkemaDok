<template>
  <div class="views-layout">

    <ViewListPanel
      :active-view="activeView"
      @select="selectView"
      @deleted="activeView = store.views[0] ?? null"
    />

    <EntityPicker :active-view="activeView" @label-added="onLabelAddedFromPicker" />

    <div
      class="canvas-area"
      @dragover.prevent
      @drop="onCanvasDrop"
    >
      <SchemaGraph
        v-if="activeView"
        ref="graphRef"
        :key="activeView.name"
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
        <button class="palette-clear" title="No colour" @click="applyBulkColour(null)" />
        <button
          v-for="c in COLOR_PALETTE"
          :key="c"
          class="palette-swatch"
          :style="{ background: c }"
          @click="applyBulkColour(c)"
        />
        <label class="palette-custom" title="Custom colour">
          <input type="color" value="#888888" @change="applyBulkColour($event.target.value)" />
        </label>
      </div>
    </aside>

    <AnnotationPanel
      v-else-if="selectedEntity"
      :entity="selectedEntity"
      :is-label="selectedIsLabel"
      :reset-routing="relName => graphRef?.clearRelWaypoints(relName)"
      @close="selectedEntity = null"
    />

  </div>
</template>

<script setup>
import { ref, watch, nextTick, onMounted, onUnmounted } from 'vue'
import { useSchemaStore } from '../stores/schema.js'
import ViewListPanel  from '../components/ViewListPanel.vue'
import EntityPicker   from '../components/EntityPicker.vue'
import SchemaGraph    from '../components/SchemaGraph.vue'
import AnnotationPanel from '../components/AnnotationPanel.vue'

const store = useSchemaStore()

const COLOR_PALETTE = [
  '#2d6a4f', '#1d4e89', '#6b3d1e', '#6a1e6b',
  '#6b6b1e', '#1e6b6b', '#6b1e1e', '#3d4a5c',
  '#1e4a6b', '#4a3d6b',
]

const activeView         = ref(store.views[0] ?? null)
const selectedEntity     = ref(null)
const selectedIsLabel    = ref(true)
const selectedLabelNames = ref([])
const graphRef           = ref(null)

// Re-sync reactive references when the store document is replaced (e.g. after Restore).
watch(() => store.document, () => {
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
  activeView.value         = view
  selectedEntity.value     = null
  selectedLabelNames.value = []
}

function onEntitySelect(selection) {
  if (!selection) {
    selectedEntity.value = null
    return
  }
  selectedLabelNames.value = []
  selectedEntity.value  = selection.entity
  selectedIsLabel.value = selection.isLabel
}

function onMultiSelect(labelNames) {
  selectedLabelNames.value = labelNames
  if (labelNames.length > 0) selectedEntity.value = null
}

function applyBulkColour(colour) {
  for (const name of selectedLabelNames.value) {
    const label = store.labels.find(l => l.name === name)
    if (label) label.color = colour ?? null
  }
  store.markEdited()
}

function clearMultiSelect() {
  selectedLabelNames.value = []
  graphRef.value?.clearSelection()
}

function onLabelAddedFromPicker(labelName) {
  graphRef.value?.afterLabelAdded(labelName)
  const label = store.labels.find(l => l.name === labelName)
  if (label) {
    selectedEntity.value  = label
    selectedIsLabel.value = true
    nextTick(() => graphRef.value?.selectNode(labelName))
  }
}

function onCanvasDrop(event) {
  if (!activeView.value) return
  const raw = event.dataTransfer.getData('text/plain')
  if (!raw) return
  const [type, name] = raw.split(':')
  if (type === 'LABEL') {
    const isNew = !activeView.value.labels.includes(name)
    graphRef.value?.addLabelToView(name)
    if (isNew) {
      store.markEdited()
      const label = store.labels.find(l => l.name === name)
      if (label) {
        selectedEntity.value  = label
        selectedIsLabel.value = true
        nextTick(() => graphRef.value?.selectNode(name))
      }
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
  store.markEdited()
}

onMounted(() => document.addEventListener('keydown', onKeyDown))
onUnmounted(() => document.removeEventListener('keydown', onKeyDown))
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
