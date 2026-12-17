import {test} from 'node:test'
import assert from 'node:assert/strict'
import {isPropertyDisplayed, setLabelColour, toggleDisplayProperty} from '../src/utils/display.js'

function label() {
  return {
    name: 'Person',
    statistics: {nodeCount: 6, coLabels: []},
    properties: [],
    classification: {role: 'ENTITY', parent: null, taggedEntities: []},
    annotations: {description: '', dataSource: ''},
    display: {colour: null, properties: ['name', 'source']},
    removed: false,
  }
}

test('colour is written to the display component', () => {
  const entity = label()
  setLabelColour(entity, '#2d6a4f')
  assert.equal(entity.display.colour, '#2d6a4f')
  assert.equal(entity.color, undefined)
})

test('colour can be cleared explicitly', () => {
  const entity = label()
  setLabelColour(entity, '#2d6a4f')
  setLabelColour(entity, null)
  assert.equal(entity.display.colour, null)
})

test('toggling a displayed property preserves the order of the others', () => {
  const entity = label()
  assert.equal(isPropertyDisplayed(entity, 'name'), true)
  toggleDisplayProperty(entity, 'name')
  assert.deepEqual(entity.display.properties, ['source'])
  toggleDisplayProperty(entity, 'email')
  assert.deepEqual(entity.display.properties, ['source', 'email'])
  assert.equal(entity.displayProperties, undefined)
})
