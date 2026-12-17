/**
 * Orthogonal edge router.
 *
 * Takes the current node positions from any source and produces right-angle routes around the boxes.
 * Routing is independent of placement, so a hand-arranged diagram uses the same rules as an
 * auto-laid-out one.
 *
 * Ports are allocated per box side before the A* search on an orthogonal visibility grid. Each
 * endpoint pair shares one route. Sideways offsets separate its parallel and reverse edges. A reuse
 * penalty steers unrelated pairs into neighbouring corridors. There is no segment nudge pass.
 *
 * `PolylineEdge` owns self-loop geometry.
 */

export const ROUTER_DEFAULTS = {
  /** Obstacle inflation. Routes keep at least this far from a box. */
  clearance: 18,
  /**
   * Separation between two routes sharing a corridor, and the pitch at which
   * attachment points are handed out along a box side. Kept above the 18 px
   * height of a relationship badge so two badges on neighbouring runs do not
   * overlap.
   */
  laneGap: 20,
  /** Cost of a corner, in pixels-equivalent. Higher means straighter, longer routes. */
  bendCost: 60,
  /**
   * Cost of reusing a grid segment that another route uses.
   */
  reuseCost: 120,
  /** How far an attachment point stays clear of a corner. */
  borderInset: 10,
  /**
   * Extra cost for each pixel by which a route turns late, near the target rather than the source.
   *
   * Without this bias, one-bend routes tie for A*. Both use one bend and the same length. Heap order
   * then picks the corner, and a small box move can flip the route across the corridor with its badge.
   *
   * Lateness uses the source stub axis. A one-bend route puts its corner at one of two bounding-box
   * corners. Another axis makes the options symmetric and keeps the tie. On the source stub axis,
   * turning near the source scores zero and turning near the target scores the whole gap.
   *
   * Turning near the source also gives the expected shape: every route on a side turns at the same
   * stub line.
   */
  earlyTurnBias: 0.08,
  /** Slack added around the content when building the escape corridor. */
  margin: 60,
}

// geometry

function inflate(box, by) {
  return {
    left: box.x - by,
    right: box.x + box.width + by,
    top: box.y - by,
    bottom: box.y + box.height + by,
  }
}

function sortedUnique(values) {
  const out = [...new Set(values.map(v => Math.round(v)))]
  out.sort((a, b) => a - b)
  return out
}

/** Inserts the midpoint of every gap wider than `minGap`. */
function withMidLines(sorted, minGap) {
  const out = []
  for (let i = 0; i < sorted.length; i++) {
    out.push(sorted[i])
    if (i + 1 < sorted.length && sorted[i + 1] - sorted[i] > minGap) {
      out.push(Math.round((sorted[i] + sorted[i + 1]) / 2))
    }
  }
  return out
}

/**
 * Which side of a box faces a point. Mirrors useConnectionPoints.pickSide so a
 * routed edge leaves from the same side an unrouted one would.
 */
function facingSide(box, px, py) {
  const cx = box.x + box.width / 2
  const cy = box.y + box.height / 2
  const dx = px - cx
  const dy = py - cy
  const tx = Math.abs(dx) > 0.01 ? (box.width / 2) / Math.abs(dx) : Infinity
  const ty = Math.abs(dy) > 0.01 ? (box.height / 2) / Math.abs(dy) : Infinity
  if (tx === Infinity && ty === Infinity) return 'right'
  return tx <= ty ? (dx >= 0 ? 'right' : 'left') : (dy >= 0 ? 'bottom' : 'top')
}

/** Is the side's outward direction along the x axis? */
function isHorizontalSide(side) {
  return side === 'left' || side === 'right'
}

// binary heap

class MinHeap {
  constructor() {
    this.keys = []
    this.values = []
  }

  get size() {
    return this.keys.length
  }

  push(key, value) {
    this.keys.push(key)
    this.values.push(value)
    let i = this.keys.length - 1
    while (i > 0) {
      const parent = (i - 1) >> 1
      if (this.keys[parent] <= this.keys[i]) break
      this.swap(parent, i)
      i = parent
    }
  }

  pop() {
    const top = this.values[0]
    const lastKey = this.keys.pop()
    const lastValue = this.values.pop()
    if (this.keys.length > 0) {
      this.keys[0] = lastKey
      this.values[0] = lastValue
      let i = 0
      for (; ;) {
        const l = 2 * i + 1
        const r = l + 1
        let smallest = i
        if (l < this.keys.length && this.keys[l] < this.keys[smallest]) smallest = l
        if (r < this.keys.length && this.keys[r] < this.keys[smallest]) smallest = r
        if (smallest === i) break
        this.swap(smallest, i)
        i = smallest
      }
    }
    return top
  }

  swap(a, b) {
    const k = this.keys[a];
    this.keys[a] = this.keys[b];
    this.keys[b] = k
    const v = this.values[a];
    this.values[a] = this.values[b];
    this.values[b] = v
  }
}

// grid

/**
 * The orthogonal visibility graph.
 *
 * Grid lines sit on each inflated box boundary and centre, on every allocated attachment point,
 * and on one corridor around all content so a route can always escape. A search starts on an
 * attachment point. The other lines keep the grid at O(nodes) lines per axis, not one per edge.
 */
function buildGrid(boxes, obstacles, portLines, options) {
  const xs = [...portLines.xs]
  const ys = [...portLines.ys]
  for (const box of Object.values(boxes)) {
    const inf = inflate(box, options.clearance)
    xs.push(inf.left, box.x + box.width / 2, inf.right)
    ys.push(inf.top, box.y + box.height / 2, inf.bottom)
  }
  if (xs.length === 0) return null

  const minX = Math.min(...xs) - options.margin
  const maxX = Math.max(...xs) + options.margin
  const minY = Math.min(...ys) - options.margin
  const maxY = Math.max(...ys) + options.margin
  xs.push(minX, maxX)
  ys.push(minY, maxY)

  // A line down the middle of every wide gap, so a route has somewhere to run when both box-hugging corridors are taken.
  const gx = withMidLines(sortedUnique(xs), options.clearance * 2)
  const gy = withMidLines(sortedUnique(ys), options.clearance * 2)
  const nx = gx.length
  const ny = gy.length

  const xIndex = new Map(gx.map((v, i) => [v, i]))
  const yIndex = new Map(gy.map((v, i) => [v, i]))

  // Blocked flags are a property of the boxes alone, so they are computed once here and read by every edge's search.
  const blockedH = new Uint8Array(nx * ny) // segment from (ix,iy) to (ix+1,iy)
  const blockedV = new Uint8Array(nx * ny) // segment from (ix,iy) to (ix,iy+1)
  const e = 0.001

  for (const rect of obstacles) {
    for (let iy = 0; iy < ny; iy++) {
      const y = gy[iy]
      if (y <= rect.top + e || y >= rect.bottom - e) continue
      for (let ix = 0; ix < nx - 1; ix++) {
        if (Math.max(gx[ix], rect.left) < Math.min(gx[ix + 1], rect.right) - e) {
          blockedH[iy * nx + ix] = 1
        }
      }
    }
    for (let ix = 0; ix < nx; ix++) {
      const x = gx[ix]
      if (x <= rect.left + e || x >= rect.right - e) continue
      for (let iy = 0; iy < ny - 1; iy++) {
        if (Math.max(gy[iy], rect.top) < Math.min(gy[iy + 1], rect.bottom) - e) {
          blockedV[iy * nx + ix] = 1
        }
      }
    }
  }

  return {gx, gy, nx, ny, xIndex, yIndex, blockedH, blockedV}
}

/**
 * A* search between two grid points.
 *
 * Cost combines path length with three penalties: a corner penalty, a late-turn penalty, and a
 * penalty for a segment that another route uses. The corner penalty stops wandering. The late-turn
 * penalty settles where a route turns. The reuse penalty moves the next edge to the corridor beside
 * an existing one instead of on top of it.
 */
function searchGrid(grid, startIx, startIy, goalIx, goalIy, usage, options, stubAxis) {
  const {gx, gy, nx, ny, blockedH, blockedV} = grid
  const total = nx * ny
  // Direction is part of the state, otherwise the bend penalty cannot be charged: arriving at a point going east differs from arriving going north.
  const DIRS = 4 // 0 east, 1 west, 2 south, 3 north
  const best = new Float64Array(total * DIRS).fill(Infinity)
  const cameFrom = new Int32Array(total * DIRS).fill(-1)
  const heap = new MinHeap()

  const goal = goalIy * nx + goalIx
  const hx = gx[goalIx], hy = gy[goalIy]
  const heuristic = (ix, iy) => Math.abs(gx[ix] - hx) + Math.abs(gy[iy] - hy)

  const startNode = startIy * nx + startIx
  for (let d = 0; d < DIRS; d++) {
    best[startNode * DIRS + d] = 0
    heap.push(heuristic(startIx, startIy), startNode * DIRS + d)
  }

  let found = -1
  while (heap.size > 0) {
    const state = heap.pop()
    const node = (state / DIRS) | 0
    const dir = state % DIRS
    if (node === goal) {
      found = state;
      break
    }

    const ix = node % nx
    const iy = (node / nx) | 0
    const cost = best[state]

    for (let nd = 0; nd < DIRS; nd++) {
      let jx = ix, jy = iy, blocked = false, length = 0
      if (nd === 0) {
        if (ix + 1 >= nx) continue
        blocked = blockedH[iy * nx + ix] === 1
        length = gx[ix + 1] - gx[ix]
        jx = ix + 1
      } else if (nd === 1) {
        if (ix - 1 < 0) continue
        blocked = blockedH[iy * nx + (ix - 1)] === 1
        length = gx[ix] - gx[ix - 1]
        jx = ix - 1
      } else if (nd === 2) {
        if (iy + 1 >= ny) continue
        blocked = blockedV[iy * nx + ix] === 1
        length = gy[iy + 1] - gy[iy]
        jy = iy + 1
      } else {
        if (iy - 1 < 0) continue
        blocked = blockedV[(iy - 1) * nx + ix] === 1
        length = gy[iy] - gy[iy - 1]
        jy = iy - 1
      }
      if (blocked) continue

      // A turn is charged for how late it happens as well as for existing, which is what keeps the choice of where to turn stable (see ROUTER_DEFAULTS.earlyTurnBias).
      let turn = 0
      if (dir !== nd) {
        const lateness = stubAxis === 'y'
          ? Math.abs(gy[iy] - gy[startIy])
          : Math.abs(gx[ix] - gx[startIx])
        turn = options.bendCost + options.earlyTurnBias * lateness
      }
      const shared = usage.get(segmentKey(nd, ix, iy)) ? options.reuseCost : 0
      const next = (jy * nx + jx) * DIRS + nd
      const candidate = cost + length + turn + shared
      if (candidate < best[next]) {
        best[next] = candidate
        cameFrom[next] = state
        heap.push(candidate + heuristic(jx, jy), next)
      }
    }
  }

  if (found < 0) return null

  const path = []
  for (let s = found; s !== -1; s = cameFrom[s]) {
    const node = (s / DIRS) | 0
    path.push({x: gx[node % nx], y: gy[(node / nx) | 0]})
    if (best[s] === 0) break
  }
  path.reverse()
  return path
}

/** Canonical key for a grid segment, so both traversal directions share it. */
function segmentKey(dir, ix, iy) {
  if (dir === 0) return `h:${ix}:${iy}`
  if (dir === 1) return `h:${ix - 1}:${iy}`
  if (dir === 2) return `v:${ix}:${iy}`
  return `v:${ix}:${iy - 1}`
}

/** Marks the grid segments a finished path used, so later routes avoid them. */
function recordUsage(path, grid, usage) {
  const {xIndex, yIndex} = grid
  for (let i = 0; i < path.length - 1; i++) {
    const a = path[i], b = path[i + 1]
    if (Math.abs(a.y - b.y) < 0.001) {
      const iy = yIndex.get(a.y)
      const lo = Math.min(xIndex.get(a.x), xIndex.get(b.x))
      const hi = Math.max(xIndex.get(a.x), xIndex.get(b.x))
      for (let ix = lo; ix < hi; ix++) usage.set(`h:${ix}:${iy}`, true)
    } else {
      const ix = xIndex.get(a.x)
      const lo = Math.min(yIndex.get(a.y), yIndex.get(b.y))
      const hi = Math.max(yIndex.get(a.y), yIndex.get(b.y))
      for (let iy = lo; iy < hi; iy++) usage.set(`v:${ix}:${iy}`, true)
    }
  }
}

/**
 * Forces every segment onto an axis.
 *
 * A step under one pixel is a rounding error, not a segment. It would give the axis classification
 * an ambiguous result. A segment shifted along the wrong axis breaks the corner it shares with its
 * neighbour.
 */
function squash(points) {
  const out = points.map(p => ({...p}))
  for (let i = 0; i < out.length - 1; i++) {
    const a = out[i], b = out[i + 1]
    if (Math.abs(a.y - b.y) < 1 && Math.abs(a.y - b.y) > 0) b.y = a.y
    if (Math.abs(a.x - b.x) < 1 && Math.abs(a.x - b.x) > 0) b.x = a.x
  }
  return out
}

/** Drops points that lie on the straight line between their neighbours. */
function simplify(points) {
  const out = []
  for (const p of points) {
    const n = out.length
    if (n >= 2) {
      const a = out[n - 2], b = out[n - 1]
      const sameX = Math.abs(a.x - b.x) < 0.001 && Math.abs(b.x - p.x) < 0.001
      const sameY = Math.abs(a.y - b.y) < 0.001 && Math.abs(b.y - p.y) < 0.001
      if (sameX || sameY) {
        out[n - 1] = p;
        continue
      }
    }
    if (n >= 1) {
      const b = out[n - 1]
      if (Math.abs(b.x - p.x) < 0.001 && Math.abs(b.y - p.y) < 0.001) continue
    }
    out.push(p)
  }
  return out
}

// route stubs

/**
 * The point on a box border where a route attaches.
 *
 * `along` is the coordinate on the side own axis, set by `allocatePorts` so each edge on a side
 * gets its own point. It defaults to the side middle.
 *
 * Coordinates round to match the grid lines. An odd box height would put the port half a pixel off
 * its stub, and that step would read as a separate segment.
 */
function portPoint(box, side, along = null) {
  const cx = Math.round(along ?? box.x + box.width / 2)
  const cy = Math.round(along ?? box.y + box.height / 2)
  switch (side) {
    case 'left':
      return {x: Math.round(box.x), y: cy}
    case 'right':
      return {x: Math.round(box.x + box.width), y: cy}
    case 'top':
      return {x: cx, y: Math.round(box.y)}
    default:
      return {x: cx, y: Math.round(box.y + box.height)}
  }
}

function stubPointAt(box, side, port, clearance) {
  switch (side) {
    case 'left':
      return {x: Math.round(box.x - clearance), y: port.y}
    case 'right':
      return {x: Math.round(box.x + box.width + clearance), y: port.y}
    case 'top':
      return {x: port.x, y: Math.round(box.y - clearance)}
    default:
      return {x: port.x, y: Math.round(box.y + box.height + clearance)}
  }
}

/**
 * Gives every edge on a box side its own attachment coordinate.
 *
 * Without allocation, each pair centres its lanes on the side middle. Two pairs on one side then
 * attach at the same point and overlap at the box edge.
 *
 * Pairs sort by where the other box lies along the side axis. This uses the
 * `useConnectionPoints` rule and stops edges on one side from crossing. Each pair gets a contiguous
 * run of slots, one per member, centred on its run. The sibling offsets then land its members on
 * those slots.
 */
function allocatePorts(pairs, boxes, options) {
  const demand = new Map()
  const request = (nodeId, side, pair, end, otherPos) => {
    const key = `${nodeId}\u0000${side}`
    if (!demand.has(key)) demand.set(key, [])
    demand.get(key).push({pair, end, otherPos, count: pair.members.length})
  }

  for (const pair of pairs) {
    const source = boxes[pair.source]
    const target = boxes[pair.target]
    const horizontalSource = isHorizontalSide(pair.sourceSide)
    const horizontalTarget = isHorizontalSide(pair.targetSide)
    request(pair.source, pair.sourceSide, pair, 'source',
      horizontalSource ? target.y + target.height / 2 : target.x + target.width / 2)
    request(pair.target, pair.targetSide, pair, 'target',
      horizontalTarget ? source.y + source.height / 2 : source.x + source.width / 2)
  }

  for (const [key, entries] of demand) {
    const nodeId = key.slice(0, key.indexOf('\u0000'))
    const side = key.slice(key.indexOf('\u0000') + 1)
    const box = boxes[nodeId]
    if (!box) continue

    const horizontal = isHorizontalSide(side)
    const lo = (horizontal ? box.y : box.x) + options.borderInset
    const hi = (horizontal ? box.y + box.height : box.x + box.width) - options.borderInset
    const centre = horizontal ? box.y + box.height / 2 : box.x + box.width / 2

    entries.sort((a, b) => a.otherPos - b.otherPos
      || (a.pair.key < b.pair.key ? -1 : a.pair.key > b.pair.key ? 1 : 0))

    const total = entries.reduce((sum, e) => sum + e.count, 0)
    const room = Math.max(hi - lo, 0)
    // Crowding shrinks the pitch rather than pushing points past the corners.
    const pitch = total > 1 ? Math.min(options.laneGap, room / (total - 1)) : options.laneGap
    const span = (total - 1) * pitch
    let start = centre - span / 2
    if (start < lo) start = lo
    if (start + span > hi) start = Math.max(lo, hi - span)

    let index = 0
    for (const entry of entries) {
      const slotCentre = start + (index + (entry.count - 1) / 2) * pitch
      entry.pair[entry.end === 'source' ? 'sourcePort' : 'targetPort'] = Math.round(slotCentre)
      entry.pair.pitch = pitch
      index += entry.count
    }
  }
}

/**
 * Offsets a whole path sideways, perpendicular to travel.
 *
 * This separates edges between one pair of boxes. It always uses the lead path orientation, never
 * each sibling own direction. An edge and its reverse partner travel in opposite directions through
 * the corridor. An offset from each own direction puts both on the same geometric side, and they
 * cross. Offsetting in one orientation and reversing afterwards gives nested parallel curves that
 * cannot cross.
 *
 * The terminal points slide along their node borders, which gives each sibling its own attachment
 * point.
 */
function offsetAlongTravel(points, offset) {
  if (offset === 0 || points.length < 2) return points
  const out = points.map(p => ({...p}))
  for (let i = 0; i < out.length - 1; i++) {
    const a = out[i], b = out[i + 1]
    const horizontal = Math.abs(a.y - b.y) <= Math.abs(a.x - b.x)
    if (horizontal) {
      const shift = b.x >= a.x ? -offset : offset
      a.y += shift
      b.y += shift
    } else {
      const shift = b.y >= a.y ? offset : -offset
      a.x += shift
      b.x += shift
    }
  }
  return out
}

/**
 * Straight fallback for when the grid search cannot find the goal.
 */
function fallbackRoute(from, to, sourceSide) {
  if (isHorizontalSide(sourceSide)) {
    const mid = (from.x + to.x) / 2
    return simplify([from, {x: mid, y: from.y}, {x: mid, y: to.y}, to])
  }
  const mid = (from.y + to.y) / 2
  return simplify([from, {x: from.x, y: mid}, {x: to.x, y: mid}, to])
}

/**
 * Keeps an endpoint on its own border after a shift, and re-corners the
 * adjoining segment so the route stays axis-aligned.
 */
function clampToBorder(pts, index, box, side, options) {
  if (!box) return
  const p = pts[index]
  const inset = options.borderInset
  if (isHorizontalSide(side)) {
    const lo = box.y + inset
    const hi = box.y + box.height - inset
    const y = Math.round(Math.min(Math.max(p.y, Math.min(lo, hi)), Math.max(lo, hi)))
    pts[index] = {x: Math.round(side === 'left' ? box.x : box.x + box.width), y}
    const neighbour = index === 0 ? 1 : index - 1
    if (pts[neighbour]) pts[neighbour] = {...pts[neighbour], y}
  } else {
    const lo = box.x + inset
    const hi = box.x + box.width - inset
    const x = Math.round(Math.min(Math.max(p.x, Math.min(lo, hi)), Math.max(lo, hi)))
    pts[index] = {x, y: Math.round(side === 'top' ? box.y : box.y + box.height)}
    const neighbour = index === 0 ? 1 : index - 1
    if (pts[neighbour]) pts[neighbour] = {...pts[neighbour], x}
  }
}

// main

/**
 * Routes every edge orthogonally around the given boxes.
 *
 * @param {Object<string, {x, y, width, height, parentId?}>} boxes  rectangles with optional enclosing group ids
 * @param {Array<{id, source, target}>} edges            self-loops and unknown endpoints are skipped
 * @param {Object} [overrides]                            see ROUTER_DEFAULTS
 * @returns {Object<string, Array<{x, y}>>} bend points per edge id, endpoints excluded
 */
export function routeEdges(boxes, edges, overrides = {}) {
  const options = {...ROUTER_DEFAULTS, ...overrides}
  const result = {}

  const routable = edges.filter(e =>
    e.source !== e.target && boxes[e.source] && boxes[e.target])
  if (routable.length === 0) return result

  // Deterministic order: the reuse penalty makes the result order-dependent, so a stable order gives a stable drawing.
  const ordered = [...routable].sort((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0))

  // Edges between the same two boxes share one corridor and differ by lane. Independent routing lets an antiparallel pair turn at opposite ends of the gap and draw an X that no lane assignment can undo.
  const pairs = []
  const byKey = new Map()
  for (const edge of ordered) {
    const key = [edge.source, edge.target].sort().join('\u0000')
    let pair = byKey.get(key)
    if (!pair) {
      const source = boxes[edge.source]
      const target = boxes[edge.target]
      pair = {
        key,
        source: edge.source,
        target: edge.target,
        sourceSide: facingSide(source, target.x + target.width / 2, target.y + target.height / 2),
        targetSide: facingSide(target, source.x + source.width / 2, source.y + source.height / 2),
        members: [],
      }
      byKey.set(key, pair)
      pairs.push(pair)
    }
    pair.members.push(edge)
  }

  allocatePorts(pairs, boxes, options)

  const portLines = {xs: [], ys: []}
  for (const pair of pairs) {
    ;(isHorizontalSide(pair.sourceSide) ? portLines.ys : portLines.xs).push(pair.sourcePort)
    ;(isHorizontalSide(pair.targetSide) ? portLines.ys : portLines.xs).push(pair.targetPort)
  }

  // An endpoint must be able to leave its containers. Exempt only its declared ancestors, not every box geometrically containing the stub: siblings inside the same container must still block the route. Scoped grids retain identical coordinate lines, so the usage penalty remains shared across all searches.
  const grids = new Map()
  const ancestorsOf = id => {
    const ancestors = new Set()
    let parent = boxes[id]?.parentId
    while (parent && boxes[parent] && !ancestors.has(parent)) {
      ancestors.add(parent)
      parent = boxes[parent].parentId
    }
    return ancestors
  }

  const usage = new Map()
  const routed = []

  for (const pair of pairs) {
    const source = boxes[pair.source]
    const target = boxes[pair.target]
    const ancestors = new Set([...ancestorsOf(pair.source), ...ancestorsOf(pair.target)])
    const scope = JSON.stringify([...ancestors].sort())
    if (!grids.has(scope)) {
      const obstacles = Object.entries(boxes)
        .filter(([id]) => !ancestors.has(id))
        .map(([, box]) => inflate(box, options.clearance))
      grids.set(scope, buildGrid(boxes, obstacles, portLines, options))
    }
    const grid = grids.get(scope)
    if (!grid) continue

    const sourcePort = portPoint(source, pair.sourceSide, pair.sourcePort)
    const targetPort = portPoint(target, pair.targetSide, pair.targetPort)
    const sourceStub = stubPointAt(source, pair.sourceSide, sourcePort, options.clearance)
    const targetStub = stubPointAt(target, pair.targetSide, targetPort, options.clearance)

    const sx = grid.xIndex.get(sourceStub.x)
    const sy = grid.yIndex.get(sourceStub.y)
    const tx = grid.xIndex.get(targetStub.x)
    const ty = grid.yIndex.get(targetStub.y)

    let middle = null
    if (sx != null && sy != null && tx != null && ty != null) {
      middle = searchGrid(grid, sx, sy, tx, ty, usage, options,
        isHorizontalSide(pair.sourceSide) ? 'x' : 'y')
    }
    if (middle) {
      recordUsage(middle, grid, usage)
    } else {
      middle = fallbackRoute(sourceStub, targetStub, pair.sourceSide)
    }

    const lead = simplify(squash([sourcePort, ...middle, targetPort]))
    const centre = (pair.members.length - 1) / 2
    const pitch = pair.pitch ?? options.laneGap

    pair.members.forEach((edge, index) => {
      const forward = pair.source === edge.source
      const lane = offsetAlongTravel(lead, (index - centre) * pitch)
      const points = simplify(forward ? lane : lane.reverse())
      const route = {
        id: edge.id,
        source: edge.source,
        target: edge.target,
        sourceSide: forward ? pair.sourceSide : pair.targetSide,
        targetSide: forward ? pair.targetSide : pair.sourceSide,
        points,
      }
      // The sideways offset moved the terminal points off their borders.
      clampToBorder(route.points, 0, boxes[route.source], route.sourceSide, options)
      clampToBorder(route.points, route.points.length - 1, boxes[route.target], route.targetSide, options)
      routed.push(route)
    })
  }

  // No separate nudge pass: attachment points are allocated per side and the reuse penalty pushes unrelated routes onto neighbouring corridors, so there is nothing left to separate. A pass that moved individual segments would also move one member of a pair and not the other, which is exactly what broke the symmetry of a pair's two routes.
  for (const route of routed) {
    const pts = simplify(route.points)
    // Endpoints are re-derived by the renderer from the adjacent bend, so only the interior points travel back.
    const bends = pts.slice(1, -1)
    result[route.id] = bends.length > 0
      ? bends.map(pt => ({x: Math.round(pt.x), y: Math.round(pt.y)}))
      : midBends(pts[0], pts[pts.length - 1], route.sourceSide)
  }

  return result
}

/**
 * A straight port-to-port edge needs two bends. The renderer recovers each attachment point by
 * projecting the adjacent bend onto the border. A route with no interior points would lose them.
 *
 * The bends sit at one third and two thirds of the run. Coincident midpoint bends would split the
 * run into halves. The renderer centres the badge on the segment that holds the route middle, which
 * would then be a half-run against a box. Thirds keep the middle third centred.
 */
function midBends(from, to, sourceSide) {
  if (isHorizontalSide(sourceSide)) {
    const span = to.x - from.x
    return [
      {x: Math.round(from.x + span / 3), y: Math.round(from.y)},
      {x: Math.round(from.x + (span * 2) / 3), y: Math.round(to.y)},
    ]
  }
  const span = to.y - from.y
  return [
    {x: Math.round(from.x), y: Math.round(from.y + span / 3)},
    {x: Math.round(to.x), y: Math.round(from.y + (span * 2) / 3)},
  ]
}
