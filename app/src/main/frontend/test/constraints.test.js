import {test} from 'node:test'
import assert from 'node:assert/strict'
import {
  compositeConstraintsForLabel,
  constraintsFor,
  indexesFor,
  isPropertyConstrained,
  isPropertyIndexed
} from '../src/utils/constraints.js'

function constraint(overrides) {
  return {
    name: 'constraint',
    type: 'NODE_PROPERTY_UNIQUENESS',
    target: {kind: 'NODE', names: ['Person']},
    properties: ['external', 'source'],
    statistics: {tupleDistinctCount: 6},
    ...overrides,
  }
}

function index(overrides) {
  return {
    name: 'index',
    type: 'RANGE',
    state: 'ONLINE',
    indexConfig: '{}',
    target: {kind: 'NODE', names: ['Person']},
    properties: ['name'],
    readCount: 0,
    ...overrides,
  }
}

test('composite groups are derived from root constraints for the node label', () => {
  const composite = constraint()
  const constraints = [
    composite,
    constraint({name: 'other_label', target: {kind: 'NODE', names: ['Company']}}),
    constraint({name: 'rel_target', target: {kind: 'RELATIONSHIP', names: ['Person']}}),
  ]

  assert.deepEqual(compositeConstraintsForLabel(constraints, 'Person'), [composite])
  assert.equal(
      compositeConstraintsForLabel(constraints, 'Person')[0].statistics.tupleDistinctCount, 6)
})

test('single-property and non-uniqueness constraints are not composite groups', () => {
  const constraints = [
    constraint({name: 'single', properties: ['name']}),
    constraint({name: 'existence', type: 'NODE_PROPERTY_EXISTENCE'}),
    constraint({name: 'type', type: 'NODE_PROPERTY_TYPE'}),
    constraint({name: 'unrecognised', type: 'FUTURE_CONSTRAINT'}),
  ]

  assert.deepEqual(compositeConstraintsForLabel(constraints, 'Person'), [])
})

test('node key constraints over several properties count as composite uniqueness', () => {
  const key = constraint({name: 'person_key', type: 'NODE_KEY'})
  assert.deepEqual(compositeConstraintsForLabel([key], 'Person'), [key])
})

test('root lookups keep node labels and relationship types apart', () => {
  const constraints = [
    constraint({name: 'node', target: {kind: 'NODE', names: ['KNOWS']}}),
    constraint({
      name: 'rel',
      type: 'RELATIONSHIP_PROPERTY_UNIQUENESS',
      target: {kind: 'RELATIONSHIP', names: ['KNOWS']},
    }),
  ]
  const indexes = [
    index({name: 'node_index', target: {kind: 'NODE', names: ['KNOWS']}}),
    index({name: 'rel_index', target: {kind: 'RELATIONSHIP', names: ['KNOWS']}}),
  ]

  assert.deepEqual(constraintsFor(constraints, 'NODE', 'KNOWS').map(c => c.name), ['node'])
  assert.deepEqual(constraintsFor(constraints, 'RELATIONSHIP', 'KNOWS').map(c => c.name), ['rel'])
  assert.deepEqual(indexesFor(indexes, 'NODE', 'KNOWS').map(i => i.name), ['node_index'])
  assert.deepEqual(indexesFor(indexes, 'RELATIONSHIP', 'KNOWS').map(i => i.name), ['rel_index'])
})

test('property markers use the uniqueness kind of the matched entity', () => {
  const constraints = [constraint()]
  assert.equal(isPropertyConstrained(constraints, 'source'), true)
  assert.equal(isPropertyConstrained(constraints, 'name'), false)
  assert.equal(isPropertyConstrained([constraint({name: 'existence', type: 'NODE_PROPERTY_EXISTENCE'})], 'source'), false)
})

test('lookup and offline indexes do not mark a property', () => {
  assert.equal(isPropertyIndexed([index()], 'name'), true)
  assert.equal(isPropertyIndexed([index({type: 'LOOKUP', properties: []})], 'name'), false)
  assert.equal(isPropertyIndexed([index({state: 'POPULATING'})], 'name'), false)
  assert.equal(isPropertyIndexed([index({properties: ['source']})], 'name'), false)
})
