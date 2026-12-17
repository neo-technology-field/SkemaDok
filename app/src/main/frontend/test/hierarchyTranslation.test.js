import {test} from 'node:test'
import assert from 'node:assert/strict'
import {readFileSync} from 'node:fs'
import {runInNewContext} from 'node:vm'
import {babelParse, parse} from '@vue/compiler-sfc'
import * as hierarchy from '../src/utils/hierarchyBounds.js'
import * as constraints from '../src/utils/constraints.js'
import {computeAnchors} from '../src/composables/useConnectionPoints.js'
import {relDisplayName} from '../src/utils/format.js'

// Run the component's actual handlers with plain state. Vue Flow and ELK are outside this boundary: the regression concerns committing their coordinates.
function canvas() {
  const source = parse(readFileSync(new URL('../src/components/SchemaGraph.vue', import.meta.url), 'utf8'))
      .descriptor.scriptSetup.content
  const names = ['applyLayoutPositions', 'onNodeDragStart', 'onNodeDrag', 'onNodeDragStop', 'renderedBoxes', 'annotateProps', 'translateSelfLoops']
  const declarations = babelParse(source, {sourceType: 'module'}).program.body
  const handlers = declarations
      .filter(node => node.type === 'FunctionDeclaration' && names.includes(node.id.name))
      .map(node => source.slice(node.start, node.end)).join('\n')
  const parentChildMap = new Map([
    ['Region', ['Store', 'Counter']], ['Store', ['Shelf', 'Endcap']], ['Shelf', ['Slot', 'Bay']],
  ])
  const initial = {
    Region: {x: -900, y: -900}, Store: {x: -500, y: -500}, Shelf: {x: -200, y: -200},
    Slot: {x: 300, y: 400}, Bay: {x: 500, y: 420}, Endcap: {x: 700, y: 500},
    Counter: {x: 1000, y: 600}, Other: {x: 1800, y: 0},
  }
  const state = {
    ...hierarchy, ...constraints, parentChildMap: {value: parentChildMap}, savedPositions: {value: structuredClone(initial)},
    props: {view: {labels: Object.keys(initial), relationshipTypes: ['LINKS'], layout: {nodes: structuredClone(initial)}}},
    hierarchyMode: {value: 'boxes'},
    groupDragSnapshot: {value: null}, ensureLayout() {}, requestRouting() {},
    store: {
      constraints: [], indexes: [],
      relationshipTypes: [{
        name: 'LINKS',
        statistics: {count: 1, connections: [{startLabels: ['Store'], endLabels: ['Other'], count: 1}]},
        properties: [],
        pattern: null,
        annotations: {description: '', dataSource: ''},
        display: {properties: []},
        removed: false,
      }],
    },
    computeAnchors, relDisplayName,
    computed: fn => ({get value() { return fn() }}),
  }
  const bounds = () => hierarchy.computeHierarchyBounds(parentChildMap, state.savedPositions.value, {}, {}, {})
  state.hierarchyBounds = {get value() {return bounds()}}
  state.nodeDimensions = {value: Object.fromEntries(Object.keys(initial).map(id => [id, {width: 160, height: 80}]))}
  state.flowNodes = {get value() {
    const rendered = bounds()
    return Object.entries(state.savedPositions.value).map(([id, position]) => {
      const rect = rendered.get(id)
      return {id, type: rect?.isGroup ? 'groupNode' : 'labelNode',
        position: rect ? {x: rect.x, y: rect.y} : position,
        data: rect?.isGroup ? {groupWidth: rect.w, groupHeight: rect.h} : {}}
    })
  }}
  const edgeExpression = declarations.find(node => node.type === 'VariableDeclaration'
      && node.declarations[0].id.name === 'flowEdges').declarations[0].init
  const api = runInNewContext(`${handlers}\nconst flowEdges = ${source.slice(edgeExpression.start, edgeExpression.end)};
      ({applyLayoutPositions, onNodeDragStart, onNodeDrag, onNodeDragStop, renderedBoxes, flowEdges})`, state)
  return {api, state, bounds}
}

function assertTranslated({state, bounds}) {
  // VM objects have another realm's prototypes. Compare the persisted JSON values.
  const positions = JSON.parse(JSON.stringify(state.savedPositions.value))
  assert.deepEqual(positions.Slot, {x: 420, y: 320})
  assert.deepEqual(positions.Bay, {x: 620, y: 340})
  assert.deepEqual(positions.Endcap, {x: 820, y: 420})
  assert.deepEqual(positions.Counter, {x: 1120, y: 520})
  assert.deepEqual(positions.Other, {x: 1800, y: 0})
  assert.deepEqual(JSON.parse(JSON.stringify(state.props.view.layout.nodes)), positions)
  const rendered = bounds()
  for (const [id, expected] of [
    ['Region', {x: 378, y: 164, w: 938, h: 456}],
    ['Store', {x: 392, y: 216, w: 624, h: 304}],
    ['Shelf', {x: 406, y: 268, w: 410, h: 172}],
  ]) {
    const {x, y, w, h} = rendered.get(id)
    assert.deepEqual({x, y, w, h}, expected, id)
  }
  assert.equal(positions.Bay.x - positions.Slot.x, 200)
  assert.equal(positions.Endcap.y - positions.Slot.y, 100)
}

test('auto-layout translates every nested group and leaf sibling once, preserving bounds', () => {
  const fixture = canvas()
  const {x, y} = fixture.bounds().get('Region')
  fixture.api.applyLayoutPositions({Region: {x: 378, y: 164}},
      {positions: {Region: {x, y}}, groupIds: new Set(['Region', 'Store', 'Shelf'])})
  assertTranslated(fixture)
})

test('drag updates and drag-stop translate from the same snapshot without accumulating deltas', () => {
  const fixture = canvas()
  fixture.api.onNodeDragStart({node: {id: 'Region', position: {x: 258, y: 244}}})
  fixture.api.onNodeDrag({node: {id: 'Region', position: {x: 318, y: 204}}})
  fixture.api.onNodeDrag({node: {id: 'Region', position: {x: 378, y: 164}}})
  fixture.api.onNodeDragStop({node: {id: 'Region', position: {x: 378, y: 164}}})
  assertTranslated(fixture)
})

test('single-node layout leaves unrelated proposals untouched', () => {
  const fixture = canvas()
  fixture.api.applyLayoutPositions({Region: {x: 378, y: 164}, Other: {x: -10, y: -10}},
      {positions: {Region: {x: 258, y: 244}}, groupIds: new Set(['Region'])}, 'Region')
  assertTranslated(fixture)
})

test('rendered routing boxes carry containment only when hierarchy containers are visible', () => {
  const {api, state} = canvas()
  const boxes = api.renderedBoxes()
  assert.equal(boxes.Slot.parentId, 'Shelf')
  assert.equal(boxes.Shelf.parentId, 'Store')
  assert.equal(boxes.Store.parentId, 'Region')
  assert.equal(boxes.Counter.parentId, 'Region')
  assert.equal(boxes.Region.parentId, undefined)
  assert.equal(boxes.Other.parentId, undefined)
  state.hierarchyMode.value = 'edges'
  assert.equal(api.renderedBoxes().Slot.parentId, undefined)
})

test('nested relationship routes render above container fills but below leaf nodes', () => {
  const {api, state} = canvas()
  const edge = api.flowEdges.value.find(edge => edge.source === 'Store')
  assert.equal(edge.target, 'Other')
  assert.equal(edge.id, 'LINKS--Store--Other')
  assert.equal(edge.data.relName, 'LINKS')
  assert.equal(edge.data.label, 'LINKS')
  assert.ok(edge.zIndex > 2, 'an endpoint stub must not be hidden behind its enclosing group fill')
  assert.ok(edge.zIndex < 1001, 'leaf nodes must remain above routed edges')
  state.hierarchyMode.value = 'none'
  assert.ok((api.flowEdges.value[0].zIndex ?? 0) === 0, 'flat-mode layering must be unchanged')
})
