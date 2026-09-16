import ELK from 'elkjs/lib/elk.bundled.js'

const elk = new ELK()

// Algorithms that place nodes without routing. Routing is done afterwards by
// useOrthogonalRouter, so ELK must not spend time on routes that get discarded.
const POSITION_ONLY_OPTIONS = {
    force: {
        'elk.algorithm': 'force',
        'elk.force.iterations': '200',
        'elk.edgeRouting': 'NONE',
    },
    stress: {
        'elk.algorithm': 'stress',
        'elk.stress.desiredEdgeLength': '300',
        'elk.edgeRouting': 'NONE',
    },
    tree: {
        'elk.algorithm': 'mrtree',
        'elk.mrtree.searchOrder': 'DFS',
        'elk.edgeRouting': 'NONE',
    },
}

// Layered layout with orthogonal routing. The spacing values carry the whole
// visual character of the result, so they are derived rather than guessed:
//
// - nodeNodeBetweenLayers is the layer gap. It has to hold the widest reltype
//   badge plus the vertical channel runs, so the caller-supplied badge width
//   raises it above this floor (see layerGapFor).
// - spacing.edgeEdge separates channels. ELK's default of 10 is narrower than a
//   reltype badge is tall (18 px), which makes a badge straddle its neighbour.
// - edgeEdgeBetweenLayers governs the inter-layer vertical runs, which is where
//   parallel edges are actually seen as parallel.
const LAYERED_OPTIONS = {
    'elk.algorithm': 'layered',
    'elk.edgeRouting': 'ORTHOGONAL',

    'elk.layered.layering.strategy': 'NETWORK_SIMPLEX',
    'elk.layered.cycleBreaking.strategy': 'GREEDY',
    'elk.layered.crossingMinimization.strategy': 'LAYER_SWEEP',
    'elk.layered.nodePlacement.strategy': 'BRANDES_KOEPF',
    'elk.layered.nodePlacement.bk.fixedAlignment': 'BALANCED',
    'elk.layered.thoroughness': '10',

    'elk.spacing.nodeNode': '40',
    'elk.spacing.edgeEdge': '24',
    'elk.layered.spacing.edgeEdgeBetweenLayers': '24',
    'elk.spacing.edgeNode': '20',
    'elk.layered.spacing.edgeNodeBetweenLayers': '28',
    'elk.spacing.portPort': '16',
    'elk.portAlignment.default': 'DISTRIBUTED',
    'elk.spacing.componentComponent': '80',
    'elk.separateConnectedComponents': 'true',
}

const DEFAULT_WIDTH  = 220
const DEFAULT_HEIGHT = 80
const MIN_LAYER_GAP  = 160
const MIN_NODE_SPACING = 80

// Mirrors PolylineEdge's labelBgWidth so the layer gap can accommodate the badge.
function badgeWidth(label) {
    return (label?.length ?? 4) * 7.5 + 12
}

function layerGapFor(edges) {
    return Math.max(MIN_LAYER_GAP, Math.round(widestBadge(edges) + 60))
}

function widestBadge(edges) {
    return edges.reduce((max, e) => Math.max(max, badgeWidth(e.label)), 0)
}

/**
 * Node spacing for the algorithms that have only the one knob.
 *
 * A relationship badge sits along the run between two boxes and is as long
 * along that run as it is wide, so boxes a default 80 px apart leave a ten
 * character relationship type nowhere to go — it overflowed into the boxes on
 * tree layouts. The spacing therefore has to hold the widest badge.
 */
function nodeSpacingFor(edges) {
    return Math.max(MIN_NODE_SPACING, Math.round(widestBadge(edges) + 60))
}

/**
 * Port sides for a layout direction. Sources leave the far side in the flow
 * direction, targets are entered from the near side.
 */
function portSides(direction) {
    return direction === 'DOWN'
        ? { source: 'SOUTH', target: 'NORTH' }
        : { source: 'EAST',  target: 'WEST'  }
}

function sourcePortId(edgeId) {
    return `${edgeId}::s`
}

function targetPortId(edgeId) {
    return `${edgeId}::t`
}

/**
 * Builds the ELK child list.
 *
 * For layered runs every edge gets its own port on the owning node, which is
 * what gives each edge a distinct attachment point instead of all of them
 * funnelling through one point per side. portConstraints is FIXED_SIDE rather
 * than FIXED_ORDER: fixing the side still lets layer sweep choose the order of
 * ports within that side, and that ordering decision is precisely the one we
 * want ELK to make. Supplying elk.port.index would take it back.
 */
function buildChildren(nodes, edges, dimensions, direction) {
    const sides = portSides(direction)
    const portsByNode = new Map()

    if (sides) {
        for (const edge of edges) {
            if (!portsByNode.has(edge.source)) portsByNode.set(edge.source, [])
            if (!portsByNode.has(edge.target)) portsByNode.set(edge.target, [])
            portsByNode.get(edge.source).push({
                id: sourcePortId(edge.id),
                width: 1,
                height: 1,
                layoutOptions: { 'elk.port.side': sides.source },
            })
            portsByNode.get(edge.target).push({
                id: targetPortId(edge.id),
                width: 1,
                height: 1,
                layoutOptions: { 'elk.port.side': sides.target },
            })
        }
    }

    return nodes.map(node => {
        const child = {
            id:     node.id,
            width:  dimensions[node.id]?.width  ?? DEFAULT_WIDTH,
            height: dimensions[node.id]?.height ?? DEFAULT_HEIGHT,
        }
        const ports = portsByNode.get(node.id)
        if (ports?.length) {
            child.ports = ports
            child.layoutOptions = { 'elk.portConstraints': 'FIXED_SIDE' }
        }
        return child
    })
}

/**
 * Places nodes with one of the ELK algorithms.
 *
 * Positions only — edge routing is not ELK's job here. Routes are produced
 * afterwards by useOrthogonalRouter, which runs over whatever positions the
 * canvas holds, so a hand-arranged diagram is drawn by the same rules as an
 * auto-placed one.
 *
 * The 'layered' algorithm still declares one port per edge and asks for
 * ORTHOGONAL routing even though the routes are discarded: both influence how
 * much room ELK leaves between layers and nodes, which is what makes the
 * result pleasant to route through afterwards.
 *
 * Self-loops are stripped before submission — ELK cannot place them, and
 * PolylineEdge owns their geometry.
 *
 * @param {Array<{id: string}>} nodes
 * @param {Array<{id: string, source: string, target: string, label?: string}>} edges
 * @param {Object<string, {width: number, height: number}>} dimensions
 * @param {string} algorithm  One of: 'force', 'layered', 'stress', 'tree'
 * @param {Object} [options]
 * @param {'LR'|'TB'} [options.direction]  Layered flow direction (default 'LR')
 * @returns {Promise<{nodes: Object<string, {x: number, y: number}>}>}
 */
export async function computeElkLayout(nodes, edges, dimensions, algorithm = 'force', options = {}) {
    const isLayered = algorithm === 'layered'
    const direction = options.direction === 'TB' ? 'DOWN' : 'RIGHT'
    const routable  = edges.filter(e => e.source !== e.target)

    const layoutOptions = isLayered
        ? {
            ...LAYERED_OPTIONS,
            'elk.direction': direction,
            'elk.layered.spacing.nodeNodeBetweenLayers': String(layerGapFor(routable)),
        }
        : {
            'elk.spacing.nodeNode': String(nodeSpacingFor(routable)),
            ...(POSITION_ONLY_OPTIONS[algorithm] ?? POSITION_ONLY_OPTIONS.force),
        }

    const elkGraph = {
        id: 'root',
        layoutOptions,
        children: isLayered
            ? buildChildren(nodes, routable, dimensions, direction)
            : buildChildren(nodes, [], dimensions, null),
        edges: routable.map(e => (isLayered
            ? { id: e.id, sources: [sourcePortId(e.id)], targets: [targetPortId(e.id)] }
            : { id: e.id, sources: [e.source], targets: [e.target] })),
    }

    const result = await elk.layout(elkGraph)

    const resultNodes = {}
    for (const child of result.children ?? []) {
        resultNodes[child.id] = { x: Math.round(child.x), y: Math.round(child.y) }
    }
    return { nodes: resultNodes }
}
