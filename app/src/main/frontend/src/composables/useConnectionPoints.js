/**
 * Discrete connection-point assignment for canvas edges.
 *
 * Each label/group box exposes exactly 3 fixed points per side, at
 * 25/50/75% along that side. An edge attaches to whichever side of a box
 * is nearest the other endpoint, then edges sharing a side are sorted by
 * the other endpoint's position projected onto that side's axis and
 * bundled into the 3 points in that order. Bundling in sorted order is
 * what prevents edges sharing a side from crossing each other, regardless
 * of how many land there — a 4th or 5th edge shares a point rather than
 * getting one of its own.
 *
 * Self-loops have no "other node" to pick a side against. They keep the
 * fixed right-side placement PolylineEdge has always used (a loop exits
 * through the top border and re-enters through the bottom, both near the
 * box's right edge — see loopWaypointsForSide('right', ...)) — so every
 * self-loop reserves the 75%-point on both the top and bottom sides.
 * Multiple self-loops on the same node share that reservation; stacking
 * them apart visually is handled separately (selfLoopIndex spacing).
 */

/** Which side of a box (cx, cy, w, h) a ray toward (px, py) exits through. */
export function pickSide(cx, cy, w, h, px, py) {
  const dx = px - cx
  const dy = py - cy
  if (Math.abs(dx) < 0.01 && Math.abs(dy) < 0.01) return 'right'
  const absDx = Math.abs(dx)
  const absDy = Math.abs(dy)
  // A zero (or near-zero) delta on one axis means the ray never reaches that
  // axis's border travelling in a straight line — its t must be Infinity, not
  // 0, otherwise it wrongly "wins" as the smaller value below.
  const tx = absDx > 0.01 ? (w / 2) / absDx : Infinity
  const ty = absDy > 0.01 ? (h / 2) / absDy : Infinity
  return tx <= ty
    ? (dx >= 0 ? 'right' : 'left')
    : (dy >= 0 ? 'bottom' : 'top')
}

/** Resolves a {side, point} anchor (point = 1|2|3) to an absolute {x, y} on a box's border. */
export function resolveAnchor(geom, anchor) {
  const { cx, cy, w, h } = geom
  const halfW = w / 2, halfH = h / 2
  const frac = anchor.point / 4 // 1 -> 0.25, 2 -> 0.5, 3 -> 0.75
  switch (anchor.side) {
    case 'top':    return { x: cx - halfW + w * frac, y: cy - halfH }
    case 'bottom': return { x: cx - halfW + w * frac, y: cy + halfH }
    case 'left':   return { x: cx - halfW, y: cy - halfH + h * frac }
    case 'right':  return { x: cx + halfW, y: cy - halfH + h * frac }
    default:       return { x: cx, y: cy }
  }
}

function axisPos(geom, side) {
  return (side === 'top' || side === 'bottom') ? geom.cx : geom.cy
}

// Fixed self-loop placement: one point reserved on each of these two sides.
const SELF_LOOP_SIDES = ['top', 'bottom']
const SELF_LOOP_POINT = 3

/**
 * Distributes a sorted-by-position list of attachments across the given
 * available points on one side, preserving order so edges never cross.
 *
 * With all 3 points free, the exact rules apply: 1 edge -> middle point,
 * 2 edges -> outer pair, 3 edges -> all three. Beyond 3 (or when a
 * self-loop has already reserved a point, leaving fewer than 3 available)
 * the list is bucketed into contiguous, roughly equal groups in sorted
 * order — the only requirement left at that point is that order-preserving
 * bundling minimises crossings, not that point counts stay balanced.
 */
function distribute(list, points) {
  const n = list.length
  const k = points.length
  if (n === 0) return []
  if (k === 3 && n <= 3) {
    const slots = n === 1 ? [points[1]] : n === 2 ? [points[0], points[2]] : points
    return list.map((attachment, i) => ({ attachment, point: slots[i] }))
  }
  return list.map((attachment, i) => ({
    attachment,
    point: points[Math.min(k - 1, Math.floor(i * k / n))]
  }))
}

/**
 * Computes source/target anchors for every edge.
 *
 * @param nodeGeom Map<nodeId, {cx, cy, w, h}>
 * @param edges Array<{ id, source, target, isSelfLoop }>
 * @returns Map<edgeId, { sourceAnchor: {side, point}, targetAnchor: {side, point} }>
 */
export function computeAnchors(nodeGeom, edges) {
  const reservedPerSide = new Map() // `${nodeId}|${side}` -> Set<point>
  function reserve(nodeId, side, point) {
    const key = `${nodeId}|${side}`
    if (!reservedPerSide.has(key)) reservedPerSide.set(key, new Set())
    reservedPerSide.get(key).add(point)
  }

  const result = new Map()

  for (const e of edges) {
    if (!e.isSelfLoop) continue
    reserve(e.source, SELF_LOOP_SIDES[0], SELF_LOOP_POINT)
    reserve(e.source, SELF_LOOP_SIDES[1], SELF_LOOP_POINT)
    result.set(e.id, {
      sourceAnchor: { side: SELF_LOOP_SIDES[0], point: SELF_LOOP_POINT },
      targetAnchor: { side: SELF_LOOP_SIDES[1], point: SELF_LOOP_POINT }
    })
  }

  const bySide = new Map() // `${nodeId}|${side}` -> Array<{ edgeId, end, otherPos }>
  for (const e of edges) {
    if (e.isSelfLoop) continue
    const s = nodeGeom.get(e.source)
    const t = nodeGeom.get(e.target)
    if (!s || !t) continue
    const sourceSide = pickSide(s.cx, s.cy, s.w, s.h, t.cx, t.cy)
    const targetSide = pickSide(t.cx, t.cy, t.w, t.h, s.cx, s.cy)
    const sourceKey = `${e.source}|${sourceSide}`
    const targetKey = `${e.target}|${targetSide}`
    if (!bySide.has(sourceKey)) bySide.set(sourceKey, [])
    if (!bySide.has(targetKey)) bySide.set(targetKey, [])
    bySide.get(sourceKey).push({ edgeId: e.id, end: 'source', otherPos: axisPos(t, sourceSide) })
    bySide.get(targetKey).push({ edgeId: e.id, end: 'target', otherPos: axisPos(s, targetSide) })
  }

  for (const [key, list] of bySide) {
    const [nodeId, side] = key.split('|')
    const reserved = reservedPerSide.get(key) ?? new Set()
    const available = [1, 2, 3].filter(p => !reserved.has(p))
    const points = available.length > 0 ? available : [1, 2, 3]
    list.sort((a, b) => a.otherPos - b.otherPos)
    for (const { attachment, point } of distribute(list, points)) {
      const anchorKey = attachment.end === 'source' ? 'sourceAnchor' : 'targetAnchor'
      const existing = result.get(attachment.edgeId) ?? {}
      existing[anchorKey] = { side, point }
      result.set(attachment.edgeId, existing)
    }
  }

  return result
}
