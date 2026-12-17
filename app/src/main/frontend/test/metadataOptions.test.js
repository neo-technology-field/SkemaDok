import {test} from 'node:test'
import assert from 'node:assert/strict'
import {buildEntityGroups, selectionForOption} from '../src/utils/metadataOptions.js'

function label(name, nodeCount, classification) {
  return {
    name,
    statistics: {nodeCount, coLabels: []},
    properties: [],
    classification: {role: 'ENTITY', parent: null, taggedEntities: [], ...classification},
    annotations: {description: '', dataSource: ''},
    display: {colour: null, properties: []},
    removed: false,
  }
}

function relationship(name, count, pattern = null) {
  return {
    name,
    statistics: {count, connections: [{startLabels: ['Person'], endLabels: ['Person'], count}]},
    properties: [],
    pattern,
    annotations: {description: '', dataSource: ''},
    display: {properties: []},
    removed: false,
  }
}

function parameter(position, name) {
  return {position, exampleValues: ['2024'], annotations: {name, description: ''}}
}

function fixture() {
  const person = label('Person', 6)
  const knows = label('KNOWS', 12, {role: 'HIERARCHY', parent: 'Person'})
  const worksForLabel = label('WORKS_FOR_', 2)
  const knowsRelationship = relationship('KNOWS', 7)
  const worksForFamily = relationship('WORKS_FOR_', 3, {
    parameters: [parameter(0, 'year'), parameter(1, 'quarter')],
    instances: ['WORKS_FOR_2024_1', 'WORKS_FOR_2024_2'],
  })
  return {
    person,
    knows,
    worksForLabel,
    knowsRelationship,
    worksForFamily,
    groups: buildEntityGroups(
        [person, knows, worksForLabel],
        [knowsRelationship, worksForFamily]),
  }
}

function option(groups, groupIndex, itemIndex) {
  return groups[groupIndex].items[itemIndex]
}

test('a same-named label and relationship are separate kind-qualified options', () => {
  const {groups, knows, knowsRelationship} = fixture()

  const labelItem = option(groups, 0, 1)
  const relationshipItem = option(groups, 1, 0)

  assert.equal(labelItem.key, 'label:KNOWS')
  assert.equal(relationshipItem.key, 'relationship:KNOWS')
  assert.notEqual(labelItem.key, relationshipItem.key)

  assert.equal(labelItem.displayName, 'KNOWS')
  assert.equal(relationshipItem.displayName, 'KNOWS')
  assert.equal(labelItem.count, 12)
  assert.equal(relationshipItem.count, 7)
  assert.equal(labelItem.role, 'HIERARCHY')
  assert.equal(relationshipItem.role, null)

  assert.equal(labelItem.entity, knows)
  assert.equal(relationshipItem.entity, knowsRelationship)
})

test('each same-named option opens its own editor and keeps its own entity', () => {
  const {groups, knows, knowsRelationship} = fixture()

  const labelSelection = selectionForOption(option(groups, 0, 1))
  const relationshipSelection = selectionForOption(option(groups, 1, 0))

  assert.deepEqual(labelSelection, {
    key: 'label:KNOWS', entity: knows, isLabel: true,
  })
  assert.deepEqual(relationshipSelection, {
    key: 'relationship:KNOWS', entity: knowsRelationship, isLabel: false,
  })
  assert.notEqual(labelSelection.key, relationshipSelection.key)
})

test('a patterned family is independently selectable and displays its family name', () => {
  const {groups, worksForFamily, worksForLabel} = fixture()

  const familyItem = option(groups, 1, 1)
  assert.equal(familyItem.key, 'relationship:WORKS_FOR_')
  assert.equal(familyItem.displayName, 'WORKS_FOR_{year}_{quarter}')
  assert.equal(familyItem.count, 3)
  assert.equal(familyItem.role, null)
  assert.equal(familyItem.entity, worksForFamily)

  const familySelection = selectionForOption(familyItem)
  assert.equal(familySelection.isLabel, false)
  assert.equal(familySelection.entity, worksForFamily)

  const sameNamedLabel = option(groups, 0, 2)
  assert.equal(sameNamedLabel.key, 'label:WORKS_FOR_')
  assert.equal(sameNamedLabel.displayName, 'WORKS_FOR_')
  assert.equal(sameNamedLabel.entity, worksForLabel)
  assert.notEqual(sameNamedLabel.key, familyItem.key)
})

test('all options with the same raw name stay individually addressable', () => {
  const {groups} = fixture()
  const all = groups.flatMap(group => group.items)
  assert.equal(new Set(all.map(item => item.key)).size, all.length)
  assert.deepEqual(all.map(item => item.count).sort((a, b) => a - b), [2, 3, 6, 7, 12])
})

test('an empty selection resolves to no editor', () => {
  assert.equal(selectionForOption(null), null)
})
