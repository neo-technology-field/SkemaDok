import { test } from 'node:test'
import assert from 'node:assert/strict'
import { chooseLabelSegment, labelAnchor, BADGE_MARGIN } from '../src/composables/useEdgeLabel.js'

const p = (x, y) => ({ x, y })
const size = seg => Math.abs(seg.b.x - seg.a.x) + Math.abs(seg.b.y - seg.a.y)

test('badge goes on the flow-aligned segment holding the route middle', () => {
  // Horizontal flow: stub out, channel across, then two collinear legs in.
  const points = [p(0, 50), p(40, 50), p(40, 200), p(300, 200), p(340, 200)]
  const seg = chooseLabelSegment(points, 60, false)
  // The run at y=200 holds the midpoint, and its two collinear legs count as
  // the single run they visually are.
  assert.deepEqual(seg, { a: p(40, 200), b: p(340, 200) })
})

test('collinear legs count as one run when sizing the badge', () => {
  // A straight route carries synthesised bends only to encode its attachment
  // points. Measured separately those thirds are far too short for the badge.
  const points = [p(100, 0), p(100, 49), p(100, 98), p(100, 147)]
  const seg = chooseLabelSegment(points, 87, false)
  assert.deepEqual(seg, { a: p(100, 0), b: p(100, 147) })
})

test('a badge too long for any flow-aligned run moves to a segment that fits', () => {
  // Top-down flow with only a 60px gap between the boxes, as a tree layout
  // produces, and a badge that needs 87px.
  const points = [p(100, 0), p(100, 30), p(400, 30), p(400, 60)]
  const seg = chooseLabelSegment(points, 87, false)
  assert.ok(size(seg) >= 87 + 2 * BADGE_MARGIN,
    `chose a ${size(seg)}px segment for an ${87}px badge`)
  // That is the horizontal leg, where the label also reads upright.
  assert.equal(seg.a.y, seg.b.y)
})

test('a badge that fits nowhere still lands on a flow-aligned run', () => {
  const points = [p(0, 0), p(0, 30), p(20, 30), p(20, 60)]
  const seg = chooseLabelSegment(points, 200, false)
  assert.ok(seg, 'must still return a segment')
  assert.equal(seg.a.x, seg.b.x, 'falls back to a vertical run under vertical flow')
})

test('a lone badge is centred on its segment', () => {
  const seg = { a: p(0, 100), b: p(200, 100) }
  assert.deepEqual(labelAnchor(seg, 0, 1, 60), { x: 100, y: 100 })
})

test('sibling badges are spread symmetrically about the centre', () => {
  const seg = { a: p(0, 100), b: p(400, 100) }
  const a = labelAnchor(seg, 0, 2, 60)
  const b = labelAnchor(seg, 1, 2, 60)
  assert.equal((a.x + b.x) / 2, 200, 'the pair stays centred on the segment')
  assert.ok(Math.abs(b.x - a.x) >= 60, 'and the two are at least a badge apart')
})

test('an edge and its reverse partner do not resolve to the same point', () => {
  const forward = { a: p(0, 100), b: p(400, 100) }
  const reverse = { a: p(400, 100), b: p(0, 100) }
  const a = labelAnchor(forward, 0, 2, 60)
  const b = labelAnchor(reverse, 1, 2, 60)
  assert.notEqual(Math.round(a.x), Math.round(b.x))
})

test('the spread never pushes a badge off its own segment', () => {
  const seg = { a: p(0, 100), b: p(90, 100) }
  for (const i of [0, 1, 2]) {
    const at = labelAnchor(seg, i, 3, 60)
    assert.ok(at.x - 30 >= -0.001 && at.x + 30 <= 90.001,
      `badge at ${at.x} overhangs the 90px segment`)
  }
})

test('self-loops keep their own middle segment', () => {
  const points = [p(0, 0), p(0, -20), p(60, -20), p(60, 80), p(0, 80)]
  const seg = chooseLabelSegment(points, 60, true)
  assert.deepEqual(seg, { a: p(60, -20), b: p(60, 80) })
})
