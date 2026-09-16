# SkemaDok — UI Architecture

## Contents

1. [Technology Stack](#1-technology-stack)
2. [Application Bootstrap](#2-application-bootstrap)
3. [Routing](#3-routing)
4. [State Management](#4-state-management)
5. [Views](#5-views)
    - 5.1 MetadataView
    - 5.2 CanvasView
    - 5.3 GenerateView
6. [Graph Component](#6-graph-component)
    - 6.1 Vue Flow Basics
    - 6.2 TAG Chip Absorption
    - 6.3 Self-Loop Layout
    - 6.4 Hierarchy Modes
    - 6.5 Layout Persistence
    - 6.6 Vue Flow Store Access and Custom Fit-View
    - 6.7 LabelNode Size Calculation
    - 6.8 Centre-Snap on Drag
    - 6.9 GroupNode Size Calculation
    - 6.10 Parallel Edge Offset
    - 6.11 Edge Waypoints
    - 6.12 Placement (ELK)
    - 6.13 Edge Routing
    - 6.14 Connection Points
7. [Node Components](#7-node-components)
8. [Edge Components](#8-edge-components)
    - 8.1 PolylineEdge — Rendering Pipeline
    - 8.2 Self-Loop Rendering
    - 8.3 InheritanceEdge
9. [CSS Architecture](#9-css-architecture)
10. [Number Formatting](#10-number-formatting)

---

## 1. Technology Stack

Frontend source lives under `app/src/main/frontend/`.

| Package                | Version | Role                                                  |
|------------------------|---------|-------------------------------------------------------|
| `vue`                  | 3.5     | UI framework                                          |
| `vue-router`           | 5.0     | Client-side routing                                   |
| `pinia`                | 3.0     | State management                                      |
| `@vue-flow/core`       | 1.48    | Graph canvas (nodes, edges, pan/zoom)                 |
| `@vue-flow/background` | 1.3     | Dot/grid background on canvas                         |
| `@vue-flow/controls`   | 1.1     | Zoom in/out/fit controls                              |
| `primevue`             | 4.5     | UI component library (inputs, tables, listboxes)      |
| `@primeuix/themes`     | 2.0     | PrimeVue theming (Lara base + Neo4j override)         |
| `primeicons`           | 7.0     | Icon set                                              |
| `html-to-image`        | 1.11    | Off-screen canvas capture to PNG data URL             |
| `elkjs`                | 0.11    | Eclipse Layout Kernel (pure-JS port); all auto-layout |
| `vite`                 | 8.0     | Build tool and dev server                             |
| `@vitejs/plugin-vue`   | 6.0     | Vue SFC transform                                     |

`npm test` runs the pure-function unit tests under `test/` with `node --test`; there is no browser test runner.

The dev server runs on `:5173` and proxies `/api` to the Spring server on `:8282`. In 'production' the built SPA is
served directly by Spring from `app/src/main/resources/static/`. See [architecture.md](architecture.md) for the backend
and build details.

---

## 2. Application Bootstrap

`main.js` wires everything together in this order:

```
createApp(App)
  ├── createPinia()               state store
  ├── createRouter()              vue-router
  ├── app.use(PrimeVue, {         component library
  │     theme: {
  │       preset: Neo4jPreset,    Lara + Neo4j teal overrides
  │       options: {
  │         darkModeSelector: '[data-theme="dark"]'
  │       }
  │     }
  │   })
  └── app.mount('#app')
```

### PrimeVue Theme Override

PrimeVue uses the **Lara** preset as a base. `main.js` overrides the `primary` colour scale with Neo4j teal:

| Token         | Light     | Dark                      |
|---------------|-----------|---------------------------|
| `primary.200` | `#9de8ec` | used for interactive text |
| `primary.600` | `#0A6190` | used for interactive text |
| `primary.950` | `#052d4a` | darkest                   |

Dark mode is activated by setting `data-theme="dark"` on `<html>`. This is set/read from
`localStorage['skemadok-theme']` (defaults to dark).

---

## 3. Routing

```
/                 → redirect to /views
/metadata         → MetadataView.vue
/views            → CanvasView.vue
/generate         → GenerateView.vue
```

`App.vue` renders the topbar (title, DB info, nav links, save/restore, theme toggle) and a `<RouterView>` for the active
route.

---

## 4. State Management

The Pinia store (`stores/schema.js`) holds the full schema document in memory. It is the single source of truth for the
frontend.

```
useSchemaStore()
│
├── State
│   ├── document        full SchemaDocument object (labels, rels, views, metadata)
│   ├── loading         boolean, true while fetch in progress
│   ├── error           string | null
│   └── dirty           true when unsaved changes exist
│
├── Computed
│   ├── labels          document.nodeLabels ?? []
│   ├── relationshipTypes  document.relationshipTypes ?? []
│   └── views           document.views ?? []
│
└── Actions
    ├── loadSchema()     GET /schema → set document, dirty = false
    ├── saveSchema()     PUT /schema with full document → dirty = false
    ├── reloadSchema()   calls loadSchema() (re-reads from disk, discards local changes)
    └── markEdited()     sets dirty = true
```

### Mutation Flow

```
Vue component
    │  user interaction (blur, click, drag)
    ▼
mutate store.document directly
    │  (components hold references into the reactive document object)
    ▼
markEdited()
    │  dirty = true → Save button enabled
    ▼
user presses Save
    ▼
PUT /api/schema  { full document }
    │
    ▼
Spring writes to disk → 204
    │
dirty = false
```

All annotation edits (descriptions, colours, data sources, etc.) mutate the Pinia `document` object in place — no API
call is made until the user presses Save. Layout changes (node positions, waypoints) go through a 600 ms debounce before
calling `store.markEdited()`.

---

## 5. Views

### 5.1 MetadataView (`/metadata`)

Two-panel layout for browsing and editing entity metadata.

```
┌──────────────────────────────────────────────────────────────────┐
│  TOPBAR                                                          │
├─────────────────┬────────────────────────────────────────────────┤
│                 │                                                │
│  Sidebar 260px  │  Detail panel (flex: 1)                       │
│                 │                                                │
│  Filtered       │  Entity name  [role badge]  42k nodes          │
│  Listbox        │  ─────────────────────────────────────         │
│                 │  Description                                   │
│  ▸ LABELS       │  ┌─────────────────────────────────────┐      │
│    Agreement    │  │                                     │      │
│    Author  42k  │  └─────────────────────────────────────┘      │
│    ...          │                                                │
│  ▸ RELS         │  Data source  [________________]              │
│    ABOUT   145  │                                                │
│    ...          │  Properties                                    │
│                 │  ┌──────────┬───────┬──┬───────────┬────────┐ │
│                 │  │ name     │ type  │* │ description│ source │ │
│                 │  │ id       │ Long  │● │            │        │ │
│                 │  └──────────┴───────┴──┴───────────┴────────┘ │
└─────────────────┴────────────────────────────────────────────────┘
```

All edits mutate the Pinia store on `blur` and set `dirty = true`. The properties DataTable is PrimeVue's `<DataTable>`
with inline `<InputText>` cells.

---

### 5.2 CanvasView (`/views`)

Four-panel layout. `CanvasView.vue` delegates to four subcomponents and manages selection state.

| Subcomponent          | Panel                             | Responsibility                         |
|-----------------------|-----------------------------------|----------------------------------------|
| `ViewListPanel.vue`   | Views 180px (collapsible to 32px) | View list, create, delete, rename      |
| `EntityPicker.vue`    | Entity Picker 200px               | Draggable label/rel picker             |
| `SchemaGraph.vue`     | Canvas flex:1                     | Vue Flow graph, layout, persistence    |
| `AnnotationPanel.vue` | Annotation 270px                  | Entity metadata editor (single-select) |

**ViewListPanel collapse:** The panel has a toggle button (`‹`/`›`) that transitions the width between 180px and 32px
via CSS `transition: width 0.18s ease`. Collapse state is local to `ViewListPanel.vue`.

**Empty canvas states:** Two hint overlays render inside `.canvas-area`:

- No active view: "Use the **+** button to create a view, then drag labels onto the canvas."
- Active view with no labels: "Drag labels or relationships from the picker to build this view."

**Multi-select bulk colour:** Shift+click nodes to accumulate a selection. `SchemaGraph` emits `multi-select` with an
array of label IDs via a `watch(getSelectedNodes, …)`. When `selectedLabelNames.length > 1`, a `BulkColourPanel`replaces
`AnnotationPanel`, offering the same 10-swatch + custom-colour palette applied to all selected labels simultaneously.

```
┌──────────────────────────────────────────────────────────────────────────────┐
│  TOPBAR                                                                      │
├──────────┬──────────────┬──────────────────────────────┬────────────────────┤
│          │              │                              │                    │
│  Views   │  Entity      │  Canvas (flex: 1)            │  Annotation        │
│  180px   │  Picker      │                              │  270px             │
│          │  200px       │  SchemaGraph                 │  (when selected)   │
│  test 7L │              │                              │                    │
│  test1 3L│  Labels Rels │  [graph nodes & edges]       │  Person            │
│  hier1 4L│              │                              │  ENTITY  104 nodes │
│          │  Filter…     │                              │  ──────────────    │
│  [+ New] │  ──────────  │                              │  Colour            │
│          │  Agreement   │                              │  ● ● ● ● …         │
│          │    1.2M      │                              │  Description       │
│          │  Author 42k  │                              │  └─textarea─┘      │
│          │  ...         │                              │  Extends  [▼]      │
│          │              │                              │  Show props        │
│          │  ─Rels─────  │                              │  ☑ id              │
│          │  ABOUT  145  │                              │  ☐ name            │
│          │  ...         │                              │                    │
│  [Delete]│              │                              │                    │
└──────────┴──────────────┴──────────────────────────────┴────────────────────┘
```

Labels can be dragged from the picker onto the canvas. Toggling a label automatically adds/removes relationship types
where both endpoints are present in the view (`autoSelectRels` / `autoDeselectRels`).

**Right-click a node → Add Connected…** groups the addable peers by relationship type, with an *Add all* entry per
type. Peers added this way are placed on a ring around the node they came from (`placeAroundAnchor` in
`SchemaGraph.vue`), not by the collision-probing `findPlacement` used for a drag from the picker. The probe walks a
grid looking for free space, which for a hub and its peers puts everything in one row — the worst arrangement there is,
because reaching a far peer then means tunnelling past a near one and the detour has to cross something. A ring lets
every edge radiate outward, which routes without crossings. Ring slots that would overlap an existing box are pushed
out to a wider radius, and the viewport refits once the new boxes have been measured and routed.

---

### 5.3 GenerateView (`/generate`)

Full-page scrollable view that provides a live preview of generated documentation and lets the user copy sections or
download the full document as a single file.

**Format selector** — four output formats:

| ID         | Label    | Notes                                                           |
|------------|----------|-----------------------------------------------------------------|
| `asciidoc` | AsciiDoc | Renders with Asciidoctor; converts to HTML or PDF               |
| `markdown` | Markdown | GitHub-flavoured; Confluence/Notion compatible                  |
| `html`     | HTML     | Self-contained file; open in browser or import into Google Docs |
| `docx`     | DOCX     | Microsoft Word / Google Docs                                    |

**Options** — two checkboxes:

- *Include data source* — adds a data-source column to property tables
- *Capture in light mode* — renders diagram images with a light background regardless of the active UI theme

**Download button** — sends `POST /api/generate/download` with the full document, format, and view images (PNG data
URLs). The server assembles the output package (a zip for AsciiDoc/Markdown containing the document + `views/` PNG
directory; a self-contained `.html` or `.docx` otherwise) and returns a binary download.

**Preview sections** (AsciiDoc and Markdown only) — loaded from `POST /api/generate/preview`, which returns a JSON
object with string fields:

- `views` — array of per-view objects (name, rendered text)
- `labelsBlock` — full Node Labels section as a single string
- `relationsBlock` — Relationship Types section
- `constraintsIndexes` — Constraints & Indexes section

Each section is expandable (`<details>`) with a pre-formatted `<pre>` block and a copy-to-clipboard button.

**Views section** — each view is rendered as a card:

```
┌── View card ─────────────────────────────────────────────────────────┐
│  HR Domain                                    [Copy]                 │
│  ─────────────────────────────────────────────────────────────────   │
│  image::views/hr-domain.png[HR Domain]        [Copy directive]       │
│  ─────────────────────────────────────────────────────────────────   │
│  ┌──────────────────────────────────────────────────────────────┐   │
│  │  [rendered diagram image]                                    │   │
│  └──────────────────────────────────────────────────────────────┘   │
│  [Copy image]                                                        │
└──────────────────────────────────────────────────────────────────────┘
```

The image directive is format-specific:

- AsciiDoc: `image::views/{slug}.png[{viewName}]`
- Markdown: `![{viewName}](views/{slug}.png)`

The slug mirrors the Java `sanitizeFileName()` logic: lowercase, non-alphanumeric runs → hyphen, leading/trailing
hyphens trimmed.

**Image capture** — the view mounts one offscreen `SchemaGraph` instance per view (positioned far left via
`position: fixed; left: -10000px`). Vue Flow's `ResizeObserver` fires for off-screen fixed elements, so layout is
computed normally. After a 1.5 s warmup (`setTimeout`), `captureAllImages()` iterates through all views and calls
`captureContainerAsPng(el, theme)` from `utils/captureView.js`. The `captureLight` option is re-applied on toggle
without remounting.

**Scrolling** — the Generate route toggles `page-scrollable` on `<html>` via `onMounted`/`onUnmounted`. This breaks the
fixed-height layout chain (`html → body → #app → .app-shell → .app-content`) so the browser window scrollbar handles
overflow rather than an inner div.

---

## 6. Graph Component

`SchemaGraph.vue` is the most complex component. It wraps Vue Flow and manages layout, hierarchy, TAG chip absorption,
self-loop distribution, and persistence.

### 6.1 Vue Flow Basics

Vue Flow renders a directed graph of nodes and edges on an SVG/HTML canvas with pan and zoom. Nodes are positioned
absolutely by `{x, y}` in **flow coordinates** (not screen pixels). The viewport transform (zoom + pan) maps flow
coordinates to screen coordinates.

```
Screen pixel = (flow coordinate × zoom) + pan offset
```

Vue Flow accepts two arrays: `nodes` and `edges`. These are computed properties in `SchemaGraph.vue` — they are rebuilt
whenever the view changes or layout state changes.

### 6.2 TAG Chip Absorption

Labels with `role === 'TAG'` that have a `parentEntity` annotation and whose parent is present in the current view are
rendered as chips *inside* the parent node rather than as standalone graph nodes.

```
SchemaGraph computes two derived maps when building nodes:

absorbedTags (Set<string>)
  — names of TAGs that have a parentEntity in the current view's label list

chipTagsByEntity (Map<string, string[]>)
  — parentEntity → [TAG names to render as chips]
```

Absorbed TAGs are excluded from the `labels` array passed to Vue Flow, so no standalone node is created for them. Each
parent `LabelNode` or `GroupNode` receives a `chipTags` array via `node.data`; `LabelNode.vue` renders these as coloured
chips in a `<div class="tag-chips">` row above the property list.

The chip row is only visible when `chipTags.length > 0`.

---

### 6.3 Self-Loop Layout

When a relationship type has the same label at both start and end, `SchemaGraph` detects it as a self-loop and assigns
it a `selfLoopIndex` (0-based position within the edge group for that node). All auto-placed self-loops appear on the
**right** side of the node; each successive slot is pushed `lbh + 10 = 28 px` further right.

`flowEdges` also pre-computes `sharedSelfLoopLbw` — the maximum label-badge width across all self-loops on the same
node. This value is passed through `edge.data` to every co-located loop so that:

- `GAP_V` (the vertical clearance above/below the node box) is identical for all loops on the node, keeping the
  top and bottom horizontal stub lines colinear and visually merged into a single line.
- The stacking increment is constant regardless of individual label lengths, giving equal spacing between loops.

The user can drag a loop to any side by grabbing its reltype badge. When a loop is dragged, it keeps its assigned slot
index (`selfLoopIndex`) on the new side, so multiple loops dragged to the same side stack consistently. The **Reset all
loops on this node** context-menu item clears stored waypoints for all self-loops on the right-clicked
node, reverting them to auto-placement on the right.

See §8.2 (Self-Loop Rendering) for how `PolylineEdge` turns the index into actual waypoints.

---

### 6.4 Hierarchy Modes

Three modes are toggled via buttons in the graph toolbar:

```
HIERARCHY  [None]  [Edges]  [Boxes]
```

| Mode  | Constant  | LabelNode    | GroupNode     | InheritanceEdge         |
|-------|-----------|--------------|---------------|-------------------------|
| None  | `'none'`  | all labels   | —             | —                       |
| Edges | `'edges'` | all labels   | —             | parent → child (dashed) |
| Boxes | `'boxes'` | child labels | parent labels | —                       |

Hierarchy is determined by the `extends` annotation on a label. A label with `extends: 'Person'` is a child of `Person`.

### 6.5 Layout Persistence

Node positions, edge waypoints, zoom, pan, and hierarchy mode are all stored in `view.layout`:

```json
{
    "nodes": {
        "Person": {
            "x": 400,
            "y": 200
        },
        "Employee": {
            "x": 250,
            "y": 80
        }
    },
    "edgeWaypoints": {
        "WORKS_AT--Employee--Department": [
            {
                "x": 360,
                "y": 150
            }
        ]
    },
    "zoom": 0.85,
    "panX": 120,
    "panY": 60,
    "hierarchyMode": "boxes",
    "routeDirection": "LR"
}
```

`routeDirection` (`"LR"` | `"TB"` | absent) records the flow direction of the last layered placement, so reopening a
view restores the direction toggle. It has no bearing on routing: every edge is routed by §6.13 regardless of how its
boxes were placed.

`{x, y}` is the **top-left corner** of the node box in Vue Flow's coordinate system. Node dimensions are not persisted —
they are measured from the rendered DOM after mount via `ResizeObserver`. Derived values (centre, bounds) are computed
at runtime.

**Stale wrapper dimensions:** Vue Flow keeps an inline `style="width: Xpx; height: Ypx"` on the node's HTML wrapper.
When a node switches type (e.g. `groupNode` → `labelNode` after leaving Boxes mode), Vue Flow does not clear these
inline styles. The fix is to include `style: { width: 'auto', height: 'auto' }` in every `labelNode` definition so Vue
Flow overwrites the stale values.

On mount the component reads `view.layout` and restores all positions. After drag-stop a **600 ms debounce** calls
`store.markEdited()`. Nothing reaches disk until Save.

### 6.6 Vue Flow Store Access and Custom Fit-View

**Store access via template ref** — `useVueFlow()` called in a *parent* component (i.e. `SchemaGraph`, which renders
`<VueFlow>` as a child) injects from a separate,
empty store rather than the child's store. `SchemaGraph` therefore accesses the Vue
Flow API via a template ref:

```html

<VueFlow ref="vfRef" ...>
```

Properties exposed through `vfRef.value` are auto-unwrapped by Vue's `proxyRefs`
(the mechanism used by `__expose`). This means you access `vfRef.value.getNodes`
directly as an array, not as a `ComputedRef` — no `.value` suffix.

**Custom fit-view** — `fitViewWithLoops(padding = 0.05)` replaces the built-in
`fitView()` call. It computes a content bounding box that includes both node
rectangles and self-loop path extents:

- For any edge with stored waypoints — an orthogonal channel run routinely sits outside the node bounds — reads those
  coordinates directly. PNG export captures a fixed-size frame from this viewport, so a bend left out of the bounds is
  a bend clipped out of the image.
- For auto-placed (right-side) loops with no stored waypoints: calls `selfLoopBounds()`
  which mirrors the `loopWaypointsForSide` geometry.

The bounding box is then used to compute a zoom level and viewport origin, which are
applied via `vfRef.value.setViewport({ x, y, zoom })`.

**Initialisation timing** — two plain boolean flags coordinate the single initial fit:

```
_paneReady   ← set true by @pane-ready   (D3 zoom + container dimensions ready)
_nodesReady  ← set true by @nodes-initialized  (all node DOM dimensions measured)
```

`_attemptInitFit()` fires `fitViewWithLoops()` once both flags are true. Plain
booleans (not `ref()`) avoid accidental reactive dependencies that could cause
repeated re-fitting in production.

---

### 6.7 LabelNode Size Calculation

`LabelNode.vue` has no explicit width/height set in JavaScript. Vue Flow measures the rendered DOM element after mount
using a `ResizeObserver`. These measured dimensions are stored in `nodeDimensions` in `SchemaGraph.vue`.

```
┌──────────────────────────────────────────────────┐
│  node-header   padding: 8px 10px 8px 12px        │ ← 40px minimum height
│  [name·········sep···count]                       │
├──────────────────────────────────────────────────┤
│  node-props    padding: 6px 10px 8px 12px        │
│  * property-name                                  │ ← 18px + 3px gap per row
│  * property-name                                  │
└──────────────────────────────────────────────────┘
```

```
node height = 40px (header)
            + (N_props × 21px)     [18px row + 3px gap]
            + 14px (props padding)  [only if props section present]

node width  = max(160px, content width)   [CSS min-width]
            ≈ 160px for most labels
```

**Example:**

```
No display properties:    height = 40px,  width ≈ 160px
2 display properties:     height = 40 + (2×21) + 14 = 96px
4 display properties:     height = 40 + (4×21) + 14 = 138px
```

### 6.8 Centre-Snap on Drag

When a node is dropped, it snaps horizontally to the nearest other node's X-axis if the gap is ≤ 12 px.

```
              Dropped node centre-X
                      │
         ◄────────────┼────────────►
              12px    │    12px
                      │
         If another node's centre-X falls in this range,
         snap X to that node's centre-X.
```

This keeps horizontal columns aligned without a grid.

### 6.9 GroupNode Size Calculation

In **Boxes** mode, parent labels become `GroupNode` containers. Their size must enclose all child label nodes with
padding.

Constants:

```
PAD_L    = 14px    left inner padding
PAD_R    = 36px    right inner padding (extra for scroll affordance)
PAD_T    = 14px    top inner padding (above first child)
PAD_B    = 20px    bottom inner padding
HEADER_H = 38px    group node header (name + count row)
PROP_ROW_H = 21px  height per display-property row (18px + 3px gap)
```

Children are positioned **relative to the group node's inner content area** (below the header):

```
┌─ GroupNode ──────────────────────────────────────────┐
│  node-header  (HEADER_H = 38px)                      │
│  * property   (N × PROP_ROW_H)                       │
├──────────────────────────────────────────────────────┤  ← content top
│  PAD_T (14px)                                        │
│  ┌─ child LabelNode ─────────────┐                   │
│  └───────────────────────────────┘                   │
│  PAD_B (20px)                                        │
└──────────────────────────────────────────────────────┘
```

Children's positions in `view.layout.nodes` are stored in the **group's local coordinate system**. Vue Flow's
parent-node feature places them within the group.

**Group size computation:**

```
topOffset    = HEADER_H + (N_parent_props × PROP_ROW_H) + PAD_T

For each child node at position (cx, cy) with size (cw, ch):
  minX = min(cx)
  minY = min(cy)
  maxX = max(cx + cw)
  maxY = max(cy + ch)

groupWidth  = max(maxX - minX + PAD_L + PAD_R,  200px)
groupHeight = max(maxY - minY + PAD_T + PAD_B,   80px) + topOffset
```

### 6.10 Parallel Edge Offset

Superseded by the router (§6.13), which gives every edge between a pair of boxes its own lane in their shared corridor.
`virtualWaypoints` returns `null` whenever an edge has waypoints, so in practice the fan below only appears in the brief
window before a view's first routing pass, or if a user deletes an edge's bends.

When multiple relationship types connect the same pair of labels and no route exists, edges are fanned out
perpendicularly:

```
  Person ─────────────────────────────── Department
          WORKS_AT  (offset  0)
         ─────────────────────────────
          MANAGES   (offset +50px)
         ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─
          REPORTS_TO (offset -50px)
```

The offset is applied perpendicular to the line between the two resolved anchor points (§6.14) — not between the box
centres. Measuring from the anchors keeps an asymmetric pair fanning out cleanly instead of crossing. For edges without
manual waypoints, two **virtual waypoints** are auto-generated at 1/3 and 2/3 along that axis:

```
direction vector:  d = (Tx-Sx, Ty-Sy),  |d|
perpendicular:     p = (-dy/|d|, dx/|d|) × offset

wp1 = (Sx,Sy) + d×(1/3) + p
wp2 = (Sx,Sy) + d×(2/3) + p
```

For edges with manual waypoints, no virtual waypoints are added — the user's waypoints are used as-is.

Edge IDs encode the parallel pair: `${relName}--${startLabel}--${endLabel}`

### 6.11 Edge Waypoints

`PolylineEdge.vue` renders edges as polylines. Users can:

- **Drag a waypoint** — move it freely
- **Double-click a waypoint** — remove it
- **Hover a segment midpoint handle** — drag to insert a new waypoint

All coordinates are converted from screen pixels to flow coordinates using Vue Flow's `screenToFlowCoordinate()`.
Waypoints are stored in `localWaypoints` — a `ref` holding a plain object keyed by edge ID — in `SchemaGraph.vue`, not
in the edge `data` object; this avoids triggering Vue Flow's edge re-initialisation on every drag tick. It is provided
to both edge components by injection.

Waypoints written by the router carry more than bends: their first and last entries also encode the attachment points
the route was computed for (§6.13). `PolylineEdge` recovers those by projecting the adjacent waypoint onto the node
border (§8.1 Stage 4), which is why no attachment coordinate needs to be stored separately.

On drag-stop (600 ms debounce), `localWaypoints` is written into `view.layout.edgeWaypoints`.

**Hitarea and z-order constraints:**

`pointer-events: visiblePainted` ignores strokes with `stroke="transparent"`. The invisible hitarea line must use
`pointer-events: stroke`:

```css
.edge-hitarea {
    pointer-events: stroke;
}
```

Midpoint insert handles must be rendered **after** the label badge `<g>` in SVG order (SVG z-order is render order):

```
<polyline class="edge-hitarea" .../>
<polyline class="edge-line" .../>
<polygon  class="edge-arrow" .../>
<g class="edge-label">  ← badge </g>
<circle   class="midpoint-handle" .../>   ← always after badge
```

Midpoint handles appear on hover; existing waypoint knobs are hidden by default and revealed on hover:

```css
.midpoint-handle {
    opacity: 0;
    pointer-events: none;
}

.polyline-edge:hover
.midpoint-handle {
    opacity: 1;
    pointer-events: all;
}

.waypoint-handle {
    opacity: 0;
    pointer-events: none;
}

.polyline-edge:hover
.waypoint-handle {
    opacity: 1;
    pointer-events: all;
}
```

### 6.12 Placement (ELK)

The algorithm select next to the **Auto-layout** button chooses how boxes are *placed*. It does not affect how edges are
drawn — that is §6.13, and it runs the same way whatever put the boxes where they are. The algorithms are a starting
point; the user is expected to rearrange boxes by hand afterwards to cluster a domain or pull edges apart, and nothing
moves a box back.

The wrapper lives in `composables/useElkLayout.js`:

```js
computeElkLayout(nodes, edges, dimensions, algorithm = 'force', options = {})
  → Promise<{ nodes: {[nodeId]: {x, y}} }>
```

`options.direction` is `'LR'` or `'TB'` (layered only). The ELK instance (`new ELK()`) is module-level.

| ID        | ELK algorithm           | Best for                                  |
|-----------|-------------------------|-------------------------------------------|
| `force`   | `force`, 200 iterations | Cyclic graphs; balanced, organic spread   |
| `layered` | `layered`               | Flow-shaped schemas; clear left-to-right  |
| `stress`  | `stress`                | Small graphs where edge lengths matter    |
| `tree`    | `mrtree` DFS            | Pure tree structures                      |

**Spacing has to hold the relationship badges.** A badge sits along the run between two boxes and is as long along that
run as it is wide, so the default 80 px left a ten-character relationship type nowhere to go and it overflowed into the
boxes — most visibly on tree layouts, where a parent and child are one gap apart. `nodeSpacingFor` therefore derives
`elk.spacing.nodeNode` as `max(80, widestBadge + 60)` for the three position-only algorithms, and `layerGapFor` does
the same for the layered layer gap.

The layered configuration asks for `elk.edgeRouting: ORTHOGONAL` and declares one port per edge even though its routes
are discarded. Both settings change how much room ELK leaves between layers and between nodes, which is what makes the
arrangement pleasant to route through afterwards. The layer gap is `max(160, widestBadge + 60)`, mirroring
`PolylineEdge`'s `labelBgWidth`.

Other notable options: `NETWORK_SIMPLEX` layering, `GREEDY` cycle breaking, `LAYER_SWEEP` crossing minimisation,
`BRANDES_KOEPF` node placement with `BALANCED` alignment, `spacing.edgeEdge` 24 (ELK's default 10 is thinner than a
badge), `separateConnectedComponents` true.

`buildLayoutGraph()` derives ELK's input from `flowNodes` / `flowEdges` — the *rendered* graph — not from
`view.labels` / `view.relationshipTypes`. Three things follow:

- In Boxes mode `flowEdges` remaps relationship edges onto GroupNode ids. Building from `view.*` produced waypoint keys
  no rendered edge ever looked up, so routes silently vanished.
- Inheritance edges are included, so Edges mode places and routes them like everything else.
- A GroupNode and its children are never both submitted. A group's position is *derived* from its children's bounds
  (§6.9), so placing the two independently would only produce overlap the next recompute undoes. Only top-level shapes
  go in, and `applyLayoutPositions()` moves a group by translating its children. There is deliberately no nested
  `children` and no `elk.hierarchyHandling`. Because children are not placed, a group keeps whatever internal
  arrangement it had; the box just grows to enclose them.

`runAutoLayout` bails with a console warning if any node in the set has no measured size — see §6.13 on why routing
cannot proceed without measurements either.

Self-loops are stripped before submission and placed entirely by `PolylineEdge` (§8.2).

---

### 6.13 Edge Routing

`composables/useOrthogonalRouter.js` routes every edge, over whatever positions the canvas currently holds:

```js
routeEdges(boxes, edges, overrides = {})
  → { [edgeId]: Array<{x, y}> }      // bend points; endpoints excluded
```

It is a pure function over rectangles, unit-tested in `test/orthogonalRouter.test.js` (`npm test`). Self-loops and
edges with an unknown endpoint are skipped.

Two phases, which is how the established orthogonal routers are built:

**Phase A — topology.** A* over an orthogonal visibility graph. Grid lines sit on each inflated box's boundary and
centre, on every allocated attachment point, down the middle of every wide gap, and on one corridor outside all the
content so a route can always escape around everything. That keeps the grid at O(nodes) lines per axis rather than one
line per edge, which is what makes a 137-edge view affordable — such a view routes in single-digit milliseconds.
Blocked-segment flags depend only on the boxes, so they are computed once and read by every search. Edges are routed in
id order so the drawing is reproducible.

Cost is path length, `bendCost` per corner, `earlyTurnBias` per pixel of *lateness* of each corner, and `reuseCost` for
a segment an earlier route already took.

`earlyTurnBias` is what keeps a route stable while a box is dragged, and it is worth understanding because the obvious
formulations do not work. A one-bend route between two boxes can put its corner at either corner of their bounding box:
next to the source, or next to the target. Both cost exactly the same — one bend, identical Manhattan length — so the
winner was decided by heap order, and a single grid change under a drag flipped it, snapping the route across the whole
corridor and taking its badge with it. Biasing toward the middle of the gap does not settle it, because the two
candidates are equidistant from the middle by construction. Neither does measuring lateness along the axis of the new
direction, for the same symmetry reason. Lateness is therefore measured on the **source stub's own axis**, where the two
are not symmetric: turning beside the source scores zero, turning beside the target scores the whole gap. The result is
that every route leaving a side turns at that side's stub line, which also means two different pairs meeting one box
turn at the same level rather than at unrelated ones.

**Ports.** Before anything is routed, `allocatePorts` hands every edge on a box side its own attachment coordinate, at
a uniform `laneGap` pitch centred on the side. Pairs are ordered by where the other box lies along the side's axis (the
rule §6.14 uses, because that ordering is what stops edges sharing a side from crossing) and each pair gets a contiguous
run of slots, one per member. Without this each pair centred its lanes on the middle of the side, so two different pairs
meeting the same side attached at the same point and left the box on top of each other. Crowding shrinks the pitch
rather than pushing points past the corners. The allocated coordinates are added to the grid, since a search starts on
one.

**Phase B — lanes.** Edges between the same pair of boxes share one corridor and differ only by lane. This is not an
optimisation: routing them independently let an antiparallel pair turn at opposite ends of the gap, drawing an X that no
lane assignment could undo. So one *lead* path is searched per node pair, and its siblings are copies offset sideways by
`laneGap`, which lands them on the slots allocated above.

The offset is always computed in the lead path's orientation and the result reversed afterwards for an edge that runs
the other way. Measuring from each edge's own direction of travel puts an edge and its reverse partner on the same
geometric side, and they cross; offsetting in one orientation makes them properly nested parallel curves, which cannot.

`clampToBorder` keeps the offset endpoints on their own border and re-corners the adjoining segment.

A straight port-to-port edge comes back from the search with no interior points, which would lose the attachment
offsets, so `midBends` synthesises two. They sit at a third and two thirds of the run, not both at the midpoint:
coincident points divide the run into two halves, and since the renderer centres the badge on whichever segment holds
the middle of the route, the badge would centre on a half-run and land hard against a box.

There is deliberately **no** separate nudge pass over individual segments. Attachment points are allocated per side and
the reuse penalty pushes unrelated routes onto neighbouring corridors, so there is nothing left to separate — and a pass
that moved individual segments would move one member of a pair and not the other, which destroyed the symmetry of a
pair's two routes.

```
clearance      18    how far a route stays from a box
laneGap        20    lane separation and attachment-point pitch; above the 18 px badge height
bendCost       60    px-equivalent cost of a corner
earlyTurnBias  0.08  per-pixel cost of turning late rather than early
reuseCost      120   cost of reusing a segment an earlier route took
borderInset    10    how far an attachment point stays from a corner
```

**Rounding.** Ports and stubs are rounded to integers, and `squash()` forces sub-pixel steps onto an axis. An odd box
height would otherwise put a port half a pixel off its own stub, and that step reads as a separate segment running the
other way — which the lane phase then shifts along the wrong axis, breaking the corner it shares with its neighbour.

**What the router cannot do.** Crossings that the *placement* forces are not removable by routing. Boxes in a single row
with a hub in the middle is the standard example: reaching the far peer means tunnelling past the near one, and the
detour has to cross something. This is why the context menu places newly added peers on a ring around the node they came
from (`placeAroundAnchor`) instead of using the default grid-probe placement.

**When it runs.** `SchemaGraph.requestRouting()` is called by everything that moves a box: a layout run, a node
drag-stop, a label added or removed, and a hierarchy-mode switch. A request is *held* until every box has a measured
size — a freshly added label has none until Vue Flow's `ResizeObserver` fires, and routing against a partial set would
drop every edge touching it — and `onNodesChange` retries the held request as measurements arrive. The label-add path
also refits the viewport, since ring-placed peers usually land off-screen.

A view loaded from disk keeps its stored routes so hand-placed bends survive; a view that has never been routed gets one
pass once its nodes are measured (`routeOnceIfUnrouted`).

---

### 6.14 Connection Points

`composables/useConnectionPoints.js` assigns an attachment point to every edge end that has no route of its own. Since
the router (§6.13) gives every edge a route and its own attachment point, this only governs the window before a view's
first routing pass and the case where a user has deleted an edge's bends. `projectOntoBorder`, exported from the same
module, is the part both edge components use on every routed edge.

`computeAnchors(nodeGeom, edges)` is called once in the `flowEdges` computed, where it has full-graph visibility, and
stamps `edge.data.sourceAnchor` / `targetAnchor`. It works in three steps:

1. **Side.** `pickSide(cx, cy, w, h, px, py)` returns which side a ray toward the other endpoint exits through. A
   near-zero delta on one axis yields `Infinity` for that axis's `t`, so it cannot wrongly win as the smaller value.
   The router picks sides the same way, so a routed and an unrouted edge leave from the same side.
2. **Order.** Edges landing on the same side are sorted by the other endpoint's position projected onto that side's
   axis. Sorting before spreading is what stops edges sharing a side from crossing each other.
3. **Spread.** Each edge gets `frac = band.lo + (band.hi - band.lo) × (i + 1) / (n + 1)` along the side.

The `(i+1)/(n+1)` spread reproduces the sensible cases of the fixed three-slot scheme it replaced — one edge lands mid-
side, three land at roughly quarter points — while giving a fourth and fifth edge their own points instead of collapsing
them onto a shared one.

```
Nominal band  0.04 … 0.96   (inset so an anchor never lands on a corner)
Widest band   0.02 … 0.98   (used only when the nominal cannot hold MIN_SEP_PX)
MIN_SEP_PX    14
```

`fitBand()` falls back to the widest band when the nominal one cannot keep anchors 14 px apart. Past that the spacing
simply degrades: crowding is not hidden by collapsing edges onto one point, because on a hand-placed node it is a
legitimate signal that the node carries more edges than its side can show.

**Self-loop reservation.** `PolylineEdge.loopWaypointsForSide` attaches a loop a quarter of the box width in from the
right edge — `frac 0.75` — on both the top and bottom sides. Each self-loop therefore reserves the band `0.62 … 0.88`
on those two sides, and other edges landing there are spread across `0.04 … 0.58` only. Multiple self-loops share the
one reservation; stacking them apart is `selfLoopIndex`'s job (§6.3).

`resolveAnchor(geom, anchor)` turns a `{side, frac}` anchor into absolute coordinates. It still accepts the older
`{side, point}` form (`1|2|3` for 25/50/75%) so an anchor from an earlier build resolves rather than collapsing to the
box centre.

`projectOntoBorder(geom, point)` is exported from the same module: it lands a point on the border perpendicular to the
side it faces, clamped 4 px in from the corners. Both edge components use it for routed edges.

**Canvas background depth:** `SchemaGraph` applies `background: var(--bg-elevated)` to both `.vue-flow` and
`.vue-flow__background` via `:deep()` scoped CSS. This makes the canvas one step lighter than the side panels (
`--bg-surface`), creating a visual lift that separates the work surface from the chrome.

---

## 7. Node Components

### 7.1 LabelNode.vue

Used for individual entity nodes in all hierarchy modes.

```
┌──────────────────────────────────────────┐
│  ████  NodeName    [ENTITY]  ┊   1.2M    │  ← node-header
├──────────────────────────────────────────┤
│  [Status] [Active]                       │  ← tag-chips (if any TAGs absorbed)
├──────────────────────────────────────────┤
│  * id                                    │  ← node-props
│  * name                                  │    (only if displayProperties set)
└──────────────────────────────────────────┘
```

- Left border: 4px solid accent (blue-violet by default, or overridden by `label.color`)
- If `label.color` set: full border 1.5px in that colour (no accent left strip)
- If `role === 'TAG'` (standalone): dashed border, violet tint
- Text colour adapts to background luminance (see §7.3)

**TAG chips** — when absorbed TAGs are associated with this node (see §6.2), a `<div class="tag-chips">` row is rendered
between the header and the properties. Each chip is a `<span class="tag-chip">` with the TAG label name. On coloured
nodes the chip background adapts to the node's background luminance.

Invisible `<Handle>` elements on all four sides allow edges to attach from any direction (
`opacity: 0; pointer-events: none`).

### 7.2 GroupNode.vue

Used only in **Boxes** hierarchy mode, for parent labels.

Structurally similar to `LabelNode` but:

- `width: 100%; height: 100%` — sized entirely by Vue Flow (set from the computed group size)
- No fixed left border stripe — full border using `label.color` or default
- Border colour for very dark colours is lightened (§7.3)
- `display: flex; flex-direction: column` so child nodes float above it

### 7.3 Colour Adaption

Both components apply the same luminance formula:

```
lum = 0.299 × R + 0.587 × G + 0.114 × B      (ITU-R BT.601)
      where R, G, B ∈ [0, 1]

lum > 0.5  →  dark text (#111827), muted (#4b5563), dark separator
lum ≤ 0.5  →  light text (#f3f4f6), muted (#9ca3af), light separator
```

`GroupNode` additionally corrects very dark border colours (luminance < 0.18) by mixing toward white:

```
mix = 0.6
corrected_channel = channel × (1 - mix) + 255 × mix
```

---

## 8. Edge Components

### 8.1 PolylineEdge.vue — Rendering Pipeline

`PolylineEdge.vue` renders relationship type edges as sequences of straight line segments (entirely in SVG). The
pipeline has seven stages:

```
Stage 1  Node geometry          centres + dimensions from Vue Flow
Stage 2  Virtual waypoints      auto-generated for parallel pairs (no user waypoints yet)
Stage 3  allPoints              full ordered sequence: start, [waypoints], end
Stage 4  Endpoint resolution    adjacent bend projected onto the border, else the shared anchor
Stage 5  Arrowhead polygon      triangle computed from the tip + penultimate point
Stage 6  Label placement        midpoint of the flow-aligned segment, rotated to its angle
```

---

#### Stage 1 — Node Geometry

`nodeGeometry` resolves both endpoint nodes from Vue Flow via `findNode()`. For each node it reads:

| Source      | Width                   | Height                   |
|-------------|-------------------------|--------------------------|
| `GroupNode` | `node.data.groupWidth`  | `node.data.groupHeight`  |
| `LabelNode` | `node.dimensions.width` | `node.dimensions.height` |

`GroupNode` dimensions are pre-computed by `SchemaGraph` and stored in `node.data` because they are set as a CSS `style`
string — Vue Flow does not measure them the same way it measures `LabelNode`.

If either dimension is missing (node not yet measured), `nodeGeometry` returns `null` and the edge falls back to the raw
`sourceX/sourceY/targetX/targetY` provided by Vue Flow. **This is a known source of flicker on first render.**

```
scx = node.position.x + sw / 2     (source centre X)
scy = node.position.y + sh / 2     (source centre Y)
tcx = node.position.x + tw / 2     (target centre X)
tcy = node.position.y + th / 2     (target centre Y)
```

---

#### Stage 2 — Virtual Waypoints (Parallel Edges)

`virtualWaypoints` computes two points at ⅓ and ⅔ along the centre-to-centre axis, both displaced perpendicularly by
`parallelOffset`:

```
dx = tcx − scx,   dy = tcy − scy,   len = √(dx²+dy²)

perpendicular (right-hand, y-axis down):
  px = +dy / len
  py = −dx / len

wp1 = (scx + dx/3  + px×offset,  scy + dy/3  + py×offset)
wp2 = (scx + dx×⅔ + px×offset,  scy + dy×⅔ + py×offset)
```

Virtual waypoints are **ignored once the user has placed manual waypoints** on the same edge.

---

#### Stage 3 — allPoints Assembly

```
if user waypoints present:     [start, ...userWaypoints, end]
else if virtualWaypoints:      [start, wp1, wp2, end]
else:                          [start, end]
```

`start` and `end` are the border intersection points (Stage 4).

---

#### Stage 4 — Endpoint Resolution

Every non-self-loop lands on its node border perpendicular to the side it faces. Two sources, in precedence order:

1. **Its own bends** (`projectedEndpoints`). When the edge has waypoints — from the router or from the user dragging a
   bend — the adjacent waypoint is projected onto the facing border with `projectOntoBorder` (§6.14). For a routed edge
   this reproduces the attachment point the router chose, which is why it never has to be stored (§6.13).
2. **The shared anchor** (`resolvedAnchors`). With no waypoints, the `{side, frac}` anchor `SchemaGraph.vue` assigned
   the edge is resolved against the node box (§6.14).

If neither is available yet — the anchors are recomputed asynchronously as `flowEdges` re-evaluates — the endpoints fall
back to the box centres rather than to nothing.

Self-loops take neither path: they derive their attachment faces from their own waypoint rectangle (§8.2).

Because the approach is perpendicular and the tip lands exactly on the border, there is **no line shortening**. The
arrowhead body extends backwards from the tip, so it sits wholly outside the node's HTML element even though Vue Flow
renders that element above the SVG layer.

---

#### Stage 5 — Arrowhead

The arrowhead is a plain `<polygon>` (no SVG `<marker>`, which can lose its reference on re-render):

```
tip   = allPoints[last]
prev  = allPoints[last−1]

size  = 10 px
theta = 36° (π/5)   →  half-angle of the arrowhead cone

left  base point:  tip − size × (nx·cos θ + ny·sin θ,  ny·cos θ − nx·sin θ)
right base point:  tip − size × (nx·cos θ − ny·sin θ,  ny·cos θ + nx·sin θ)
```

---

#### Stage 6 — Label Placement

Placement lives in `composables/useEdgeLabel.js` — `chooseLabelSegment` and `labelAnchor` — so its rules can be unit
tested (`test/edgeLabel.test.js`). `PolylineEdge` supplies the points, the badge width and the sibling position, and
derives `labelAngle` from the chosen segment.

An orthogonal route's channel run crosses the gap perpendicular to the flow, so placing the badge there would stand
every label on its end. The flow axis is read from the route itself: the first segment always leaves the source along
it. Among the segments with that orientation the badge takes the one holding the **middle of the route by path
length**.

```
first segment horizontal  →  flow-aligned segment holding the route's midpoint
first segment vertical    →  same, on the vertical runs
otherwise (no bends, or user-placed diagonal bends)
                          →  middle segment by index, as before
```

Middle-of-the-route rather than longest-segment because it is the part furthest from both boxes: on the FeatureItem
reference view the longest-segment rule left a badge flush against a node (0 px clearance) where this rule keeps 7 px.
It is *not* what makes the badge stable under a drag — that is `earlyTurnBias` in §6.13; a badge follows its route, so
an unstable route moved the badge whichever segment rule was in force.

Two details that are easy to get wrong:

- **Collinear legs are one run.** A straight route carries synthesised bends only to encode its attachment points
  (§6.13). Measured as separate segments those thirds are far shorter than a badge, so consecutive collinear segments
  are coalesced before any of them is considered.
- **A badge that fits nowhere along the flow moves off it.** When no flow-aligned run can hold the badge, it goes on the
  longest segment of any orientation that can. On a top-down layout that is a horizontal leg, where the label also reads
  upright. Only if nothing fits at all does it fall back to the flow-aligned run nearest the middle.

Deriving this from the edge's own geometry rather than from injected state is deliberate: the offscreen graphs used for
PNG export (§5.3) are separate component instances, and anything session-scoped would place their labels differently
from the canvas the user is looking at.

`labelPos` centres the badge on that segment. Edges joining the same pair of labels run one lane apart, which is barely
more than a badge is thick, so their badges are additionally spread *along* the run — symmetrically about the centre, by
`labelBgWidth + BADGE_GAP` per step, so the group still reads as centred rather than each badge sitting at its own
arbitrary fraction. The spread is clamped by `BADGE_MARGIN` to keep every badge inside its own segment.

The offset direction is canonicalised to the geometrically lower end of the segment rather than taken from the
direction of travel: an edge and its reverse partner traverse their runs in opposite directions, so an offset from each
one's own start would move both to the same physical point.

`siblingIndex` / `siblingCount` come from `SchemaGraph`'s parallel-edge grouping and count only the edges the router
pairs up, excluding self-loops.

The label is rendered as an SVG `<g>` with `rotate(angle)` clamped to `(−90°, 90°]` so text never appears upside-down —
on a flow-aligned segment that means upright under LR and rotated under TB. An opaque background `<rect>`
(`width = label.length × 7.5 + 12 px, height = 18 px`) visually breaks the polyline at the label position.

---

#### Full Pipeline Diagram

```
                 Vue Flow node objects
                        │
                  nodeGeometry
                        │
         ┌──────────────┴──────────────┐
         │                             │
   virtualWaypoints              waypoints
   (parallel offset,              (ELK route or user bends,
    1/3 and 2/3 points)            from injected localWaypoints)
         │                             │
         └──────────────┬──────────────┘
                        │
                   allPoints
        [endpoint(start), ...wps, endpoint(end)]
         endpoint = projectOntoBorder(box, adjacent wp)
                    else resolveAnchor(box, anchor)
                        │
                 /              \
        visible polyline      arrowhead polygon
                 \              /   (tip flush on the border)
                  SVG rendered
                        │
                  labelSegment (longest flow-aligned segment)
                  labelPos / labelAngle (clamped to ±90°)
                        │
                  SVG label + background rect
```

---

### 8.2 Self-Loop Rendering

When `source === target`, `PolylineEdge` enters self-loop mode. `loopWaypointsForSide()` generates **four waypoints**
forming a rectangular path around one side of the node.

**Waypoint layout for a right-side loop:**

```
     WP1 ──────────────── WP2
      │                    │
      │   ┌─ NodeName ─┐   │   ← reltype label rendered at WP2→WP3 midpoint, rotated 90°
      │   │            │   │
      │   └────────────┘   │
     WP4 ──────────────── WP3
```

For **right/left** sides the label is rotated 90°, so its visual horizontal extent is `lbh` (badge height, ≈ 18 px) and
its vertical extent is `effectiveLbw` (badge width). Gap sizes are computed from the shared label-width value:

```
effectiveLbw = sharedSelfLoopLbw ?? labelBgWidth   // max lbw across all co-located self-loops
GAP_V  = max(20, effectiveLbw / 2 − nodeHalfHeight + STUB)
GAP_H  = 20 + stackIndex × (lbh + 10)              // constant 28 px increment per slot
far leg x (right): cx + nodeHalfWidth + GAP_H + effectiveLbw / 2
STUB   = 20
```

Using `effectiveLbw` (the same value for all loops on the node) ensures `GAP_V` is identical across loops, so the top
and bottom horizontal stub lines are colinear and render as a single merged line. The stacking increment
`lbh + 10 = 28 px`
is constant, giving a 10 px gap between adjacent rotated badge edges — matching the gap used for top/bottom loops.

For **top/bottom** sides the label is not rotated. `GAP_H` (horizontal clearance beyond the node width) is computed per
edge from its own `lbw`, but for typical label lengths this value is floored at 20 px for all loops, so the vertical
side lines are colinear and merge naturally. The stacking increment is also `lbh + 10`.

**Dragging** — individual waypoint handles are hidden for self-loops. The user drags the loop by its reltype badge. On
pointer-up, `nearestSide()` determines which side the badge was released over, then regenerates all four waypoints for
that side using the loop's `selfLoopIndex` as the slot, so co-located loops dragged to the same side stack correctly.

---

### 8.3 InheritanceEdge.vue

Renders `extends` hierarchy edges as dashed polylines with a UML hollow-triangle arrowhead at the parent end. Used only
in **Edges** hierarchy mode.

```
  Child ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ △ Parent
```

Inheritance edges are routed like every other edge (§6.13) — hence a `<polyline>` rather than a `<line>`. Endpoint resolution follows the same precedence as
`PolylineEdge` (§8.1 Stage 4): `projectOntoBorder` against the adjacent bend when the edge has waypoints, otherwise the
shared `{side, frac}` anchor, otherwise box centres. The component injects `localWaypoints` read-only — bends are never
user-editable here, because an inheritance edge is structural and is only ever routed by the layout.

The arrowhead is computed from the **final** segment, so it points correctly on a bent route. Its tip sits at the node
border with no inward trim. Half-angle 30° for a slimmer UML style. Stroke: `stroke-dasharray="6 4"`.

The component guards on `v-if="nodeGeometry"` — the edge is not rendered until both nodes are measured.

---

## 9. CSS Architecture

### 9.1 File Layout

All paths below are relative to `app/src/main/frontend/src/`.

| File                                 | Scope                                                                                                            |
|--------------------------------------|------------------------------------------------------------------------------------------------------------------|
| `style.css`                          | Global: resets, custom properties, shared classes, Vue Flow overrides, `html.page-scrollable` scrolling override |
| `LabelNode.vue <style scoped>`       | Node box styles, TAG chip styles                                                                                 |
| `GroupNode.vue <style scoped>`       | Group container styles                                                                                           |
| `PolylineEdge.vue <style scoped>`    | Edge SVG styles                                                                                                  |
| `InheritanceEdge.vue <style scoped>` | Dashed edge styles                                                                                               |
| `MetadataView.vue <style scoped>`    | Two-panel metadata layout                                                                                        |
| `CanvasView.vue <style scoped>`      | Flex layout for the four panels                                                                                  |
| `ViewListPanel.vue <style scoped>`   | View list sidebar                                                                                                |
| `EntityPicker.vue <style scoped>`    | Draggable entity picker sidebar                                                                                  |
| `AnnotationPanel.vue <style scoped>` | Entity annotation editor panel                                                                                   |
| `App.vue <style scoped>`             | Topbar and app shell                                                                                             |
| `GenerateView.vue <style scoped>`    | Generate page layout, view cards, image preview, directive row                                                   |

No CSS framework is active. Do not add one without confirmation. If new components are needed, **Tailwind CSS v4** is
the agreed direction (its `@theme {}` block maps onto the existing CSS variable approach).

**`html.page-scrollable` override** — the Generate view adds this class to `<html>` on mount and removes it on unmount.
It breaks the fixed-height chain that the rest of the app relies on (canvas needs `overflow: hidden`; generate needs
browser-level scrolling):

```css
html.page-scrollable,
html.page-scrollable body,
html.page-scrollable #app {
    height: auto;
    min-height: 100%;
}

html.page-scrollable .app-shell {
    height: auto;
    min-height: 100%;
}

html.page-scrollable .app-content {
    overflow: visible;
}
```

### 9.2 Custom Property System

All colours, spacing, and typography are defined as CSS custom properties on `:root` (light) and overridden on
`[data-theme="dark"]`.

**Backgrounds:**

| Variable        | Light     | Dark      |
|-----------------|-----------|-----------|
| `--bg-base`     | `#ffffff` | `#0d1117` |
| `--bg-surface`  | `#f6f8fa` | `#161b22` |
| `--bg-elevated` | `#e4e9ef` | `#21262d` |
| `--bg-hover`    | `#e4e9ef` | `#21262d` |
| `--bg-active`   | `#d0d7de` | `#2d333b` |

**Text:**

| Variable           | Light     | Dark      |
|--------------------|-----------|-----------|
| `--text-primary`   | `#1f2328` | `#e6edf3` |
| `--text-secondary` | `#42484e` | `#8d96a0` |
| `--text-muted`     | `#6e7781` | `#656d76` |

**Accent (Neo4j teal):**

| Variable          | Light                   | Dark                     |
|-------------------|-------------------------|--------------------------|
| `--accent`        | `#0A6190`               | `#00CDD7`                |
| `--accent-bright` | `#1589c3`               | `#a5b4fc`                |
| `--accent-dim`    | `rgba(26,143,195,0.15)` | `rgba(129,140,248,0.15)` |

**Secondary palettes:**

| Variable                                      | Usage                    |
|-----------------------------------------------|--------------------------|
| `--amber`, `--amber-dim`, `--amber-border`    | warnings, caution states |
| `--violet`, `--violet-dim`, `--violet-border` | TAG role badges          |
| `--danger`, `--danger-dim`                    | destructive actions      |

**Typography:**

| Variable      | Value                                                     |
|---------------|-----------------------------------------------------------|
| `--font-sans` | system-ui, -apple-system, Segoe UI, sans-serif            |
| `--font-mono` | 'JetBrains Mono', 'Cascadia Code', 'Fira Code', monospace |

### 9.3 Theme Switching

```
App.vue  toggleTheme()
  │
  ├── document.documentElement.dataset.theme = 'dark' | 'light'
  │     → CSS [data-theme="dark"] selector activates
  │
  └── localStorage['skemadok-theme'] = value
        → read on next mount, defaults to 'dark'
```

PrimeVue picks up the same selector because `darkModeSelector` is configured to match it in `main.js`.

### 9.4 Vue Flow Overrides

Vue Flow ships with its own stylesheet. `style.css` overrides the relevant parts to match the theme:

```css
.vue-flow → background:
var

(
--bg-base

)
.vue-flow__controls → themed background, border, rounded
.vue-flow__controls-button → themed text and hover colours
.vue-flow__selection → accent-dim fill, accent border
.vue-flow__background → matches --bg-base
```

---

## 10. Number Formatting

All node and relationship counts are formatted by `utils/format.js`:

```
n < 1 000                    → "842"    exact
1 000 ≤ n < 10 000           → "1.2k"   one decimal
10 000 ≤ n < 999 500         → "42k"    integer
999 500 ≤ n < 10 000 000     → "1M"     promotes unit cleanly
10 000 000 ≤ n < 999 500 000 → "10M" / "100M"
n ≥ 999 500 000              → "1.5B"   etc.
```

The upper boundary of each integer band is `999 500` (not `1 000 000`) to prevent `Math.round` overflowing into the next
unit (`999 999 → 1000k` would be wrong).

The raw number is always available on the element's `title` attribute for hover.

`formatCount` is imported by: `LabelNode.vue`, `GroupNode.vue`, `MetadataView.vue`, `ViewListPanel.vue`,
`AnnotationPanel.vue`.
