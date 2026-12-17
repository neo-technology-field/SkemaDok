import {test} from 'node:test'
import assert from 'node:assert/strict'
import {formatCount, relDisplayName} from '../src/utils/format.js'

function relationship(pattern, name = 'KNOWS') {
  return {
    name,
    statistics: {count: 3, connections: []},
    properties: [],
    pattern,
    annotations: {description: '', dataSource: ''},
    display: {properties: []},
    removed: false,
  }
}

function parameter(position, name) {
  return {
    position,
    exampleValues: ['2024'],
    annotations: {name, description: ''},
  }
}

test('a plain type displays its name unchanged', () => {
  assert.equal(relDisplayName(relationship(null)), 'KNOWS')
})

test('an underscore in a plain name is not treated as a family', () => {
  assert.equal(relDisplayName(relationship(null, 'WORKS_FOR')), 'WORKS_FOR')
})

test('a family displays its base with each slot named in position order', () => {
  const family = relationship({
    parameters: [parameter(0, 'year'), parameter(1, 'quarter')],
    instances: ['WORKS_FOR_2024_1'],
  }, 'WORKS_FOR_')
  assert.equal(relDisplayName(family), 'WORKS_FOR_{year}_{quarter}')
})

test('a family without a trailing underscore keeps its base name', () => {
  const family = relationship({
    parameters: [parameter(0, 'year')],
    instances: ['FY2024'],
  }, 'KNOWS')
  assert.equal(relDisplayName(family), 'KNOWS_{year}')
})

test('the slot name comes from the parameter annotations', () => {
  const family = relationship({
    parameters: [parameter(0, 'fiscalYear')],
    instances: ['WORKS_FOR_2024'],
  }, 'WORKS_FOR_')
  assert.equal(relDisplayName(family), 'WORKS_FOR_{fiscalYear}')
})

test('counts still format compactly', () => {
  assert.equal(formatCount(null), '')
  assert.equal(formatCount(0), '0')
  assert.equal(formatCount(999), '999')
  assert.equal(formatCount(1_500), '1.5k')
})
