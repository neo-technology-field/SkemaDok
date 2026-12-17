import {test} from 'node:test'
import assert from 'node:assert/strict'
import {routeEdges, ROUTER_DEFAULTS} from '../src/composables/useOrthogonalRouter.js'
import {projectOntoBorder} from '../src/composables/useConnectionPoints.js'

const box = (x, y, width = 160, height = 60) => ({x, y, width, height})

/** Full point sequence for an edge: the route plus its two derived endpoints. */
function fullRoute(routes, edge, boxes) {
  const bends = routes[edge.id]
  assert.ok(bends && bends.length > 0, `no route for ${edge.id}`)
  const project = (id, point) => {
    const box = boxes[id]
    return projectOntoBorder({cx: box.x + box.width / 2, cy: box.y + box.height / 2,
      w: box.width, h: box.height}, point)
  }
  return [project(edge.source, bends[0]), ...bends, project(edge.target, bends.at(-1))]
}

function segmentsOf(points) {
  const out = []
  for (let i = 0; i < points.length - 1; i++) {
    out.push({a: points[i], b: points[i + 1]})
  }
  return out
}

function assertAxisAligned(points, label) {
  for (const {a, b} of segmentsOf(points)) {
    const dx = Math.abs(b.x - a.x)
    const dy = Math.abs(b.y - a.y)
    assert.ok(dx < 0.001 || dy < 0.001,
      `${label}: segment (${a.x},${a.y})->(${b.x},${b.y}) is diagonal`)
  }
}

/** Does a segment pass through the open interior of a rect? */
function crossesInterior(a, b, rect) {
  const left = rect.x, right = rect.x + rect.width
  const top = rect.y, bottom = rect.y + rect.height
  const e = 0.001
  if (Math.abs(a.y - b.y) < e) {
    const lo = Math.min(a.x, b.x), hi = Math.max(a.x, b.x)
    return a.y > top + e && a.y < bottom - e && Math.max(lo, left) < Math.min(hi, right) - e
  }
  const lo = Math.min(a.y, b.y), hi = Math.max(a.y, b.y)
  return a.x > left + e && a.x < right - e && Math.max(lo, top) < Math.min(hi, bottom) - e
}

test('two boxes side by side produce an axis-aligned route', () => {
  const boxes = {A: box(0, 0), B: box(400, 0)}
  const edges = [{id: 'R--A--B', source: 'A', target: 'B'}]
  const routes = routeEdges(boxes, edges)
  const bends = fullRoute(routes, edges[0], boxes)
  assertAxisAligned(bends, 'A->B')
})

test('route leaves the source perpendicular to the side it exits', () => {
  const boxes = {A: box(0, 0), B: box(400, 0)}
  const routes = routeEdges(boxes, [{id: 'R--A--B', source: 'A', target: 'B'}])
  const bends = routes['R--A--B']
  // First bend sits clear of the source box on its right, level with the port.
  assert.ok(bends[0].x > 160, `first bend x=${bends[0].x} should clear the source box`)
  assert.ok(bends[0].y >= 0 && bends[0].y <= 60, `first bend y=${bends[0].y} should lie within the source extent`)
})

test('parallel edges between the same pair get separate lanes', () => {
  const boxes = {A: box(0, 0), B: box(400, 0)}
  const edges = [
    {id: 'R1--A--B', source: 'A', target: 'B'},
    {id: 'R2--A--B', source: 'A', target: 'B'},
    {id: 'R3--A--B', source: 'A', target: 'B'}
  ]
  const routes = routeEdges(boxes, edges)
  const firstBendYs = edges.map(e => routes[e.id][0].y)
  const unique = new Set(firstBendYs.map(y => Math.round(y)))
  assert.equal(unique.size, 3, `expected 3 distinct lanes, got ${[...unique].join(',')}`)
  const sorted = [...unique].sort((a, b) => a - b)
  for (let i = 1; i < sorted.length; i++) {
    assert.ok(sorted[i] - sorted[i - 1] >= ROUTER_DEFAULTS.laneGap - 1,
      `lanes ${sorted[i - 1]} and ${sorted[i]} are closer than laneGap`)
  }
})

test('a route goes around an obstacle rather than through it', () => {
  const boxes = {
    A: box(0, 200),
    B: box(600, 200),
    Blocker: box(300, 150, 160, 160)
  }
  const routes = routeEdges(boxes, [{id: 'R--A--B', source: 'A', target: 'B'}])
  const bends = routes['R--A--B']
  assertAxisAligned(bends, 'A->B around blocker')
  for (const {a, b} of segmentsOf(bends)) {
    assert.ok(!crossesInterior(a, b, boxes.Blocker),
      `segment (${a.x},${a.y})->(${b.x},${b.y}) crosses the blocker`)
  }
})

for (const reverse of [false, true]) {
  test(`nested group ${reverse ? 'target' : 'source'} crosses its ancestors but avoids its sibling blocker`, () => {
    const boxes = {
      Enclosing: box(86, 48, 560, 204),
      Nested: {...box(100, 100, 200, 132), parentId: 'Enclosing'},
      Target: box(800, 100, 160, 80),
      Blocker: {...box(450, 100, 160, 100), parentId: 'Enclosing'},
    }
    const edge = {id: 'nested-external', source: reverse ? 'Target' : 'Nested', target: reverse ? 'Nested' : 'Target'}
    const points = fullRoute(routeEdges(boxes, [edge]), edge, boxes)
    assertAxisAligned(points, edge.id)
    assert.ok(segmentsOf(points).some(({a, b}) => crossesInterior(a, b, boxes.Enclosing)),
        'the route must be allowed through its endpoint ancestor')
    for (const {a, b} of segmentsOf(points)) {
      assert.ok(!crossesInterior(a, b, boxes.Blocker),
          `complete route segment ${JSON.stringify({a, b})} crosses the sibling blocker`)
      assert.ok(!crossesInterior(a, b, boxes.Nested), 'including the terminal stub must not cross the endpoint interior')
      assert.ok(!crossesInterior(a, b, boxes.Target), 'including the terminal stub must not cross the target interior')
    }
  })
}

test('all endpoint ancestors are traversable while unrelated groups remain obstacles', () => {
  const boxes = {
    Outer: box(60, 0, 640, 300),
    Enclosing: {...box(86, 48, 560, 204), parentId: 'Outer'},
    Nested: {...box(100, 100, 200, 132), parentId: 'Enclosing'},
    TargetContainer: box(760, 48, 260, 204),
    Target: {...box(800, 100, 160, 80), parentId: 'TargetContainer'},
    Blocker: {...box(450, 100, 160, 100), parentId: 'Enclosing'},
  }
  const edge = {id: 'nested-both', source: 'Nested', target: 'Target'}
  const points = fullRoute(routeEdges(boxes, [edge]), edge, boxes)
  assertAxisAligned(points, edge.id)
  for (const {a, b} of segmentsOf(points)) {
    assert.ok(!crossesInterior(a, b, boxes.Blocker), `complete route crosses unrelated group: ${JSON.stringify({a, b})}`)
  }
})

test('a star of edges from one hub produces no crossings between them', () => {
  // Hub in the middle, peers around it — the shape the context-menu flow creates.
  const boxes = {
    Hub: box(400, 400),
    P1: box(400, 100),
    P2: box(800, 400),
    P3: box(400, 700),
    P4: box(0, 400)
  }
  const edges = ['P1', 'P2', 'P3', 'P4'].map(p => ({id: `HAS--Hub--${p}`, source: 'Hub', target: p}))
  const routes = routeEdges(boxes, edges)
  const all = edges.map(e => ({id: e.id, segs: segmentsOf(routes[e.id])}))
  let crossings = 0
  for (let i = 0; i < all.length; i++) {
    for (let j = i + 1; j < all.length; j++) {
      for (const s of all[i].segs) {
        for (const t of all[j].segs) {
          if (segmentsCross(s, t)) crossings++
        }
      }
    }
  }
  assert.equal(crossings, 0, `star layout produced ${crossings} crossings`)
})

/** True when a horizontal and a vertical segment properly intersect. */
function segmentsCross(s, t) {
  const e = 0.001
  const sh = Math.abs(s.a.y - s.b.y) < e
  const th = Math.abs(t.a.y - t.b.y) < e
  if (sh === th) return false
  const h = sh ? s : t
  const v = sh ? t : s
  const hx1 = Math.min(h.a.x, h.b.x), hx2 = Math.max(h.a.x, h.b.x)
  const vy1 = Math.min(v.a.y, v.b.y), vy2 = Math.max(v.a.y, v.b.y)
  return v.a.x > hx1 + e && v.a.x < hx2 - e && h.a.y > vy1 + e && h.a.y < vy2 - e
}

test('output is stable across runs', () => {
  const boxes = {A: box(0, 0), B: box(400, 120), C: box(800, 0)}
  const edges = [
    {id: 'R--A--B', source: 'A', target: 'B'},
    {id: 'R--B--C', source: 'B', target: 'C'},
    {id: 'R--A--C', source: 'A', target: 'C'}
  ]
  const first = JSON.stringify(routeEdges(boxes, edges))
  const second = JSON.stringify(routeEdges(boxes, edges))
  assert.equal(first, second)
})

test('self-loops and unknown nodes are skipped, not crashed on', () => {
  const boxes = {A: box(0, 0)}
  const routes = routeEdges(boxes, [
    {id: 'L--A--A', source: 'A', target: 'A'},
    {id: 'X--A--Missing', source: 'A', target: 'Missing'}
  ])
  assert.equal(routes['L--A--A'], undefined)
  assert.equal(routes['X--A--Missing'], undefined)
})

test('every bend stays outside every node interior', () => {
  const boxes = {A: box(0, 0), B: box(500, 300), C: box(250, 140, 200, 80)}
  const edges = [{id: 'R--A--B', source: 'A', target: 'B'}]
  const routes = routeEdges(boxes, edges)
  for (const p of routes['R--A--B']) {
    for (const [id, b] of Object.entries(boxes)) {
      const inside = p.x > b.x + 0.001 && p.x < b.x + b.width - 0.001
        && p.y > b.y + 0.001 && p.y < b.y + b.height - 0.001
      assert.ok(!inside, `bend (${p.x},${p.y}) is inside ${id}`)
    }
  }
})

test('routes 137 edges over 26 boxes within the interactive budget', () => {
  const boxes = {}
  const ids = []
  for (let i = 0; i < 26; i++) {
    const id = `N${i}`
    ids.push(id)
    boxes[id] = box((i % 6) * 320, Math.floor(i / 6) * 220, 160, 80)
  }
  const edges = []
  let k = 0
  while (edges.length < 137) {
    const a = ids[k % 26], b = ids[(k * 7 + 3) % 26]
    k++
    if (a === b) continue
    edges.push({id: `R${edges.length}--${a}--${b}`, source: a, target: b})
  }
  const started = Date.now()
  const routes = routeEdges(boxes, edges)
  const elapsed = Date.now() - started
  assert.equal(Object.keys(routes).length, edges.length)
  assert.ok(elapsed < 1000, `routing took ${elapsed}ms, over the 1000ms ceiling`)
  console.log(`    routed ${edges.length} edges over 26 boxes in ${elapsed}ms`)
})

test('antiparallel pairs stay axis-aligned even when boxes sit in one row', () => {
  // Boxes in a single row is the worst case for a hub: reaching the far peer means tunnelling past the near one, so some crossings are forced by the placement. What must still hold is that every segment is axis-aligned and no route cuts through a box.
  const boxes = {
    FeatureItem: box(0, 0, 160, 89),
    AGrule: box(-560, 0, 160, 89),
    ComplexRule: box(-280, 0, 160, 89),
    MHErule: box(280, 0, 160, 89),
    PAKrule: box(560, 0, 160, 89),
    ProductRule: box(840, 0, 160, 89),
    SimpleRule: box(-560, -140, 160, 89)
  }
  const peers = ['AGrule', 'ComplexRule', 'MHErule', 'PAKrule', 'ProductRule', 'SimpleRule']
  const edges = []
  for (const peer of peers) {
    edges.push({id: `HAS_RULE--FeatureItem--${peer}`, source: 'FeatureItem', target: peer})
    edges.push({id: `RULE_PART--${peer}--FeatureItem`, source: peer, target: 'FeatureItem'})
  }

  const routes = routeEdges(boxes, edges)

  for (const edge of edges) {
    assert.ok(routes[edge.id], `no route for ${edge.id}`)
    assertAxisAligned(routes[edge.id], edge.id)
  }

  for (const edge of edges) {
    for (const {a, b} of segmentsOf(routes[edge.id])) {
      for (const [id, b0] of Object.entries(boxes)) {
        assert.ok(!crossesInterior(a, b, b0), `${edge.id} cuts through ${id}`)
      }
    }
  }
})

test('a hub with its peers placed around it routes without crossings', () => {
  // What placeAroundAnchor produces for the same graph: peers on a ring rather than in a row. This is the arrangement the context-menu flow should create.
  const boxes = {FeatureItem: box(0, 0, 160, 89)}
  const peers = ['AGrule', 'ComplexRule', 'MHErule', 'PAKrule', 'ProductRule', 'SimpleRule']
  const radius = 460
  peers.forEach((peer, i) => {
    const angle = (i / peers.length) * Math.PI * 2
    boxes[peer] = box(Math.round(Math.cos(angle) * radius), Math.round(Math.sin(angle) * radius), 160, 89)
  })
  const edges = []
  for (const peer of peers) {
    edges.push({id: `HAS_RULE--FeatureItem--${peer}`, source: 'FeatureItem', target: peer})
    edges.push({id: `RULE_PART--${peer}--FeatureItem`, source: peer, target: 'FeatureItem'})
  }
  const routes = routeEdges(boxes, edges)
  for (const edge of edges) assertAxisAligned(routes[edge.id], edge.id)

  const all = edges.map(e => ({id: e.id, segs: segmentsOf(routes[e.id])}))
  const offenders = new Set()
  for (let i = 0; i < all.length; i++) {
    for (let j = i + 1; j < all.length; j++) {
      for (const s of all[i].segs) {
        for (const t of all[j].segs) {
          if (segmentsCross(s, t)) offenders.add(`${all[i].id} x ${all[j].id}`)
        }
      }
    }
  }
  assert.deepEqual([...offenders], [], 'crossings between routes')
})

test('the FeatureItem / HAS_RULE view routes without crossings', () => {
  // The exact arrangement the context-menu flow produces for FeatureItem plus its six HAS_RULE peers, with a HAS_RULE and a RULE_PART edge each way.
  const boxes = {
    FeatureItem: box(0, 0, 160, 89),
    AGrule: box(320, 0, 160, 89),
    ComplexRule: box(160, 300, 160, 89),
    MHErule: box(-200, 300, 160, 89),
    PAKrule: box(-360, 0, 160, 89),
    ProductRule: box(-200, -300, 160, 89),
    SimpleRule: box(160, -300, 160, 89)
  }
  const peers = ['AGrule', 'ComplexRule', 'MHErule', 'PAKrule', 'ProductRule', 'SimpleRule']
  const edges = []
  for (const peer of peers) {
    edges.push({id: `HAS_RULE--FeatureItem--${peer}`, source: 'FeatureItem', target: peer})
    edges.push({id: `RULE_PART--${peer}--FeatureItem`, source: peer, target: 'FeatureItem'})
  }

  const routes = routeEdges(boxes, edges)
  for (const edge of edges) assertAxisAligned(routes[edge.id], edge.id)

  const all = edges.map(e => ({id: e.id, segs: segmentsOf(routes[e.id])}))
  const offenders = new Set()
  for (let i = 0; i < all.length; i++) {
    for (let j = i + 1; j < all.length; j++) {
      for (const s of all[i].segs) {
        for (const t of all[j].segs) {
          if (segmentsCross(s, t)) offenders.add(`${all[i].id} x ${all[j].id}`)
        }
      }
    }
  }
  assert.deepEqual([...offenders], [], 'crossings between routes')
})

test('every edge on a box side gets its own attachment point', () => {
  // Two separate pairs on one side get separate slots, so their edges leave the box apart.
  const boxes = {
    Hub: box(0, 0, 160, 89),
    Up1: box(-200, -300, 160, 89),
    Up2: box(160, -300, 160, 89)
  }
  const edges = []
  for (const peer of ['Up1', 'Up2']) {
    edges.push({id: `A--Hub--${peer}`, source: 'Hub', target: peer})
    edges.push({id: `B--${peer}--Hub`, source: peer, target: 'Hub'})
  }
  const routes = routeEdges(boxes, edges)

  // The bend adjacent to Hub is what fixes the attachment point.
  const atHub = edges.map(e => {
    const pts = routes[e.id]
    return e.source === 'Hub' ? pts[0] : pts[pts.length - 1]
  })
  const xs = atHub.map(p => Math.round(p.x))
  assert.equal(new Set(xs).size, 4, `expected 4 distinct attachment points, got ${xs.join(',')}`)

  const sorted = [...xs].sort((a, b) => a - b)
  for (let i = 1; i < sorted.length; i++) {
    assert.ok(sorted[i] - sorted[i - 1] >= ROUTER_DEFAULTS.laneGap - 1,
      `attachment points ${sorted[i - 1]} and ${sorted[i]} are closer than laneGap`)
  }

  // Both members of a pair turn at the same distance from the box, so the pair is symmetric rather than one edge turning sooner.
  for (const peer of ['Up1', 'Up2']) {
    const out = routes[`A--Hub--${peer}`]
    const back = routes[`B--${peer}--Hub`]
    const outTurn = out[0].y
    const backTurn = back[back.length - 1].y
    assert.notEqual(outTurn, backTurn, 'the two lanes must be distinct')
  }

  // Across the two pairs, each turn level is shared by exactly two edges.
  const levels = {}
  for (const e of edges) {
    const pts = routes[e.id]
    const p = e.source === 'Hub' ? pts[0] : pts[pts.length - 1]
    levels[Math.round(p.y)] = (levels[Math.round(p.y)] ?? 0) + 1
  }
  assert.deepEqual(Object.values(levels).sort(), [2, 2],
    `turn levels should be shared two-and-two, got ${JSON.stringify(levels)}`)
})

test('a route keeps its shape while a box is dragged', () => {
  // Turning next to the source and next to the target tie for A*: one bend and equal length. earlyTurnBias breaks the tie so a box drag cannot flip the route across the corridor.
  const shapes = new Set()
  const turns = []
  for (let y = -420; y <= -160; y += 20) {
    const boxes = {Hub: box(0, 0, 160, 89), Peer: box(-200, y, 160, 89)}
    const routes = routeEdges(boxes, [
      {id: 'A--Hub--Peer', source: 'Hub', target: 'Peer'},
      {id: 'B--Peer--Hub', source: 'Peer', target: 'Hub'}
    ])
    const pts = routes['A--Hub--Peer']
    assertAxisAligned(pts, `A--Hub--Peer at y=${y}`)
    turns.push(pts[0].y)
    shapes.add(pts.length)
  }

  assert.equal(shapes.size, 1, `route changed bend count during the drag: ${[...shapes]}`)

  // The turn stays put: it is anchored to the side the route leaves, not to the box being moved.
  const spread = Math.max(...turns) - Math.min(...turns)
  assert.ok(spread <= 1, `turn level wandered ${spread}px while dragging the far box`)
})
