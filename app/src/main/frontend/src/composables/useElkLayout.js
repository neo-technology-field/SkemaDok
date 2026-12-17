import ELK from 'elkjs/lib/elk.bundled.js'

const elk = new ELK()

// Layered layout with orthogonal routing. ELK owns placement, ports, edge labels and routes as one
// optimisation. The spacing values below carry the visual character of the result:
// - the layer gap is a fixed floor, because edges carry their badge sizes into ELK and ELK reserves
//   label space itself;
// - spacing.edgeEdge separates channels; ELK's default of 10 is narrower than a badge is tall;
// - nodeSelfLoop keeps self-loop routes clear of the surrounding boxes.
const LAYERED_OPTIONS = {
  'elk.algorithm': 'layered',
  'elk.edgeRouting': 'ORTHOGONAL',

  'elk.layered.layering.strategy': 'NETWORK_SIMPLEX',
  'elk.layered.cycleBreaking.strategy': 'GREEDY',
  'elk.layered.crossingMinimization.strategy': 'LAYER_SWEEP',
  'elk.layered.nodePlacement.strategy': 'BRANDES_KOEPF',
  'elk.layered.nodePlacement.bk.fixedAlignment': 'BALANCED',
  'elk.layered.thoroughness': '10',

  'elk.edgeLabels.placement': 'CENTER',
  'elk.layered.edgeLabels.sideSelection': 'SMART_DOWN',

  'elk.spacing.nodeNode': '40',
  'elk.spacing.edgeEdge': '24',
  'elk.layered.spacing.edgeEdgeBetweenLayers': '24',
  'elk.spacing.edgeNode': '20',
  'elk.layered.spacing.edgeNodeBetweenLayers': '28',
  'elk.spacing.portPort': '16',
  'elk.spacing.nodeSelfLoop': '60',
  'elk.portAlignment.default': 'DISTRIBUTED',
  'elk.spacing.componentComponent': '80',
  'elk.separateConnectedComponents': 'true',
}

const DEFAULT_WIDTH = 220
const DEFAULT_HEIGHT = 80
const LAYER_GAP = 60

// Mirrors PolylineEdge's labelBgWidth for callers that do not supply a measured badge size.
function badgeWidth(label) {
  return (label?.length ?? 4) * 7.5 + 12
}

/**
 * Port sides for a layout direction. Sources leave the far side in the flow
 * direction, targets are entered from the near side. A self-loop also needs a
 * perpendicular side for its return leg, so it wraps around a corner of the box.
 */
function portSides(direction) {
  return direction === 'DOWN'
    ? {source: 'SOUTH', target: 'NORTH', loopTarget: 'EAST'}
    : {source: 'EAST', target: 'WEST', loopTarget: 'SOUTH'}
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
 * Every edge gets its own port on the owning node. This gives each edge a distinct attachment
 * point. `portConstraints` is `FIXED_SIDE`, not `FIXED_ORDER`: layer sweep still orders the ports
 * on that side. `elk.port.index` would remove that choice.
 */
function buildChildren(nodes, edges, dimensions, direction) {
  const sides = portSides(direction)
  const portsByNode = new Map()

  for (const edge of edges) {
    if (!portsByNode.has(edge.source)) portsByNode.set(edge.source, [])
    if (!portsByNode.has(edge.target)) portsByNode.set(edge.target, [])
    portsByNode.get(edge.source).push({
      id: sourcePortId(edge.id),
      width: 1,
      height: 1,
      layoutOptions: {'elk.port.side': sides.source},
    })
    portsByNode.get(edge.target).push({
      id: targetPortId(edge.id),
      width: 1,
      height: 1,
      layoutOptions: {'elk.port.side': edge.source === edge.target ? sides.loopTarget : sides.target},
    })
  }

  return nodes.map(node => {
    const child = {
      id: node.id,
      width: dimensions[node.id]?.width ?? DEFAULT_WIDTH,
      height: dimensions[node.id]?.height ?? DEFAULT_HEIGHT,
    }
    const ports = portsByNode.get(node.id)
    if (ports?.length) {
      child.ports = ports
      child.layoutOptions = {'elk.portConstraints': 'FIXED_SIDE'}
    }
    return child
  })
}

/**
 * Runs the layered layout and returns both the box positions and the edge routes.
 *
 * The routes come from the same ELK run as the positions, so ports and placement agree. Edges
 * carry their badge sizes as ELK edge labels, which makes ELK reserve room for each label.
 * Self-loops are routed too, with ports on the flow side and a perpendicular side.
 *
 * @param {Array<{id: string}>} nodes
 * @param {Array<{id: string, source: string, target: string, label?: string, labelWidth?: number, labelHeight?: number}>} edges
 * @param {Object<string, {width: number, height: number}>} dimensions
 * @param {'LR' | 'TB'} direction
 * @returns {Promise<{nodes: Object<string, {x: number, y: number}>, edges: Object<string, Array<{x: number, y: number}>>}>}
 */
export async function computeElkLayout(nodes, edges, dimensions, direction = 'LR') {
  const elkDirection = direction === 'TB' ? 'DOWN' : 'RIGHT'
  const elkGraph = {
    id: 'root',
    layoutOptions: {
      ...LAYERED_OPTIONS,
      'elk.direction': elkDirection,
      'elk.layered.spacing.nodeNodeBetweenLayers': String(LAYER_GAP),
    },
    children: buildChildren(nodes, edges, dimensions, elkDirection),
    edges: edges.map(e => ({
      id: e.id,
      sources: [sourcePortId(e.id)],
      targets: [targetPortId(e.id)],
      labels: e.label
        ? [{id: `${e.id}::label`, text: e.label, width: e.labelWidth ?? badgeWidth(e.label), height: e.labelHeight ?? 18}]
        : undefined,
    })),
  }

  const result = await elk.layout(elkGraph)

  const resultNodes = {}
  for (const child of result.children ?? []) {
    resultNodes[child.id] = {x: Math.round(child.x), y: Math.round(child.y)}
  }

  const resultEdges = {}
  for (const edge of result.edges ?? []) {
    const route = routeWaypoints(edge)
    if (route) resultEdges[edge.id] = route
  }
  return {nodes: resultNodes, edges: resultEdges}
}

/**
 * Turns an ELK edge section into the waypoint list `PolylineEdge` expects.
 *
 * ELK puts the true attachment points in `startPoint` and `endPoint`. PolylineEdge derives
 * attachments by projecting the adjacent waypoint onto the node border, so the bend points alone
 * reproduce them. A straight route has no bends, so two interior points are added, one third and
 * two thirds along it. Without them the renderer would fall back to the generic connection points
 * and lose the port ELK chose.
 */
function routeWaypoints(edge) {
  const section = edge.sections?.[0]
  if (!section) return null
  const bends = (section.bendPoints ?? []).map(p => ({x: Math.round(p.x), y: Math.round(p.y)}))
  if (bends.length > 0) return bends

  const start = section.startPoint
  const end = section.endPoint
  if (!start || !end) return null
  return [1, 2].map(n => ({
    x: Math.round(start.x + (end.x - start.x) * n / 3),
    y: Math.round(start.y + (end.y - start.y) * n / 3),
  }))
}
