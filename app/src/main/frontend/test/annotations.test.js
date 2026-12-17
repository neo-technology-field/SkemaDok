import {test} from 'node:test'
import assert from 'node:assert/strict'
import {
  setEntityDataSource,
  setEntityDescription,
  setParameterDescription,
  setParameterName,
  setPropertyDataSource,
  setPropertyDescription
} from '../src/utils/annotations.js'

function relationship() {
  return {
    name: 'WORKS_FOR_',
    statistics: {count: 2, connections: []},
    properties: [{
      name: 'since',
      statistics: {types: ['INTEGER'], nullable: true, distinctCount: {kind: 'EXACT', count: 2}},
      annotations: {description: '', dataSource: ''},
    }],
    pattern: {
      parameters: [{
        position: 0,
        exampleValues: ['2024'],
        annotations: {name: 'year', description: ''},
      }],
      instances: ['WORKS_FOR_2024'],
    },
    annotations: {description: '', dataSource: ''},
    display: {properties: []},
    removed: false,
  }
}

test('entity description and source are written to the annotations component', () => {
  const entity = relationship()
  setEntityDescription(entity, 'Employment')
  setEntityDataSource(entity, 'HR')
  assert.deepEqual(entity.annotations, {description: 'Employment', dataSource: 'HR'})
  assert.equal(entity.description, undefined)
  assert.equal(entity.dataSource, undefined)
})

test('property annotations are edited without touching statistics', () => {
  const property = relationship().properties[0]
  const statistics = property.statistics
  setPropertyDescription(property, 'Start year')
  setPropertyDataSource(property, 'HR')
  assert.deepEqual(property.annotations, {description: 'Start year', dataSource: 'HR'})
  assert.equal(property.statistics, statistics)
  assert.deepEqual(property.statistics.types, ['INTEGER'])
  assert.equal(property.description, undefined)
  assert.equal(property.dataSource, undefined)
})

test('clearing an annotation stores empty text rather than dropping the key', () => {
  const entity = relationship()
  setEntityDescription(entity, 'Employment')
  setEntityDescription(entity, '')
  assert.equal(entity.annotations.description, '')
  assert.ok(Object.hasOwn(entity.annotations, 'description'))
})

test('parameter name and description are written to the parameter annotations', () => {
  const parameter = relationship().pattern.parameters[0]
  setParameterName(parameter, 'quarter')
  setParameterDescription(parameter, 'Fiscal quarter')
  assert.deepEqual(parameter.annotations, {name: 'quarter', description: 'Fiscal quarter'})
  assert.equal(parameter.name, undefined)
  assert.equal(parameter.description, undefined)
})

test('a blank parameter name falls back to the positional default', () => {
  const parameter = relationship().pattern.parameters[0]
  setParameterName(parameter, '')
  assert.equal(parameter.annotations.name, 'v1')
})
