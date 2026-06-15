import ELK from 'elkjs/lib/elk.bundled.js'

const elk = new ELK()

const ALGO_OPTIONS = {
    force: {
        'elk.algorithm': 'force',
        'elk.force.iterations': '200',
    },
    stress: {
        'elk.algorithm': 'stress',
        'elk.stress.desiredEdgeLength': '300',
    },
    tree: {
        'elk.algorithm': 'mrtree',
        'elk.mrtree.searchOrder': 'DFS',
    },
}

/**
 * Runs an ELK layout algorithm over the supplied nodes and edges.
 *
 * Self-loops are stripped before submission — ELK cannot route them and their
 * virtual waypoints are recomputed by PolylineEdge after layout.
 *
 * For the 'layered' algorithm, ORTHOGONAL edge routing is enabled and the
 * resulting bendpoints are returned alongside node positions so the caller
 * can store them as explicit waypoints. All other algorithms return only node
 * positions (edgeWaypoints is empty).
 *
 * @param {Array<{id: string}>} nodes
 * @param {Array<{id: string, source: string, target: string}>} edges
 * @param {Object<string, {width: number, height: number}>} dimensions
 * @param {string} algorithm  One of: 'force', 'layered', 'stress', 'tree'
 * @returns {Promise<{nodes: Object<string, {x: number, y: number}>, edgeWaypoints: Object<string, Array<{x: number, y: number}>>}>}
 */
export async function computeElkLayout(nodes, edges, dimensions, algorithm = 'force') {
    const elkGraph = {
        id: 'root',
        layoutOptions: {
            'elk.spacing.nodeNode': '80',
            'elk.edgeRouting': 'NONE',
            ...(ALGO_OPTIONS[algorithm] ?? ALGO_OPTIONS.force),
        },
        children: nodes.map(n => ({
            id:     n.id,
            width:  dimensions[n.id]?.width  ?? 220,
            height: dimensions[n.id]?.height ?? 80,
        })),
        edges: edges
            .filter(e => e.source !== e.target)
            .map(e => ({
                id:      e.id,
                sources: [e.source],
                targets: [e.target],
            })),
    }

    const result = await elk.layout(elkGraph)

    const resultNodes = Object.fromEntries(
        result.children.map(n => [n.id, { x: Math.round(n.x), y: Math.round(n.y) }])
    )

    const edgeWaypoints = {}
    for (const edge of (result.edges ?? [])) {
        const section = edge.sections?.[0]
        if (!section) continue
        // Only store internal bendPoints, not startPoint/endPoint.
        // Handles are pinned to 'r'/'l' by the caller, so Vue Flow's edge endpoints
        // sit at the node boundary already. Including endPoint produces a tiny
        // vertical closing segment that misdirects the arrowhead and rotates the label.
        const bendPoints = section.bendPoints ?? []
        if (bendPoints.length > 0) {
            edgeWaypoints[edge.id] = bendPoints.map(p => ({ x: Math.round(p.x), y: Math.round(p.y) }))
        }
    }

    return { nodes: resultNodes, edgeWaypoints }
}
