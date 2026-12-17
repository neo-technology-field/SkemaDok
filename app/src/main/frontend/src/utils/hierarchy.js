/**
 * Label hierarchy structure for the current model.
 *
 * The graph, group bounds and subtree translation share one parent to child map. Only a HIERARCHY
 * label adds an edge, and only with its current `classification.parent`. A stale parent on an ENTITY
 * or TAG label draws no box and no inheritance edge.
 */

/**
 * Reports whether a label has a HIERARCHY chain that ends at a current ENTITY label.
 *
 * The rules match core LabelHierarchy: a missing parent, a removed label, a chain that ends at a
 * TAG and a cycle all reject the chain.
 */
function resolvesToEntity(name, labelsByName) {
  const visited = new Set()
  let current = labelsByName.get(name)
  while (current && !current.removed) {
    if (visited.has(current.name)) return false
    visited.add(current.name)
    const role = current.classification.role
    if (role === 'ENTITY') return true
    if (role === 'TAG') return false
    const parent = current.classification.parent
    if (!parent) return false
    current = labelsByName.get(parent)
  }
  return false
}

/**
 * Builds the parent → direct-children map for the labels present in one view.
 *
 * A label with a broken HIERARCHY chain contributes no edge. The helper stays silent about the
 * reason because a view cannot show diagnostics; core LabelHierarchy reports them. The map also
 * filters to view labels, so a valid parent outside the view contributes no edge.
 *
 * @param {object[]} labels all current-model node labels
 * @param {string[]} viewLabelNames label names placed in the view
 * @returns {Map<string, string[]>} parent label name → child label names
 */
export function buildParentChildMap(labels, viewLabelNames) {
  const viewSet = new Set(viewLabelNames)
  const labelsByName = new Map(labels.map(label => [label.name, label]))
  const parentChildMap = new Map()
  for (const label of labels) {
    const classification = label.classification
    const parent = classification.role === 'HIERARCHY' ? classification.parent : null
    if (parent && viewSet.has(label.name) && viewSet.has(parent)
        && resolvesToEntity(label.name, labelsByName)) {
      if (!parentChildMap.has(parent)) parentChildMap.set(parent, [])
      parentChildMap.get(parent).push(label.name)
    }
  }
  return parentChildMap
}
