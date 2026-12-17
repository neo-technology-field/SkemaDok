/**
 * Connection-point assignment for canvas edges.
 *
 * An edge attaches to the box side that faces its other endpoint. Edges on one side sort by the
 * other endpoint position along that side axis. They then spread evenly along the side. Sorting
 * first stops them from crossing. The spread gives each edge its own point.
 *
 * This is the fallback path. For a routed edge, `PolylineEdge` projects the adjacent waypoint onto
 * the border instead, which gives the route port position. This spread serves hand-placed nodes and
 * position-only layouts.
 *
 * A self-loop has no other node for side selection. It keeps the fixed right-side attachment.
 */

/** Which side of a box (cx, cy, w, h) a ray toward (px, py) exits through. */
export function pickSide(cx, cy, w, h, px, py) {
  const dx = px - cx
  const dy = py - cy
  if (Math.abs(dx) < 0.01 && Math.abs(dy) < 0.01) return 'right'
  const absDx = Math.abs(dx)
  const absDy = Math.abs(dy)
  // A zero (or near-zero) delta on one axis means the ray never reaches that axis's border travelling in a straight line — its t must be Infinity, not 0, otherwise it wrongly "wins" as the smaller value below.
  const tx = absDx > 0.01 ? (w / 2) / absDx : Infinity
  const ty = absDy > 0.01 ? (h / 2) / absDy : Infinity
  return tx <= ty
    ? (dx >= 0 ? 'right' : 'left')
    : (dy >= 0 ? 'bottom' : 'top')
}

/**
 * Resolves a `{side, frac}` anchor to an absolute `{x, y}` on a box border.
 *
 * `frac` runs from 0 to 1 along the side: left to right on top and bottom, top to bottom on left and
 * right. The method also accepts a `{side, point}` anchor. `point` 1, 2 or 3 maps to 25%, 50% or
 * 75%. This keeps anchors in saved views valid.
 */
export function resolveAnchor(geom, anchor) {
  const {cx, cy, w, h} = geom
  const halfW = w / 2, halfH = h / 2
  const frac = anchor.frac ?? (anchor.point != null ? anchor.point / 4 : 0.5)
  switch (anchor.side) {
    case 'top':
      return {x: cx - halfW + w * frac, y: cy - halfH}
    case 'bottom':
      return {x: cx - halfW + w * frac, y: cy + halfH}
    case 'left':
      return {x: cx - halfW, y: cy - halfH + h * frac}
    case 'right':
      return {x: cx + halfW, y: cy - halfH + h * frac}
    default:
      return {x: cx, y: cy}
  }
}

function clamp(value, min, max) {
  return Math.min(Math.max(value, min), max)
}

// Inset so a projected endpoint never lands exactly on a corner, where the arrowhead would read as pointing at the adjacent side.
const CORNER_INSET = 4

/**
 * Lands a point on a box border, perpendicular to the side it faces.
 *
 * This makes a routed edge meet a node flush. An ELK port sits on the first or last axis-parallel
 * segment of the route. Projecting the adjacent bend onto the facing border gives that port
 * position, so the port coordinate needs no separate storage.
 */
export function projectOntoBorder(geom, point) {
  const {cx, cy, w, h} = geom
  const halfW = w / 2, halfH = h / 2
  const insetY = [cy - halfH + CORNER_INSET, cy + halfH - CORNER_INSET]
  const insetX = [cx - halfW + CORNER_INSET, cx + halfW - CORNER_INSET]
  switch (pickSide(cx, cy, w, h, point.x, point.y)) {
    case 'left':
      return {x: cx - halfW, y: clamp(point.y, insetY[0], insetY[1])}
    case 'right':
      return {x: cx + halfW, y: clamp(point.y, insetY[0], insetY[1])}
    case 'top':
      return {x: clamp(point.x, insetX[0], insetX[1]), y: cy - halfH}
    default:
      return {x: clamp(point.x, insetX[0], insetX[1]), y: cy + halfH}
  }
}

function axisPos(geom, side) {
  return (side === 'top' || side === 'bottom') ? geom.cx : geom.cy
}

function sideLength(geom, side) {
  return (side === 'top' || side === 'bottom') ? geom.w : geom.h
}

// Fixed self-loop placement: PolylineEdge.loopWaypointsForSide attaches the loop a quarter of the box width in from the right edge, i.e. frac 0.75.
const SELF_LOOP_SIDES = ['top', 'bottom']
const SELF_LOOP_FRAC = 0.75
const SELF_LOOP_BAND = {lo: 0.62, hi: 0.88}

// Inset from the corners so an anchor never lands exactly on one.
const BAND_NOMINAL = {lo: 0.04, hi: 0.96}
// Used only when the nominal band cannot keep anchors MIN_SEP_PX apart.
const BAND_WIDEST = {lo: 0.02, hi: 0.98}
const MIN_SEP_PX = 14

/**
 * The usable band on one side, as a nominal and a widest variant.
 *
 * A side carrying a self-loop reservation gives up everything from the
 * reservation upwards, so its edges are spread across the lower part only.
 */
function availableBand(hasSelfLoop) {
  const hi = hasSelfLoop ? SELF_LOOP_BAND.lo - 0.04 : null
  return hasSelfLoop
    ? {nominal: {lo: BAND_NOMINAL.lo, hi}, widest: {lo: BAND_WIDEST.lo, hi}}
    : {nominal: BAND_NOMINAL, widest: BAND_WIDEST}
}

/**
 * Picks the nominal band and falls back to the widest band when the nominal one cannot keep
 * anchors `MIN_SEP_PX` apart.
 *
 * Beyond the widest band, spacing degrades. Crowding does not collapse two edges onto one point. On
 * a hand-placed node, the crowding shows that the node has more edges than the side can show.
 */
function fitBand(bands, count, sideLen) {
  const spacing = band => (band.hi - band.lo) * sideLen / (count + 1)
  return spacing(bands.nominal) >= MIN_SEP_PX ? bands.nominal : bands.widest
}

/**
 * Computes source/target anchors for every edge.
 *
 * @param nodeGeom Map<nodeId, {cx, cy, w, h}>
 * @param edges Array<{ id, source, target, isSelfLoop }>
 * @returns Map<edgeId, { sourceAnchor: {side, frac}, targetAnchor: {side, frac} }>
 */
export function computeAnchors(nodeGeom, edges) {
  const selfLoopSides = new Set() // `${nodeId}|${side}`
  const result = new Map()

  for (const e of edges) {
    if (!e.isSelfLoop) continue
    for (const side of SELF_LOOP_SIDES) {
      selfLoopSides.add(`${e.source}|${side}`)
    }
    result.set(e.id, {
      sourceAnchor: {side: SELF_LOOP_SIDES[0], frac: SELF_LOOP_FRAC},
      targetAnchor: {side: SELF_LOOP_SIDES[1], frac: SELF_LOOP_FRAC}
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
    bySide.get(sourceKey).push({edgeId: e.id, end: 'source', otherPos: axisPos(t, sourceSide)})
    bySide.get(targetKey).push({edgeId: e.id, end: 'target', otherPos: axisPos(s, targetSide)})
  }

  for (const [key, list] of bySide) {
    const separator = key.lastIndexOf('|')
    const nodeId = key.slice(0, separator)
    const side = key.slice(separator + 1)
    const geom = nodeGeom.get(nodeId)
    if (!geom) continue

    const band = fitBand(availableBand(selfLoopSides.has(key)), list.length, sideLength(geom, side))
    list.sort((a, b) => a.otherPos - b.otherPos)

    list.forEach((attachment, i) => {
      const frac = band.lo + (band.hi - band.lo) * (i + 1) / (list.length + 1)
      const anchorKey = attachment.end === 'source' ? 'sourceAnchor' : 'targetAnchor'
      const existing = result.get(attachment.edgeId) ?? {}
      existing[anchorKey] = {side, frac}
      result.set(attachment.edgeId, existing)
    })
  }

  return result
}
