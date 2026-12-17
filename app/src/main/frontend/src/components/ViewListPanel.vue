<template>
  <aside :class="{ collapsed }" class="view-list-panel">
    <div class="panel-header">
      <template v-if="!collapsed">
        <span>Views</span>
        <Button icon="pi pi-plus" rounded size="small" text @click="startCreate"/>
      </template>
      <button :title="collapsed ? 'Expand views panel' : 'Collapse views panel'" class="collapse-toggle"
              @click="collapsed = !collapsed">
        <i :class="collapsed ? 'pi pi-chevron-right' : 'pi pi-chevron-left'"/>
      </button>
    </div>

    <template v-if="!collapsed">

      <div v-if="creating" class="create-form">
        <InputText
            ref="createInput"
            v-model="newViewName"
            fluid
            placeholder="View name"
            size="small"
            @keyup.enter="confirmCreate"
            @keyup.escape="creating = false"
        />
        <div style="display: flex; gap: 6px; margin-top: 6px;">
          <Button label="Create" size="small" @click="confirmCreate"/>
          <Button label="Cancel" size="small" text @click="creating = false"/>
        </div>
      </div>

      <div class="scroll-list">
        <div
            v-for="view in store.views"
            :key="view.name"
            :class="{ selected: activeView?.name === view.name }"
            class="list-item"
            @click="emit('select', view)"
            @dblclick.stop="startRename(view)"
        >
          <template v-if="renamingView === view">
            <InputText
                ref="renameInput"
                v-model="renameValue"
                class="rename-input"
                size="small"
                @blur="confirmRename"
                @keyup.enter="confirmRename"
                @keyup.escape="cancelRename"
                @click.stop
            />
          </template>
          <template v-else>
            <span class="list-item-label">{{ view.name }}</span>
            <span class="list-item-meta">{{ view.labels.length }}L</span>
          </template>
        </div>
        <div v-if="store.views.length === 0" class="empty-hint">
          No views yet.
        </div>
      </div>

      <div v-if="activeView" class="view-actions">
        <Button fluid label="Edit description" outlined size="small" @click="openDialog"/>
        <Button fluid label="Delete view" outlined severity="danger" size="small" @click="deleteActiveView"/>
      </div>

    </template>

    <Dialog
        v-model:visible="dialogVisible"
        :draggable="true"
        :header="activeView?.name"
        :keepInViewport="true"
        :modal="false"
        style="width: 600px"
    >
      <Textarea
          v-model="editDescription"
          autoResize
          placeholder="Describe this view…"
          rows="12"
          style="width: 100%"
      />
      <template #footer>
        <Button label="Cancel" size="small" text @click="cancelDialog"/>
        <Button label="Save" size="small" @click="saveDescription"/>
      </template>
    </Dialog>
  </aside>
</template>

<script setup>
import {nextTick, ref, watch} from 'vue'
import Button from 'primevue/button'
import InputText from 'primevue/inputtext'
import Textarea from 'primevue/textarea'
import Dialog from 'primevue/dialog'
import {useSchemaStore} from '../stores/schema.js'

const props = defineProps({
  activeView: {type: Object, default: null}
})

const emit = defineEmits(['select', 'deleted'])

const store = useSchemaStore()

const collapsed = ref(false)

const creating = ref(false)
const newViewName = ref('')
const createInput = ref(null)

const renamingView = ref(null)
const renameValue = ref('')
const renameInput = ref(null)

const dialogVisible = ref(false)
const editDescription = ref('')

watch(() => props.activeView, () => {
  dialogVisible.value = false
})

function openDialog() {
  editDescription.value = props.activeView?.description ?? ''
  dialogVisible.value = true
}

function saveDescription() {
  if (props.activeView) {
    props.activeView.description = editDescription.value
    store.markEdited()
  }
  dialogVisible.value = false
}

function cancelDialog() {
  dialogVisible.value = false
}

async function startCreate() {
  creating.value = true
  newViewName.value = ''
  await nextTick()
  createInput.value?.$el?.focus()
}

function confirmCreate() {
  const name = newViewName.value.trim()
  if (!name) return
  const created = {name, description: '', labels: [], relationshipTypes: []}
  store.document.views.push(created)
  store.markEdited()
  creating.value = false
  emit('select', created)
}

async function startRename(view) {
  renamingView.value = view
  renameValue.value = view.name
  await nextTick()
  // renameInput is an array when used inside v-for
  const el = Array.isArray(renameInput.value) ? renameInput.value[0] : renameInput.value
  el?.$el?.focus()
  el?.$el?.select()
}

function confirmRename() {
  if (!renamingView.value) return
  const newName = renameValue.value.trim()
  const isDuplicate = newName !== renamingView.value.name &&
      store.views.some(v => v.name === newName)
  if (newName && !isDuplicate) {
    renamingView.value.name = newName
    store.markEdited()
  }
  renamingView.value = null
}

function cancelRename() {
  renamingView.value = null
}

function deleteActiveView() {
  if (!props.activeView) return
  if (!confirm(`Delete view "${props.activeView.name}"?`)) return
  store.document.views = store.document.views.filter(v => v.name !== props.activeView.name)
  store.markEdited()
  emit('deleted')
}
</script>

<style scoped>
.view-list-panel {
  width: 180px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  border-right: 1px solid var(--border);
  background: var(--bg-surface);
  overflow: hidden;
  transition: width 0.18s ease;
}

.view-list-panel.collapsed {
  width: 32px;
}

.view-list-panel .panel-header {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.collapse-toggle {
  margin-left: auto;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border: none;
  background: transparent;
  color: var(--text-secondary);
  cursor: pointer;
  border-radius: 4px;
  padding: 0;
}

.collapse-toggle:hover {
  background: var(--bg-elevated);
  color: var(--text-primary);
}

.create-form {
  padding: 10px 12px;
  border-bottom: 1px solid var(--border);
  flex-shrink: 0;
}

.view-actions {
  padding: 8px;
  border-top: 1px solid var(--border);
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.rename-input {
  flex: 1;
  font-size: 12px;
  height: 24px;
  padding: 2px 6px;
  min-width: 0;
}

.rename-input :deep(input) {
  font-size: 12px;
  font-family: var(--font-sans);
  height: 24px;
  padding: 2px 6px;
}

.empty-hint {
  padding: 16px 12px;
  color: var(--text-muted);
  font-size: 12px;
  text-align: center;
}
</style>
