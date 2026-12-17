import {test} from 'node:test'
import assert from 'node:assert/strict'
import {
  computeHierarchyBounds,
  occupiedLabelBoxes,
  PAD_L, PAD_R, PAD_T, PAD_B,
  HEADER_H, PROP_ROW_H, CHIP_ROW_H,
  DEFAULT_LEAF_W, DEFAULT_LEAF_H,
} from '../src/utils/hierarchyBounds.js'

const childAt = (x, y) => ({x, y})
const dims = (w, h) => ({width: w, height: h})

test('a parent wraps its direct child', () => {
  const map = new Map([['File', ['Type']]])
  const bounds = computeHierarchyBounds(map,
      new Map([['Type', childAt(100, 200)]]),
      new Map([['Type', dims(160, 80)]]),
      new Map(), new Map())

  const file = bounds.get('File')
  const type = bounds.get('Type')
  assert.equal(type.isGroup, false)
  assert.equal(file.isGroup, true)
  assert.equal(file.x, 100 - PAD_L)
  assert.equal(file.y, 200 - HEADER_H - PAD_T)
  assert.equal(file.w, 160 + PAD_L + PAD_R)
  assert.equal(file.h, HEADER_H + PAD_T + 80 + PAD_B)
})

test('a grandparent wraps the whole subtree, not just the direct child', () => {
  // Regression case: a mid-chain label is both child and parent. The grandparent box must enclose the mid-chain group rectangle, which already contains the leaf, not the mid-chain saved position.
  const map = new Map([['File', ['Type']], ['Type', ['Class']]])
  const bounds = computeHierarchyBounds(map,
      new Map([['Type', childAt(-500, 0)], ['Class', childAt(300, 400)]]),
      new Map([['Class', dims(160, 80)]]),
      new Map(), new Map())

  const file = bounds.get('File')
  const type = bounds.get('Type')
  const cls = bounds.get('Class')

  // Type's group wraps Class at (300, 400), ignoring Type's own saved position.
  assert.equal(type.isGroup, true)
  assert.equal(type.x, 300 - PAD_L)
  assert.equal(type.y, 400 - HEADER_H - PAD_T)

  // File group wraps the Type full rectangle. It reaches down to Class, not to the saved position of the Type label.
  assert.ok(file.x <= type.x, 'File must start left of Type')
  assert.ok(file.x + file.w >= type.x + type.w, 'File must end right of Type')
  assert.ok(file.y <= type.y, 'File must start above Type')
  assert.ok(file.y + file.h >= type.y + type.h, 'File must end below Type')
  assert.ok(file.x <= cls.x && file.x + file.w >= cls.x + DEFAULT_LEAF_W,
      'File must enclose the leaf Class as well')
  assert.equal(cls.isGroup, false)
})

test('deeper groups get a higher depth for zIndex stacking', () => {
  const map = new Map([['File', ['Type']], ['Type', ['Class']]])
  const bounds = computeHierarchyBounds(map,
      new Map([['Class', childAt(0, 0)]]),
      new Map(), new Map(), new Map())

  assert.equal(bounds.get('File').depth, 0)
  assert.equal(bounds.get('Type').depth, 1)
  assert.equal(bounds.get('Class').depth, 0)
})

test('the header area grows with displayed properties and a chip row', () => {
  const map = new Map([['File', ['Type']]])
  const plain = computeHierarchyBounds(map,
      new Map([['Type', childAt(0, 0)]]), new Map(), new Map(), new Map())
  const withProps = computeHierarchyBounds(map,
      new Map([['Type', childAt(0, 0)]]), new Map(),
      new Map([['File', 3]]), new Map())
  const withPropsAndChips = computeHierarchyBounds(map,
      new Map([['Type', childAt(0, 0)]]), new Map(),
      new Map([['File', 3]]), new Map([['File', 1]]))

  assert.equal(withProps.get('File').h, plain.get('File').h + 3 * PROP_ROW_H)
  assert.equal(withPropsAndChips.get('File').h,
      withProps.get('File').h + CHIP_ROW_H)
})

test('a label without a saved position falls back to the origin with default size', () => {
  const map = new Map([['File', ['Type']]])
  const bounds = computeHierarchyBounds(map, new Map(), new Map(), new Map(), new Map())

  const type = bounds.get('Type')
  assert.deepEqual({x: type.x, y: type.y, w: type.w, h: type.h},
      {x: 0, y: 0, w: DEFAULT_LEAF_W, h: DEFAULT_LEAF_H})
})

test('cyclic extends data does not hang and still yields bounds', () => {
  const map = new Map([['A', ['B']], ['B', ['A']]])
  const bounds = computeHierarchyBounds(map,
      new Map([['A', childAt(0, 0)]]), new Map(), new Map(), new Map())

  assert.ok(bounds.get('A'))
  assert.ok(bounds.get('B'))
})

test('a group occupies its computed subtree rectangle, not its saved position', () => {
  // Placement regression: a group's saved position is stale in Boxes mode, because the rectangle is derived from its children. Scaling that stale position by the computed size leaves most of the container unaccounted for, so a new label can be dropped inside an existing box.
  const map = new Map([['Region', ['Store']]])
  const saved = new Map([
    ['Region', {x: 900, y: 900}],
    ['Store', {x: 300, y: 400}],
  ])
  const groupBounds = computeHierarchyBounds(map, saved,
      new Map([['Store', dims(160, 80)]]), new Map(), new Map())

  const boxes = occupiedLabelBoxes(saved, groupBounds, new Map([['Store', dims(160, 80)]]))
  const region = boxes.find(b => b.id === 'Region')
  const store = boxes.find(b => b.id === 'Store')

  assert.deepEqual({x: region.x, y: region.y, w: region.w, h: region.h},
      {x: 300 - PAD_L, y: 400 - HEADER_H - PAD_T, w: 160 + PAD_L + PAD_R,
        h: HEADER_H + PAD_T + 80 + PAD_B})
  assert.deepEqual({x: store.x, y: store.y, w: store.w, h: store.h},
      {x: 300, y: 400, w: 160, h: 80})
})

test('an unmeasured label without a group falls back to the estimate', () => {
  const boxes = occupiedLabelBoxes(new Map([['Alone', {x: 40, y: 50}]]), new Map(), {})
  assert.deepEqual(boxes, [{id: 'Alone', x: 40, y: 50, w: 220, h: 50}])
})

test('plain-object input produces the same boxes as Map input', () => {
  // Production passes plain objects for saved positions and measured dimensions, while the regression above uses Maps. Both branches must agree.
  const map = new Map([['Region', ['Store']]])
  const savedMap = new Map([['Region', {x: 900, y: 900}], ['Store', {x: 300, y: 400}]])
  const dimsMap = new Map([['Store', dims(160, 80)]])
  const savedObject = {Region: {x: 900, y: 900}, Store: {x: 300, y: 400}}
  const dimsObject = {Store: dims(160, 80)}

  const fromMap = occupiedLabelBoxes(savedMap,
      computeHierarchyBounds(map, savedMap, dimsMap, new Map(), new Map()), dimsMap)
  const fromObjects = occupiedLabelBoxes(savedObject,
      computeHierarchyBounds(map, savedObject, dimsObject, {}, {}), dimsObject)

  assert.deepEqual(fromObjects, fromMap)
  const region = fromObjects.find(b => b.id === 'Region')
  assert.deepEqual({x: region.x, y: region.y, w: region.w, h: region.h},
      {x: 300 - PAD_L, y: 400 - HEADER_H - PAD_T, w: 160 + PAD_L + PAD_R,
        h: HEADER_H + PAD_T + 80 + PAD_B})
})

test('sibling groups under one parent are both enclosed', () => {
  const map = new Map([['File', ['Alpha', 'Beta']], ['Alpha', ['AlphaLeaf']]])
  const bounds = computeHierarchyBounds(map,
      new Map([['AlphaLeaf', childAt(0, 0)], ['Beta', childAt(1000, 0)]]),
      new Map([['AlphaLeaf', dims(160, 80)], ['Beta', dims(160, 80)]]),
      new Map(), new Map())

  const file = bounds.get('File')
  const alpha = bounds.get('Alpha')
  const beta = bounds.get('Beta')
  assert.ok(file.x <= alpha.x && file.x + file.w >= alpha.x + alpha.w)
  assert.ok(file.x <= beta.x && file.x + file.w >= beta.x + beta.w)
  // Alpha's group overhangs its leaf by PAD_L on each side, and File adds another PAD_L / PAD_R around the union: 1000 + 160 + PAD_R + 2 * PAD_L.
  assert.equal(file.w, 1000 + 160 + PAD_R + 2 * PAD_L)
})
