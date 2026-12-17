// Group-box geometry for hierarchy "Boxes" mode. A parent label's group box must enclose its whole subtree, not just its direct children: a label can be a child of a wider group and the parent of a narrower one at the same time, and its own group box has to nest inside its parent's. Bounds are therefore computed bottom-up — a leaf contributes its own measured box, a group contributes its full computed rectangle, and every group wraps the union of its children's rectangles plus its own header area.

export const PAD_L = 14
export const PAD_R = 36
export const PAD_T = 14
export const PAD_B = 20
export const HEADER_H = 38
export const PROP_ROW_H = 21
export const CHIP_ROW_H = 26
export const MIN_GROUP_W = 200
export const MIN_GROUP_H = 80
export const DEFAULT_LEAF_W = 160
export const DEFAULT_LEAF_H = 80
export const DEFAULT_OCCUPIED_W = 220
export const DEFAULT_OCCUPIED_H = 50

const at = (map, key) => (map instanceof Map ? map.get(key) : map?.[key])
const entriesOf = map => (map instanceof Map ? [...map] : Object.entries(map ?? {}))

/**
 * Translates saved descendant positions once, including nested groups and leaf siblings. The
 * method does not change the input, so drag frames can reuse their snapshot. Group bounds come from
 * the descendants, not from saved coordinates.
 */
export function translateSubtree(parentChildMap, positions, name, dx, dy) {
  const moved = {}
  const seen = new Set([name])
  const stack = [...(parentChildMap.get(name) ?? [])]
  while (stack.length) {
    const current = stack.pop()
    if (seen.has(current)) continue
    seen.add(current)
    const pos = at(positions, current)
    if (pos) moved[current] = {x: Math.round(pos.x + dx), y: Math.round(pos.y + dy)}
    stack.push(...(parentChildMap.get(current) ?? []))
  }
  return moved
}

/**
 * Computes the effective bounds of every label reachable from the given
 * parent → direct-children map.
 *
 * @param parentChildMap  Map of parent label name → direct child names
 * @param savedPositions  label name → {x, y} canvas positions (any map or object)
 * @param nodeDimensions  label name → {width, height} measured sizes
 * @param displayPropCount parent label name → number of displayed property rows
 * @param chipRowCount    parent label name → 1 when a chip row renders, else 0
 * @returns Map of label name → {x, y, w, h, isGroup, depth}, where {@code depth}
 *          counts enclosing group levels (0 for roots and leaves) and is meant as
 *          the render zIndex so nested groups stack above their ancestors.
 */
export function computeHierarchyBounds(parentChildMap, savedPositions, nodeDimensions,
                                        displayPropCount, chipRowCount) {
  const bounds = new Map()

  const leafBounds = name => {
    const pos = at(savedPositions, name) ?? {x: 0, y: 0}
    const dims = at(nodeDimensions, name)
    return {
      x: pos.x,
      y: pos.y,
      w: dims?.width ?? DEFAULT_LEAF_W,
      h: dims?.height ?? DEFAULT_LEAF_H,
      isGroup: false,
      depth: 0,
    }
  }

  // Depth-first from each parent: children are resolved before the parent wraps them, so a mid-chain group contributes its full rectangle to its own parent. The guard breaks cycles in degenerate data without caching the fallback.
  const visit = (name, guard) => {
    if (bounds.has(name)) return bounds.get(name)
    const children = parentChildMap.get(name) ?? []
    if (children.length === 0 || guard.has(name)) {
      const leaf = leafBounds(name)
      if (!guard.has(name)) bounds.set(name, leaf)
      return leaf
    }
    guard.add(name)
    const childRects = children.map(child => visit(child, guard))
    const topOffset = HEADER_H
        + (at(displayPropCount, name) ?? 0) * PROP_ROW_H
        + (at(chipRowCount, name) ?? 0) * CHIP_ROW_H
        + PAD_T
    const minX = Math.min(...childRects.map(r => r.x)) - PAD_L
    const minY = Math.min(...childRects.map(r => r.y)) - topOffset
    const maxX = Math.max(...childRects.map(r => r.x + r.w)) + PAD_R
    const maxY = Math.max(...childRects.map(r => r.y + r.h)) + PAD_B
    const rect = {
      x: minX,
      y: minY,
      w: Math.max(maxX - minX, MIN_GROUP_W),
      h: Math.max(maxY - minY, MIN_GROUP_H),
      isGroup: true,
      depth: 0,
    }
    bounds.set(name, rect)
    return rect
  }

  for (const parent of parentChildMap.keys()) {
    visit(parent, new Set())
  }

  // Depth as enclosing-group count, used as the render zIndex so nested groups stack above their ancestors. Each label has at most one parent, so the ascent is a simple walk; the seen-set guards degenerate cyclic data.
  const parentOf = new Map()
  for (const [parent, children] of parentChildMap) {
    for (const child of children) {
      parentOf.set(child, parent)
    }
  }
  const depthOf = (name, seen) => {
    const rect = bounds.get(name)
    if (!rect?.isGroup) return 0
    if (rect.depth > 0) return rect.depth
    if (seen.has(name)) return 0
    seen.add(name)
    const parent = parentOf.get(name)
    rect.depth = parent ? depthOf(parent, seen) + 1 : 0
    return rect.depth
  }
  for (const name of bounds.keys()) {
    depthOf(name, new Set())
  }
  return bounds
}

/**
 * Builds the boxes already occupied by placed labels for placement search.
 *
 * A group saved position is stale when the rectangle derives from children. The saved coordinates
 * are where the label rendered as a leaf. They can sit outside the box that contains the subtree.
 * The box x, y, width and height must come from one source. A computed size with a saved position
 * overstates empty canvas and can place a new label inside a container.
 */
export function occupiedLabelBoxes(savedPositions, groupBounds, nodeDimensions) {
  const boxes = []
  for (const [id, pos] of entriesOf(savedPositions)) {
    const groupRect = at(groupBounds, id)
    const dims = at(nodeDimensions, id)
    boxes.push({
      id,
      x: groupRect?.x ?? pos.x,
      y: groupRect?.y ?? pos.y,
      w: groupRect?.w ?? dims?.width ?? DEFAULT_OCCUPIED_W,
      h: groupRect?.h ?? dims?.height ?? DEFAULT_OCCUPIED_H,
    })
  }
  return boxes
}
