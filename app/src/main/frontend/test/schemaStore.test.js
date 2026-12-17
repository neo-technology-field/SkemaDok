import {afterEach, test} from 'node:test'
import assert from 'node:assert/strict'
import {createPinia, setActivePinia} from 'pinia'
import {useSchemaStore} from '../src/stores/schema.js'

function document() {
  return {
    $schema: 'skemadok/2.0',
    capturedAt: '2026-11-01T10:00:00Z',
    lastEditedAt: null,
    database: {address: 'bolt://localhost:7687', name: 'neo4j', version: '5.26.0'},
    nodeLabels: [{
      name: 'Person',
      statistics: {nodeCount: 6, coLabels: []},
      properties: [],
      classification: {role: 'ENTITY', parent: null, taggedEntities: []},
      annotations: {description: '', dataSource: ''},
      display: {colour: null, properties: []},
      removed: false,
    }],
    relationshipTypes: [],
    constraints: [],
    indexes: [],
    views: [],
  }
}

const originalFetch = globalThis.fetch

afterEach(() => {
  globalThis.fetch = originalFetch
})

test('the store exposes the root arrays as the document arrays, not a flattened copy', () => {
  setActivePinia(createPinia())
  const store = useSchemaStore()
  store.document = document()

  assert.ok(Array.isArray(store.labels))
  assert.equal(store.labels, store.document.nodeLabels)
  assert.equal(store.relationshipTypes, store.document.relationshipTypes)
  assert.equal(store.views, store.document.views)
  assert.equal(store.constraints, store.document.constraints)
  assert.equal(store.indexes, store.document.indexes)

  store.labels.push({name: 'Company'})
  assert.equal(store.document.nodeLabels.length, 2)
})

test('save sends the whole current document with the literal 2.0 marker', async () => {
  setActivePinia(createPinia())
  const store = useSchemaStore()
  store.document = document()
  store.document.nodeLabels[0].classification.role = 'TAG'
  store.markEdited()

  let captured = null
  globalThis.fetch = async (url, options) => {
    captured = {url, options}
    return new Response(null, {status: 204})
  }

  await store.saveSchema()

  assert.equal(captured.url, '/api/schema')
  assert.equal(captured.options.method, 'PUT')
  const body = JSON.parse(captured.options.body)
  assert.equal(body.$schema, 'skemadok/2.0')
  assert.equal(body.nodeLabels[0].classification.role, 'TAG')
  assert.equal(body.database.name, 'neo4j')
  assert.equal(store.dirty, false)
})
