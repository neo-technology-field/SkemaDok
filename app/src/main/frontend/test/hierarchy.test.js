import {test} from 'node:test'
import assert from 'node:assert/strict'
import {buildParentChildMap} from '../src/utils/hierarchy.js'
import {computeHierarchyBounds, translateSubtree} from '../src/utils/hierarchyBounds.js'

function label(name, classification, removed = false) {
  return {
    name,
    statistics: {nodeCount: 1, coLabels: []},
    properties: [],
    classification: {role: 'ENTITY', parent: null, taggedEntities: [], ...classification},
    annotations: {description: '', dataSource: ''},
    display: {colour: null, properties: []},
    removed,
  }
}

test('hierarchy parents come from the nested classification', () => {
  const labels = [
    label('Employee', {role: 'HIERARCHY', parent: 'Person'}),
    label('Person'),
  ]
  const map = buildParentChildMap(labels, ['Employee', 'Person'])
  assert.deepEqual([...map], [['Person', ['Employee']]])
})

test('a stale parent on an entity or tag label draws no hierarchy', () => {
  const labels = [
    label('Person', {role: 'ENTITY', parent: 'Party'}),
    label('Department', {role: 'TAG', parent: 'Party', taggedEntities: ['Person']}),
    label('Party'),
  ]
  assert.equal(buildParentChildMap(labels, ['Person', 'Department', 'Party']).size, 0)
})

test('a parent outside the view contributes no group', () => {
  const labels = [label('Employee', {role: 'HIERARCHY', parent: 'Person'})]
  assert.equal(buildParentChildMap(labels, ['Employee']).size, 0)
})

test('a missing parent contributes no group even when the view names it', () => {
  const labels = [label('Employee', {role: 'HIERARCHY', parent: 'Person'})]
  assert.equal(buildParentChildMap(labels, ['Employee', 'Person']).size, 0)
})

test('a removed parent contributes no group', () => {
  const labels = [
    label('Employee', {role: 'HIERARCHY', parent: 'Person'}),
    label('Person', {}, true),
  ]
  assert.equal(buildParentChildMap(labels, ['Employee', 'Person']).size, 0)
})

test('a direct or inherited TAG parent contributes no group', () => {
  const direct = [
    label('Employee', {role: 'HIERARCHY', parent: 'Department'}),
    label('Department', {role: 'TAG'}),
  ]
  assert.equal(buildParentChildMap(direct, ['Employee', 'Department']).size, 0)

  const inherited = [
    label('Leaf', {role: 'HIERARCHY', parent: 'Mid'}),
    label('Mid', {role: 'HIERARCHY', parent: 'Department'}),
    label('Department', {role: 'TAG'}),
  ]
  assert.equal(buildParentChildMap(inherited, ['Leaf', 'Mid', 'Department']).size, 0)
})

test('a cycle contributes no group and keeps valid neighbours', () => {
  const labels = [
    label('A', {role: 'HIERARCHY', parent: 'B'}),
    label('B', {role: 'HIERARCHY', parent: 'A'}),
    label('Employee', {role: 'HIERARCHY', parent: 'Person'}),
    label('Person'),
  ]
  const map = buildParentChildMap(labels, ['A', 'B', 'Employee', 'Person'])
  assert.deepEqual([...map], [['Person', ['Employee']]])
})

test('a nested chain keeps its group structure through the current fields', () => {
  const labels = [
    label('Slot', {role: 'HIERARCHY', parent: 'Shelf'}),
    label('Shelf', {role: 'HIERARCHY', parent: 'Store'}),
    label('Store', {role: 'HIERARCHY', parent: 'Region'}),
    label('Region'),
  ]
  const map = buildParentChildMap(labels, labels.map(l => l.name))
  assert.deepEqual([...map], [['Shelf', ['Slot']], ['Store', ['Shelf']], ['Region', ['Store']]])

  const saved = new Map([
    ['Slot', {x: 300, y: 400}],
    ['Shelf', {x: -200, y: -200}],
    ['Store', {x: -500, y: -500}],
    ['Region', {x: -900, y: -900}],
  ])
  const moved = translateSubtree(map, saved, 'Region', 100, 50)
  assert.deepEqual(Object.keys(moved).sort(), ['Shelf', 'Slot', 'Store'])
  assert.deepEqual(moved.Slot, {x: 400, y: 450})

  const bounds = computeHierarchyBounds(map, saved, {}, {}, {})
  const region = bounds.get('Region')
  const store = bounds.get('Store')
  const shelf = bounds.get('Shelf')
  assert.ok(region.x <= store.x && region.y <= store.y)
  assert.ok(store.x <= shelf.x && store.y <= shelf.y)
  assert.equal(bounds.get('Slot').isGroup, false)
})
