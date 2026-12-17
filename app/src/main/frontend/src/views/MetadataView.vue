<template>
  <div class="metadata-layout">

    <!-- ---- Entity list sidebar ---- -->
    <aside class="entity-sidebar">
      <Listbox
          v-model="selectedItem"
          :filterFields="['name', 'displayName']"
          :options="entityGroups"
          class="entity-listbox"
          dataKey="key"
          filter
          filterPlaceholder="Filter entities…"
          optionGroupChildren="items"
          optionGroupLabel="label"
          optionLabel="displayName"
      >
        <template #optiongroup="{ option }">
          <span class="group-label">{{ option.label }}</span>
        </template>
        <template #option="{ option }">
          <span class="entity-name">{{ option.displayName }}</span>
          <span v-if="option.role && option.role !== 'ENTITY'"
                class="chip chip-tag">{{ option.role }}</span>
          <span :title="option.count.toLocaleString()" class="rel-count">{{ formatCount(option.count) }}</span>
        </template>
      </Listbox>
    </aside>

    <!-- ---- Entity detail ---- -->
    <div v-if="selected" class="entity-detail">
      <div class="detail-header">
        <div class="detail-name">{{ selected.isLabel ? selected.entity.name : relDisplayName(selected.entity) }}</div>
        <div class="detail-meta">
          <template v-if="selected.isLabel">
            <span v-if="selected.entity.classification.role !== 'ENTITY'" class="chip chip-tag">
              {{ selected.entity.classification.role }}
            </span>
            <span class="meta-stat"><span :title="selected.entity.statistics.nodeCount.toLocaleString()" class="stat-number">{{
                formatCount(selected.entity.statistics.nodeCount)
              }}</span> nodes</span>
          </template>
          <template v-else>
            <span class="meta-stat"><span :title="selected.entity.statistics.count.toLocaleString()" class="stat-number">{{
                formatCount(selected.entity.statistics.count)
              }}</span> rels</span>
            <div v-if="selected.entity.statistics.connections.length" class="connectivity">
              <div v-for="(conn, idx) in selected.entity.statistics.connections" :key="idx" class="conn-pair">
                <span v-for="label in conn.startLabels" :key="label" class="label-chip">{{ label }}</span>
                <span class="conn-arrow">→</span>
                <span v-for="label in conn.endLabels" :key="label" class="label-chip">{{ label }}</span>
              </div>
            </div>
          </template>
        </div>
      </div>

      <div class="detail-section two-col">
        <div class="field-group">
          <div class="section-label">Description</div>
          <Textarea
              v-model="editDescription"
              autoResize
              placeholder="Describe this entity…"
              rows="3"
              @blur="saveDescription"
          />
        </div>
        <div class="field-group">
          <div class="section-label">Data source</div>
          <InputText
              v-model="editDataSource"
              placeholder="e.g. Salesforce, Legacy ERP…"
              @blur="saveDataSource"
          />
        </div>
      </div>

      <!-- Properties table -->
      <div v-if="selected.entity.properties?.length" class="detail-section">
        <div class="section-label">Properties</div>
        <DataTable :value="selected.entity.properties" class="props-table" size="small" stripedRows>
          <Column field="name" header="Name">
            <template #body="{ data }">
              <span class="prop-name-cell">{{ data.name }}</span>
            </template>
          </Column>
          <Column header="Type">
            <template #body="{ data }">
              <span class="prop-type-cell">{{ data.statistics.types.join(' | ') }}</span>
            </template>
          </Column>
          <Column header="Req" style="width: 2.5rem; text-align: center">
            <template #body="{ data }">
              <span v-if="!data.statistics.nullable" class="req-dot" title="Required">•</span>
            </template>
          </Column>
          <Column header="Description" style="min-width: 10rem">
            <template #body="{ data }">
              <InputText
                  v-model="data.annotations.description"
                  fluid
                  placeholder="Add description…"
                  size="small"
                  @blur="() => savePropDescription(data, data.annotations.description)"
              />
            </template>
          </Column>
          <Column header="Data source" style="min-width: 10rem">
            <template #body="{ data }">
              <InputText
                  v-model="data.annotations.dataSource"
                  fluid
                  placeholder="Source system…"
                  size="small"
                  @blur="() => savePropDataSource(data, data.annotations.dataSource)"
              />
            </template>
          </Column>
        </DataTable>
      </div>

      <!-- Type parameters (parameterised relationship types) -->
      <div v-if="selected.entity.pattern" class="detail-section">
        <div class="section-label">Type parameters</div>
        <div class="type-params-hint">
          Parameterised: <code>{{ relDisplayName(selected.entity) }}</code>.
          Examples: {{
            selected.entity.pattern.instances.slice(0, 3).join(', ')
          }}{{ selected.entity.pattern.instances.length > 3 ? '…' : '' }}
        </div>
        <div class="type-params-hint exempt-hint">
          Grouped from relationship type names by the collector. To keep these
          {{ selected.entity.pattern.instances.length }} variants separate, re-collect with
          <code>--group-exempt {{ selected.entity.name.replace(/_$/, '') }}</code>.
        </div>
        <DataTable :value="selected.entity.pattern.parameters" class="props-table" size="small" style="margin-top: 10px">
          <Column field="position" header="Pos" style="width: 3rem"/>
          <Column header="Variable name" style="min-width: 8rem">
            <template #body="{ data }">
              <InputText
                  v-model="data.annotations.name"
                  :placeholder="'v' + (data.position + 1)"
                  fluid
                  size="small"
                  @blur="() => saveParamName(data, data.annotations.name)"
              />
            </template>
          </Column>
          <Column header="Example values">
            <template #body="{ data }">
              <span class="prop-type-cell">{{ data.exampleValues.slice(0, 4).join(', ') }}</span>
            </template>
          </Column>
          <Column header="Meaning">
            <template #body="{ data }">
              <InputText
                  v-model="data.annotations.description"
                  fluid
                  placeholder="Describe this parameter…"
                  size="small"
                  @blur="() => saveParamDescription(data, data.annotations.description)"
              />
            </template>
          </Column>
        </DataTable>
      </div>
    </div>

    <div v-else class="detail-empty">
      Select a label or relationship type
    </div>
  </div>
</template>

<script setup>
import {computed, ref, watch} from 'vue'
import Listbox from 'primevue/listbox'
import InputText from 'primevue/inputtext'
import Textarea from 'primevue/textarea'
import DataTable from 'primevue/datatable'
import Column from 'primevue/column'
import {useSchemaStore} from '../stores/schema.js'
import {formatCount, relDisplayName} from '../utils/format.js'
import {buildEntityGroups, selectionForOption} from '../utils/metadataOptions.js'
import {
  setEntityDataSource,
  setEntityDescription,
  setParameterDescription,
  setParameterName,
  setPropertyDataSource,
  setPropertyDescription
} from '../utils/annotations.js'

const store = useSchemaStore()

const selected = ref(null)   // { key, entity, isLabel }
const editDescription = ref('')
const editDataSource = ref('')

const entityGroups = computed(() =>
    buildEntityGroups(store.labels, store.relationshipTypes))

const selectedItem = ref(null)

watch(selectedItem, (option) => {
  const selection = selectionForOption(option)
  if (!selection) {
    selected.value = null
    return
  }
  selected.value = selection
  editDescription.value = selection.entity.annotations.description
  editDataSource.value = selection.entity.annotations.dataSource
})

function saveDescription() {
  if (!selected.value) return
  setEntityDescription(selected.value.entity, editDescription.value)
  store.markEdited()
}

function saveDataSource() {
  if (!selected.value) return
  setEntityDataSource(selected.value.entity, editDataSource.value)
  store.markEdited()
}

function savePropDescription(prop, description) {
  if (!selected.value) return
  setPropertyDescription(prop, description)
  store.markEdited()
}

function savePropDataSource(prop, dataSource) {
  if (!selected.value) return
  setPropertyDataSource(prop, dataSource)
  store.markEdited()
}

function saveParamName(param, name) {
  setParameterName(param, name)
  store.markEdited()
}

function saveParamDescription(param, description) {
  setParameterDescription(param, description)
  store.markEdited()
}
</script>

<style scoped>
.metadata-layout {
  display: flex;
  width: 100%;
  height: 100%;
  overflow: hidden;
  background: var(--bg-base);
}

/* ---- Sidebar with Listbox ---- */

.entity-sidebar {
  width: 260px;
  flex-shrink: 0;
  border-right: 1px solid var(--border);
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.entity-listbox {
  flex: 1;
  overflow: hidden;
  width: 100%;
  border: none;
  border-radius: 0;
  background: var(--bg-surface);
  display: flex;
  flex-direction: column;
}

.entity-listbox :deep(.p-listbox-header) {
  padding: 10px;
  border-bottom: 1px solid var(--border);
  border-radius: 0;
  background: var(--bg-surface);
}

.entity-listbox :deep(.p-listbox-list-container) {
  flex: 1;
  overflow-y: auto;
  max-height: none !important;
}

.entity-listbox :deep(.p-listbox-list) {
  padding: 0;
}

.entity-listbox :deep(.p-listbox-option-group) {
  padding: 7px 12px 4px;
  background: var(--bg-elevated);
  border-top: 3px solid var(--border-strong);
}

.entity-listbox :deep(.p-listbox-option) {
  border-radius: 0;
  border-bottom: 1px solid var(--border);
  padding: 7px 12px;
  gap: 8px;
}

.entity-listbox :deep(.p-listbox-option:last-child) {
  border-bottom: none;
}

.group-label {
  font-size: 10px;
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.08em;
  color: var(--text-secondary);
}

.entity-name {
  flex: 1;
  font-size: 13px;
  font-weight: 600;
  font-family: var(--font-mono);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rel-count {
  font-size: 11px;
  color: var(--text-secondary);
  font-family: var(--font-mono);
  flex-shrink: 0;
}

/* ---- Detail ---- */

.entity-detail {
  flex: 1;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
}

.detail-empty {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--text-muted);
  font-size: 14px;
}

.detail-header {
  padding: 20px 24px 16px;
  border-bottom: 1px solid var(--border);
  background: var(--bg-surface);
  flex-shrink: 0;
}

.detail-name {
  font-size: 20px;
  font-weight: 700;
  color: var(--text-primary);
  font-family: var(--font-mono);
  margin-bottom: 8px;
}

.detail-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.meta-stat {
  font-size: 12px;
  color: var(--text-secondary);
  font-family: var(--font-mono);
}

.stat-number {
  color: var(--text-secondary);
  font-weight: 600;
}

.connectivity {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.conn-pair {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: wrap;
}

.conn-arrow {
  color: var(--text-muted);
  font-size: 12px;
}

.detail-section {
  padding: 18px 24px;
  border-bottom: 1px solid var(--border-strong);
}

.detail-section:last-child {
  border-bottom: none;
}

.detail-section .section-label {
  margin-bottom: 10px;
}

.detail-section.two-col {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 20px;
}

.field-group {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

/* ---- Properties table ---- */

.prop-name-cell {
  font-family: var(--font-mono);
  font-weight: 700;
  font-size: 13px;
  color: var(--text-primary);
  white-space: nowrap;
}

.prop-type-cell {
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--text-secondary);
  white-space: nowrap;
}

.req-dot {
  color: var(--text-primary);
  font-size: 18px;
}

.type-params-hint {
  font-size: 12px;
  color: var(--text-secondary);
  line-height: 1.5;
  padding: 8px 10px;
  background: var(--bg-elevated);
  border-radius: 4px;
  border: 1px solid var(--border);
  font-family: var(--font-mono);
}

.exempt-hint {
  margin-top: 8px;
}
</style>
