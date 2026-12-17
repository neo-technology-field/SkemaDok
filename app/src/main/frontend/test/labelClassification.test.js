import {test} from 'node:test'
import assert from 'node:assert/strict'
import {
  setClassificationParent,
  setClassificationTaggedEntities,
  setLabelRole
} from '../src/utils/labelClassification.js'

function label(classification) {
  return {
    name: 'Employee',
    statistics: {nodeCount: 4, coLabels: ['Person']},
    properties: [{
      name: 'name',
      statistics: {types: ['STRING'], nullable: false, distinctCount: {kind: 'UNKNOWN'}},
      annotations: {description: 'Person name', dataSource: 'CRM'},
    }],
    classification: {role: 'ENTITY', parent: null, taggedEntities: [], ...classification},
    annotations: {description: 'A person', dataSource: 'CRM'},
    display: {colour: '#2d6a4f', properties: ['name']},
    removed: false,
  }
}

test('leaving hierarchy clears the parent without losing annotations', () => {
  const entity = label({role: 'HIERARCHY', parent: 'Person'})
  setLabelRole(entity, 'ENTITY')
  assert.equal(entity.classification.parent, null)
  assert.equal(entity.annotations.description, 'A person')
  assert.deepEqual(entity.classification.taggedEntities, [])
})

test('hierarchy to tag clears the parent and starts without hosts', () => {
  const entity = label({role: 'HIERARCHY', parent: 'Person'})
  setLabelRole(entity, 'TAG')
  assert.equal(entity.classification.parent, null)
  assert.deepEqual(entity.classification.taggedEntities, [])
})

test('leaving tag clears its hosts', () => {
  const entity = label({role: 'TAG', taggedEntities: ['Person', 'Company']})
  setLabelRole(entity, 'ENTITY')
  assert.deepEqual(entity.classification.taggedEntities, [])
})

test('entering hierarchy clears a stale parent', () => {
  const entity = label({role: 'ENTITY', parent: 'Person'})
  setLabelRole(entity, 'HIERARCHY')
  assert.equal(entity.classification.parent, null)
})

test('reapplying hierarchy keeps the parent the user chose', () => {
  const entity = label({role: 'HIERARCHY', parent: 'Person'})
  setLabelRole(entity, 'HIERARCHY')
  assert.equal(entity.classification.parent, 'Person')
})

test('reapplying tag keeps the hosts the user chose', () => {
  const entity = label({role: 'TAG', taggedEntities: ['Person']})
  setLabelRole(entity, 'TAG')
  assert.deepEqual(entity.classification.taggedEntities, ['Person'])
})

test('tag to hierarchy clears hosts as well', () => {
  const entity = label({role: 'TAG', taggedEntities: ['Person']})
  setLabelRole(entity, 'HIERARCHY')
  assert.deepEqual(entity.classification.taggedEntities, [])
  assert.equal(entity.classification.parent, null)
})

test('reapplying entity clears an incompatible stale parent', () => {
  const entity = label({role: 'ENTITY', parent: 'Person'})
  setLabelRole(entity, 'ENTITY')
  assert.equal(entity.classification.parent, null)
})

test('transitions retain annotations, statistics, colour and display properties', () => {
  const entity = label({role: 'TAG', taggedEntities: ['Person']})
  const statistics = entity.statistics
  const property = entity.properties[0]

  for (const role of ['ENTITY', 'HIERARCHY', 'TAG']) {
    setLabelRole(entity, role)
    assert.equal(entity.annotations.description, 'A person')
    assert.equal(entity.annotations.dataSource, 'CRM')
    assert.equal(entity.display.colour, '#2d6a4f')
    assert.deepEqual(entity.display.properties, ['name'])
    assert.equal(entity.statistics, statistics)
    assert.equal(entity.properties[0], property)
    assert.equal(entity.properties[0].annotations.description, 'Person name')
    assert.equal(entity.properties[0].annotations.dataSource, 'CRM')
    assert.equal(entity.removed, false)
  }
})

test('the helper mutates the classification in place and adds no flat fields', () => {
  const entity = label()
  assert.equal(setLabelRole(entity, 'TAG'), entity)
  assert.deepEqual(Object.keys(entity.classification).sort(), ['parent', 'role', 'taggedEntities'])
  assert.equal(entity.classification.role, 'TAG')
  assert.equal(entity.role, undefined)
  assert.equal(entity.extends, undefined)
  assert.equal(entity.taggedEntities, undefined)
})

test('an intentional parent clear keeps the hierarchy role', () => {
  const entity = label({role: 'HIERARCHY', parent: 'Person'})
  setClassificationParent(entity, null)
  assert.equal(entity.classification.role, 'HIERARCHY')
  assert.equal(entity.classification.parent, null)
})

test('an intentional host clear keeps the tag role', () => {
  const entity = label({role: 'TAG', taggedEntities: ['Person']})
  assert.equal(setClassificationTaggedEntities(entity, []), entity)
  assert.equal(entity.classification.role, 'TAG')
  assert.deepEqual(entity.classification.taggedEntities, [])
})

test('host selection copies its input', () => {
  const entity = label({role: 'TAG'})
  const hosts = ['Person', 'Company']
  setClassificationTaggedEntities(entity, hosts)
  hosts.push('Supplier')
  assert.deepEqual(entity.classification.taggedEntities, ['Person', 'Company'])
})
