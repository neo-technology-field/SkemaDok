import dagre from '@dagrejs/dagre'

/**
 * Runs a Dagre hierarchical layout (Sugiyama method) over the supplied nodes and edges.
 *
 * Self-loops are stripped before submission. Dagre handles directed cycles
 * automatically via internal cycle reversal — no pre-filtering needed.
 *
 * Dagre returns node coordinates as centres; this function converts to top-left
 * to match Vue Flow's node.position convention.
 *
 * @param {Array<{id: string}>} nodes
 * @param {Array<{id: string, source: string, target: string}>} edges
 * @param {Object<string, {width: number, height: number}>} dimensions
 * @param {'TB'|'LR'} direction  'TB' = top-down (default), 'LR' = left-to-right
 * @returns {{ nodes: Object<string, {x: number, y: number}>, edgeWaypoints: {} }}
 */
export function computeDagreLayout(nodes, edges, dimensions, direction = 'TB') {
    const g = new dagre.graphlib.Graph()
    g.setGraph({
        rankdir: direction,
        nodesep: 40,
        ranksep: 60,
        marginx: 12,
        marginy: 12,
    })
    g.setDefaultEdgeLabel(() => ({}))

    for (const node of nodes) {
        const w = dimensions[node.id]?.width  ?? 220
        const h = dimensions[node.id]?.height ?? 80
        g.setNode(node.id, { width: w, height: h })
    }

    for (const edge of edges.filter(e => e.source !== e.target)) {
        g.setEdge(edge.source, edge.target)
    }

    dagre.layout(g)

    // Dagre returns node.x/y as the node centre — convert to top-left corner.
    const resultNodes = {}
    for (const id of g.nodes()) {
        const n = g.node(id)
        resultNodes[id] = {
            x: Math.round(n.x - n.width  / 2),
            y: Math.round(n.y - n.height / 2),
        }
    }

    // Straight lines between well-placed nodes are sufficient — no waypoints needed.
    return { nodes: resultNodes, edgeWaypoints: {} }
}
