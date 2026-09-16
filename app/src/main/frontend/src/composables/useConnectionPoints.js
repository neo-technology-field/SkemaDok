/**
 * Connection-point assignment for canvas edges.
 *
 * An edge attaches to whichever side of a box faces its other endpoint. Edges
 * sharing a side are sorted by the other endpoint's position projected onto
 * that side's axis and then spread evenly along the side. Sorting before
 * spreading is what keeps edges on a shared side from crossing each other; the
 * even spread is what gives every edge its own attachment point rather than
 * quantising them onto a fixed number of slots.
 *
 * This is the fallback path. When ELK's layered algorithm has routed an edge,
 * PolylineEdge derives the endpoint by projecting the adjacent waypoint onto
 * the border instead, which reproduces ELK's own port position exactly. The
 * spread here governs hand-placed nodes and the position-only layout
 * algorithms.
 *
 * Self-loops have no "other node" to pick a side against. They keep the fixed
 * placement PolylineEdge has always drawn — a loop exits through the top border
 * and re-enters through the bottom, both a quarter of the box width in from the
 * right edge. Each self-loop therefore reserves a band around that position on
 * both the top and bottom sides, and other edges are spread below it. Multiple
 * self-loops share the one reservation; stacking them apart is handled
 * separately by selfLoopIndex.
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

/**
 * Resolves a {side, frac} anchor to an absolute {x, y} on a box's border.
 *
 * `frac` runs 0..1 along the side, left-to-right on top/bottom and
 * top-to-bottom on left/right. The `point` form (1|2|3 for 25/50/75%) is still
 * accepted so an anchor produced by an older build resolves rather than
 * collapsing to the box centre.
 */
export function resolveAnchor(geom, anchor) {
  const { cx, cy, w, h } = geom
  const halfW = w / 2, halfH = h / 2
  const frac = anchor.frac ?? (anchor.point != null ? anchor.point / 4 : 0.5)
  switch (anchor.side) {
    case 'top':    return { x: cx - halfW + w * frac, y: cy - halfH }
    case 'bottom': return { x: cx - halfW + w * frac, y: cy + halfH }
    case 'left':   return { x: cx - halfW, y: cy - halfH + h * frac }
    case 'right':  return { x: cx + halfW, y: cy - halfH + h * frac }
    default:       return { x: cx, y: cy }
  }
}

function clamp(value, min, max) {
  return Math.min(Math.max(value, min), max)
}

// Inset so a projected endpoint never lands exactly on a corner, where the
// arrowhead would read as pointing at the adjacent side.
const CORNER_INSET = 4

/**
 * Lands a point on the border of a box, perpendicular to the side it faces.
 *
 * This is what makes a routed edge meet a node flush: ELK's port sits on the
 * axis-parallel first (or last) segment of the route, so projecting the
 * adjacent bend point onto the facing border reproduces that port position
 * exactly — without the port coordinate ever having to be returned or stored.
 */
export function projectOntoBorder(geom, point) {
  const { cx, cy, w, h } = geom
  const halfW = w / 2, halfH = h / 2
  const insetY = [cy - halfH + CORNER_INSET, cy + halfH - CORNER_INSET]
  const insetX = [cx - halfW + CORNER_INSET, cx + halfW - CORNER_INSET]
  switch (pickSide(cx, cy, w, h, point.x, point.y)) {
    case 'left':  return { x: cx - halfW, y: clamp(point.y, insetY[0], insetY[1]) }
    case 'right': return { x: cx + halfW, y: clamp(point.y, insetY[0], insetY[1]) }
    case 'top':   return { x: clamp(point.x, insetX[0], insetX[1]), y: cy - halfH }
    default:      return { x: clamp(point.x, insetX[0], insetX[1]), y: cy + halfH }
  }
}

function axisPos(geom, side) {
  return (side === 'top' || side === 'bottom') ? geom.cx : geom.cy
}

function sideLength(geom, side) {
  return (side === 'top' || side === 'bottom') ? geom.w : geom.h
}

// Fixed self-loop placement: PolylineEdge.loopWaypointsForSide attaches the
// loop a quarter of the box width in from the right edge, i.e. frac 0.75.
const SELF_LOOP_SIDES = ['top', 'bottom']
const SELF_LOOP_FRAC  = 0.75
const SELF_LOOP_BAND  = { lo: 0.62, hi: 0.88 }

// Inset from the corners so an anchor never lands exactly on one.
const BAND_NOMINAL = { lo: 0.04, hi: 0.96 }
// Used only when the nominal band cannot keep anchors MIN_SEP_PX apart.
const BAND_WIDEST  = { lo: 0.02, hi: 0.98 }
const MIN_SEP_PX   = 14

/**
 * The usable band on one side, as a nominal and a widest variant.
 *
 * A side carrying a self-loop reservation gives up everything from the
 * reservation upwards, so its edges are spread across the lower part only.
 */
function availableBand(hasSelfLoop) {
  const hi = hasSelfLoop ? SELF_LOOP_BAND.lo - 0.04 : null
  return hasSelfLoop
    ? { nominal: { lo: BAND_NOMINAL.lo, hi }, widest: { lo: BAND_WIDEST.lo, hi } }
    : { nominal: BAND_NOMINAL, widest: BAND_WIDEST }
}

/**
 * Picks the nominal band, falling back to the widest one when the nominal
 * cannot keep anchors MIN_SEP_PX apart.
 *
 * Beyond the widest band the spacing simply degrades. Crowding is not hidden by
 * collapsing two edges onto one point: on a hand-placed node it is a legitimate
 * signal that the node carries more edges than its side can show.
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
      sourceAnchor: { side: SELF_LOOP_SIDES[0], frac: SELF_LOOP_FRAC },
      targetAnchor: { side: SELF_LOOP_SIDES[1], frac: SELF_LOOP_FRAC }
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
    const separator = key.lastIndexOf('|')
    const nodeId = key.slice(0, separator)
    const side   = key.slice(separator + 1)
    const geom   = nodeGeom.get(nodeId)
    if (!geom) continue

    const band = fitBand(availableBand(selfLoopSides.has(key)), list.length, sideLength(geom, side))
    list.sort((a, b) => a.otherPos - b.otherPos)

    list.forEach((attachment, i) => {
      const frac = band.lo + (band.hi - band.lo) * (i + 1) / (list.length + 1)
      const anchorKey = attachment.end === 'source' ? 'sourceAnchor' : 'targetAnchor'
      const existing = result.get(attachment.edgeId) ?? {}
      existing[anchorKey] = { side, frac }
      result.set(attachment.edgeId, existing)
    })
  }

  return result
}
