/**
 * Placement of the relationship badge along an edge's polyline.
 *
 * Extracted from PolylineEdge so the rules can be tested directly: they carry
 * enough subtlety that getting them wrong is not obvious from reading the code.
 */

/** Clear space kept between two badges sharing a run. */
export const BADGE_GAP = 10
/** Clear space kept between a badge and the end of its own segment. */
export const BADGE_MARGIN = 6

function length(a, b) {
  return Math.abs(b.x - a.x) + Math.abs(b.y - a.y)
}

/**
 * Picks the segment for the badge.
 *
 * An orthogonal route crosses the gap perpendicular to the flow. A badge there would stand on its
 * end. The flow axis comes from the route: the first segment leaves the source along it. Among the
 * flow-aligned segments, the badge takes the one that holds the middle of the route by path length.
 * That part sits furthest from both boxes.
 *
 * A badge can be longer than a short gap between a parent and child. When no flow-aligned segment
 * can hold the badge, it moves to the longest segment of any orientation that can. On a top-down
 * layout that is a horizontal leg, where the label reads upright.
 */
export function chooseLabelSegment(points, badgeExtent = 0, isSelfLoop = false) {
  if (points.length < 2) return null
  const needed = badgeExtent + 2 * BADGE_MARGIN

  if (!isSelfLoop && points.length > 2) {
    const horizontalFirst = Math.abs(points[1].y - points[0].y) < 1
      && Math.abs(points[1].x - points[0].x) >= 1
    const verticalFirst = Math.abs(points[1].x - points[0].x) < 1
      && Math.abs(points[1].y - points[0].y) >= 1

    if (horizontalFirst || verticalFirst) {
      const alongFlow = horizontalFirst
        ? (a, b) => Math.abs(b.y - a.y) < 1
        : (a, b) => Math.abs(b.x - a.x) < 1

      // Consecutive collinear segments are one run, however many redundant points sit along it. Straight routes in particular carry synthesised bends purely to encode their attachment points, and measuring those thirds separately would report a run far too short to hold the badge.
      const spans = []
      let travelled = 0
      for (let i = 0; i < points.length - 1; i++) {
        const a = points[i], b = points[i + 1]
        const size = length(a, b)
        const horizontal = Math.abs(b.y - a.y) <= Math.abs(b.x - a.x)
        const last = spans[spans.length - 1]
        const collinear = last
          && last.horizontal === horizontal
          && (horizontal ? Math.abs(last.a.y - a.y) < 1 : Math.abs(last.a.x - a.x) < 1)
        if (collinear) {
          last.b = b
          last.to += size
          last.size += size
        } else {
          spans.push({
            a, b, horizontal,
            from: travelled, to: travelled + size, size,
            flow: alongFlow(a, b),
          })
        }
        travelled += size
      }
      const half = travelled / 2

      const pickNearestMiddle = candidates => {
        let best = null
        let bestGap = Infinity
        for (const span of candidates) {
          const gap = half < span.from ? span.from - half
            : half > span.to ? half - span.to
              : 0
          if (gap < bestGap) {
            best = span
            bestGap = gap
          }
        }
        return best
      }

      const flow = spans.filter(s => s.flow)
      const roomy = pickNearestMiddle(flow.filter(s => s.size >= needed))
      if (roomy) return {a: roomy.a, b: roomy.b}

      // Nothing along the flow can hold the badge. Take the longest segment that can, whatever its orientation.
      const fits = spans.filter(s => s.size >= needed)
      if (fits.length > 0) {
        const longest = fits.reduce((m, s) => (s.size > m.size ? s : m))
        return {a: longest.a, b: longest.b}
      }

      const nearest = pickNearestMiddle(flow)
      if (nearest) return {a: nearest.a, b: nearest.b}
    }
  }

  const mid = Math.floor((points.length - 1) / 2)
  return {a: points[mid], b: points[mid + 1]}
}

/**
 * Where along the segment the badge sits.
 *
 * The badge is centred. Edges between the same pair of labels run one lane apart, which is close to
 * the badge thickness. Their badges spread along the run, symmetrically about the centre. The
 * group stays centred and each badge stays inside its own segment.
 *
 * Offset direction uses the geometrically lower end. An edge and its reverse partner travel in
 * opposite directions. An offset from each start would move both to the same point.
 */
export function labelAnchor(segment, index = 0, count = 1, badgeExtent = 0) {
  if (!segment) return {x: 0, y: 0}
  const centre = {
    x: (segment.a.x + segment.b.x) / 2,
    y: (segment.a.y + segment.b.y) / 2,
  }
  if (count <= 1) return centre

  const room = Math.max(0, length(segment.a, segment.b) / 2 - badgeExtent / 2 - BADGE_MARGIN)
  const wanted = (index - (count - 1) / 2) * (badgeExtent + BADGE_GAP)
  const offset = Math.min(Math.max(wanted, -room), room)

  let ux = segment.b.x - segment.a.x
  let uy = segment.b.y - segment.a.y
  const size = Math.hypot(ux, uy) || 1
  ux /= size
  uy /= size
  if (ux < 0 || (ux === 0 && uy < 0)) {
    ux = -ux
    uy = -uy
  }
  return {x: centre.x + ux * offset, y: centre.y + uy * offset}
}
