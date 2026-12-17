# SkemaDok: UI Architecture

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
    - 6.6 Vue Flow store access and viewport bounds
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
    - 8.1 PolylineEdge: Rendering Pipeline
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
| `@vue-flow/controls`   | 1.1     | Zoom, pan and framing controls                        |
| `primevue`             | 4.5     | UI component library (inputs, tables, listboxes)      |
| `@primeuix/themes`     | 2.0     | PrimeVue theming (Lara base + Neo4j override)         |
| `primeicons`           | 7.0     | Icon set                                              |
| `html-to-image`        | 1.11    | Off-screen canvas capture to PNG data URL             |
| `elkjs`                | 0.11    | Eclipse Layout Kernel (pure-JS port). All auto-layout |
| `vite`                 | 8.0     | Build tool and dev server                             |
| `@vitejs/plugin-vue`   | 6.0     | Vue SFC transform                                     |

`npm test` runs the pure-function unit tests under `test/` with `node --test`. There is no browser test runner.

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

The document is the literal `skemadok/2.0` shape described in
[architecture.md](architecture.md#3-the-schema-document). Components read and write the nested paths directly, for
example `label.statistics.nodeCount`, `label.classification.parent`, `label.annotations.description` and
`property.statistics.distinctCount`. Components use the current model only. The backend converts a 1.0 file before GET responds, so the frontend never reads a 1.0 document.

Constraints and indexes are root arrays. Composite constraint data is looked up through `utils/constraints.js` by
entity kind and name, not read from a per-label copy. Colour and displayed-property changes go through
`utils/display.js`, and annotation edits through `utils/annotations.js`, so each nested write path has one owner.

```
useSchemaStore()
│
├── State
│   ├── document        full current SchemaDocument object
│   ├── loading         boolean, true while fetch in progress
│   ├── error           string | null
│   └── dirty           true when unsaved changes exist
│
├── Computed
│   ├── labels          document.nodeLabels ?? []
│   ├── relationshipTypes  document.relationshipTypes ?? []
│   ├── views           document.views ?? []
│   ├── constraints     document.constraints ?? []
│   └── indexes         document.indexes ?? []
│
└── Actions
    ├── loadSchema()     GET /schema → set document, dirty = false
    ├── saveSchema()     PUT /schema with the full document and $schema → dirty = false
    ├── reloadSchema()   calls loadSchema() (re-reads from disk, discards local changes)
    └── markEdited()     sets dirty = true
```

`saveSchema()` pins `$schema: skemadok/2.0`. The marker is not an editable field. Save is explicit: there is no
autosave and no background write. The server encodes the whole document to a sibling temporary file and replaces the
target atomically, so a failed save leaves the previous file intact.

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

All annotation edits (descriptions, colours, data sources, etc.) mutate the Pinia `document` object in place. No API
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
with inline `<InputText>` cells. Descriptions and data sources read `annotations` on the entity or property, and
property facts come from `property.statistics`. A relationship family block renders only when `pattern` is non-null, and
its parameter names and meanings live under `pattern.parameters[].annotations`. The same block shows a hint with the
collector flag `--group-exempt <BASE>` to keep the family's variants separate on the next collection. A node label and
a relationship type with the same name are separate list entries, and the detail panel resolves the selected entry by
its kind.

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

**Role-owned fields:** The role selects which classification fields the panel offers. `HIERARCHY` shows
**Subtype of** (`classification.parent`) and a **Clear parent** action. `TAG` shows **Tagged entities**
(`classification.taggedEntities`, multi-select) and **Clear entities**. `ENTITY` shows neither. Changing role runs
`setLabelRole` from `utils/labelClassification.js`. Fields the new role cannot use are cleared, and entering a role
starts with its own field empty, so stale JSON state cannot reappear as a choice the user never made.
Re-selecting the current role leaves its field alone. Clear controls mutate the nested classification fields through
the annotation panel. The save handlers take the value the control emits, not a template ref, so clearing a list is
persisted reliably.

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

**Automatic layout on membership change.** Adding or removing a label or a relationship type runs the layered layout
again (see §6.12). The context menu's **Add Connected…** entries use the same path, so a peer added from the menu
lands in the same arrangement as one added from the picker. The viewport reframes when the layout finishes.

**Node context menu.** Besides **Delete**, the menu offers three add actions:

- **Add Related Relationships** adds missing relationship types that have both endpoint labels in the view.
- **Add All Connected** adds every relationship type that touches the node, every label on either end of those
  connections (any role), every TAG whose `taggedEntities` contains the node, and its direct hierarchy neighbours
  (children whose `parent` is the node, plus the node's own parent). Nothing cascades past the clicked node. The item
  is disabled when there is nothing to add.
- **Add Connected…** lists the ENTITY peers by relationship type, with an add-all entry and one entry per peer.

---

### 5.3 GenerateView (`/generate`)

Full-page scrollable view that provides a live preview of generated documentation and lets the user copy sections or
download the full document as a single file.

**Format selector**. Four output formats:

| ID         | Label    | Notes                                                           |
|------------|----------|-----------------------------------------------------------------|
| `asciidoc` | AsciiDoc | Renders with Asciidoctor. Converts to HTML or PDF               |
| `markdown` | Markdown | GitHub-flavoured. Confluence/Notion compatible                  |
| `html`     | HTML     | Self-contained file. Open in browser or import into Google Docs |
| `docx`     | DOCX     | Microsoft Word / Google Docs                                    |

**Options**. Two checkboxes:

- *Include data source*. Adds a data-source column to property tables
- *Capture in light mode*. Renders diagram images with a light background regardless of the active UI theme

**Download button**. Sends `POST /api/generate/download` with the full document, format, and view images (PNG data
URLs). The server assembles the output package (a zip for AsciiDoc/Markdown containing the document + `views/` PNG
directory. A self-contained `.html` or `.docx` otherwise) and returns a binary download.

**Preview sections** (AsciiDoc and Markdown only). Loaded from `POST /api/generate/preview`, which returns a JSON
object with string fields:

- `views`. Array of per-view objects (name, rendered text)
- `labelsBlock`. Full Node Labels section as a single string
- `relationsBlock`. Relationship Types section
- `constraintsIndexes`. Constraints & Indexes section

Each section is expandable (`<details>`) with a pre-formatted `<pre>` block and a copy-to-clipboard button.

**Views section**. Each view is rendered as a card:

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

**Image capture**. The view mounts one offscreen `SchemaGraph` instance per view (positioned far left via
`position: fixed; left: -10000px`). Vue Flow's `ResizeObserver` fires for off-screen fixed elements, so layout is
computed normally. After a 1.5 s warmup (`setTimeout`), `captureAllImages()` iterates through all views and calls
`captureContainerAsPng(el, theme)` from `utils/captureView.js`. The `captureLight` option is re-applied on toggle
without remounting.

**Scrolling**. The Generate route toggles `page-scrollable` on `<html>` via `onMounted`/`onUnmounted`. This breaks the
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

Vue Flow accepts two arrays: `nodes` and `edges`. These are computed properties in `SchemaGraph.vue`. They are rebuilt
whenever the view changes or layout state changes.

### 6.2 TAG Chip Absorption

Labels with `role === 'TAG'` that have a `parentEntity` annotation and whose parent is present in the current view are
rendered as chips *inside* the parent node rather than as standalone graph nodes.

```
SchemaGraph computes two derived maps when building nodes:

absorbedTags (Set<string>)
  - names of TAGs that have a parentEntity in the current view's label list

chipTagsByEntity (Map<string, string[]>)
  - parentEntity → [TAG names to render as chips]
```

Absorbed TAGs are excluded from the `labels` array passed to Vue Flow, so no standalone node is created for them. Each
parent `LabelNode` or `GroupNode` receives a `chipTags` array via `node.data`. `LabelNode.vue` renders these as coloured
chips in a `<div class="tag-chips">` row above the property list.

The chip row is only visible when `chipTags.length > 0`.

---

### 6.3 Self-Loop Layout

When a relationship type has the same label at both start and end, `SchemaGraph` detects it as a self-loop. A
hierarchical layout submits the self-loop to ELK with two ports, one on the flow side and one on the perpendicular
side. ELK routes the loop around a corner of the box and reserves room for it next to the node (§6.12).
`PolylineEdge` draws the stored route with the same rounded polyline as any other edge.

An older view, or a loop the user has dragged, has no routed waypoints. Then `PolylineEdge` places the loop itself
and gives it a `selfLoopIndex` (0-based position within the edge group for that node). All auto-placed loops appear on
the **right** side of the node. Each successive slot is pushed `lbh + 10 = 28 px` further right.

`flowEdges` also pre-computes `sharedSelfLoopLbw`, the maximum label-badge width across all self-loops on the same
node. The code passes this value through `edge.data` to every co-located loop so that:

- `GAP_V` (the vertical clearance above/below the node box) is identical for all loops on the node, keeping the
  top and bottom horizontal stub lines colinear and visually merged into a single line.
- The stacking increment is constant regardless of individual label lengths, giving equal spacing between loops.

The user can drag a loop to any side by grabbing its reltype badge. When a loop is dragged, it keeps its assigned slot
index (`selfLoopIndex`) on the new side, so multiple loops dragged to the same side stack consistently. The **Reset all
loops on this node** context-menu item clears stored waypoints for all self-loops on the right-clicked
node, reverting them to auto-placement on the right. A node drag moves stored loop waypoints with the node.

See §8.2 (Self-Loop Rendering) for how `PolylineEdge` turns an unrouted loop into waypoints.

---

### 6.4 Hierarchy Modes

Three modes are toggled via buttons in the graph toolbar:

```
HIERARCHY  [None]  [Edges]  [Boxes]
```

| Mode  | Constant  | LabelNode    | GroupNode     | InheritanceEdge         |
|-------|-----------|--------------|---------------|-------------------------|
| None  | `'none'`  | all labels   | -             | -                       |
| Edges | `'edges'` | all labels   | -             | parent → child (dashed) |
| Boxes | `'boxes'` | leaf labels  | hierarchy labels | -                   |

Hierarchy is determined by `classification.parent` on a label whose role is `HIERARCHY`. A label with
`"role": "HIERARCHY"` and `"parent": "Person"` is a child of `Person`.

Only a label whose role is `HIERARCHY` contributes a parent, in either mode. A parent left on an `ENTITY` or `TAG`
label is ignored, so clearing or changing the role resets the view as well as the saved file.

In Boxes mode, chains can be arbitrarily deep: a label that is both a child of a wider
group and the parent of a narrower one renders as a GroupNode nested inside its own
parent's box. Group boxes are placed around their **whole subtree** (computed bottom-up
by `utils/hierarchyBounds.js`, unit-tested in `test/hierarchyBounds.test.js`). A leaf
contributes its measured box, a group contributes its full computed rectangle. Dragging
a group moves every nested label with it. Relationship edges are rerouted to the
outermost group only when the child renders as a leaf. A child that is itself a group
box keeps its edges, so the visible terminus is the sub-box.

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

`routeDirection` (`"LR"` | `"TB"`) records the flow direction of the last hierarchical layout, so reopening a view
restores the direction toggle. The automatic layout uses it for the next run. It has no bearing on the custom router in
§6.13.

`{x, y}` is the **top-left corner** of the node box in Vue Flow's coordinate system. Node dimensions are not persisted. They are measured from the rendered DOM after mount via `ResizeObserver`. Derived values (centre, bounds) are computed
at runtime.

**Stale wrapper dimensions:** Vue Flow keeps an inline `style="width: Xpx; height: Ypx"` on the node's HTML wrapper.
When a node switches type (e.g. `groupNode` → `labelNode` after leaving Boxes mode), Vue Flow does not clear these
inline styles. The fix is to include `style: { width: 'auto', height: 'auto' }` in every `labelNode` definition so Vue
Flow overwrites the stale values.

On mount the component reads `view.layout` and restores all positions. After drag-stop a **600 ms debounce** calls
`store.markEdited()`. Nothing reaches disk until Save. Save sends the whole current document, and reload reads it back
through the current-only API, so positions, waypoints, zoom, pan and hierarchy mode survive a save and reload. A view can
still contain memberships for labels or relationship types that the current collection does not have, and those
memberships are kept.

### 6.6 Vue Flow store access and viewport bounds

**Store access via template ref**. `useVueFlow()` called in a *parent* component (i.e. `SchemaGraph`, which renders
`<VueFlow>` as a child) injects from a separate,
empty store rather than the child's store. `SchemaGraph` therefore accesses the Vue
Flow API via a template ref:

```html

<VueFlow ref="vfRef" ...>
```

Properties exposed through `vfRef.value` are auto-unwrapped by Vue's `proxyRefs`
(the mechanism used by `__expose`). This means you access `vfRef.value.getNodes`
directly as an array, not as a `ComputedRef`. No `.value` suffix.

**Custom viewport bounds**. `fitViewWithLoops(padding = 0.05)` replaces the built-in `fitView()` call. It computes a content bounding box that includes both node
rectangles and self-loop path extents:

- For an edge with stored waypoints, the box includes those coordinates directly. An orthogonal channel run can sit
  outside the node bounds. PNG export captures a fixed-size frame from this viewport, so a bend outside the bounds is
  clipped from the image.
- For auto-placed (right-side) loops with no stored waypoints: calls `selfLoopBounds()`
  which mirrors the `loopWaypointsForSide` geometry.

The code computes a zoom level and viewport origin from the box and applies them through
`vfRef.value.setViewport({ x, y, zoom })`.

**Initialisation timing**. Two plain boolean flags coordinate the first viewport calculation:

```
_paneReady   ← set true by @pane-ready   (D3 zoom + container dimensions ready)
_nodesReady  ← set true by @nodes-initialized  (all node DOM dimensions measured)
```

`_attemptInitFit()` fires `fitViewWithLoops()` once both flags are true. Plain
booleans (not `ref()`) avoid accidental reactive dependencies that could cause
repeated viewport changes in production.

**Selected-label reveal.** The annotation panel takes 270 px from the flex row when it opens, so the
canvas and its Vue Flow viewport shrink. The viewport transform does not change by itself. A node on the right can end up clipped by `.canvas-area` while its DOM box sits under the panel. On a single-label selection the parent asks
`SchemaGraph.revealSelected(name)` to correct the viewport:

- `utils/viewportReveal.js` computes the minimal translation at the current zoom that puts the node's
  box inside a 40 px padded canvas. A box larger than the canvas is pinned by its leading edge, which
  exposes a group header
- `utils/revealScheduler.js` owns one request generation at a time. It waits for two identical sets of
  settled Vue Flow dimensions, node geometry and no active routing pass before applying the pan
- `utils/deferredSelection.js` captures ownership in `CanvasView` before the `nextTick`, so a close, edge
  selection, view switch, restore or unmount invalidates queued selection and reveal work
- the picker and drop paths both select and reveal with `{fit: false}`, so the user's zoom survives.
  Context-menu additions and the explicit `Fit view` control still frame the full graph

The reveal changes only the pan at the current zoom. Zoom and node positions stay unchanged. A selection that already sits inside the canvas does not move.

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

In **Boxes** mode, hierarchy labels become `GroupNode` containers. Their size must
enclose their whole subtree with padding. A group's own child can be another group,
whose rectangle already contains its descendants.

Constants (defined in `utils/hierarchyBounds.js`):

```
PAD_L    = 14px    left inner padding
PAD_R    = 36px    right inner padding (extra for scroll affordance)
PAD_T    = 14px    top inner padding (above first child)
PAD_B    = 20px    bottom inner padding
HEADER_H = 38px    group node header (name + count row)
PROP_ROW_H = 21px  height per display-property row (18px + 3px gap)
CHIP_ROW_H = 26px  tag-chip row above the header, when present
```

Children keep their **absolute canvas positions** from `view.layout.nodes`. The group
box is placed around them, so no Vue Flow parent-node nesting is involved. Groups are
positioned by their computed subtree bounds and ignore their own saved position while
in Boxes mode:

```
┌─ GroupNode ──────────────────────────────────────────┐
│  tag-chips  (CHIP_ROW_H = 26px, when present)        │
│  node-header  (HEADER_H = 38px)                      │
│  * property   (N × PROP_ROW_H)                       │
├──────────────────────────────────────────────────────┤  ← content top
│  PAD_T (14px)                                        │
│  ┌─ child: LabelNode or nested GroupNode ────┐       │
│  └────────────────────────────────────────────┘       │
│  PAD_B (20px)                                        │
└──────────────────────────────────────────────────────┘
```

**Group size computation (bottom-up across the subtree):**

```
topOffset    = HEADER_H + (N_parent_props × PROP_ROW_H)
             + (chips? CHIP_ROW_H : 0) + PAD_T

leaf bounds      = saved position + measured size (fallback 160×80)
group bounds     = union of children's effective bounds
                  (a child group contributes its full rectangle)
                  + topOffset above, PAD_L/PAD_R/PAD_B around

groupWidth  = max(union width + PAD_L + PAD_R,   200px)
groupHeight = max(union height + topOffset + PAD_B, 80px)
```

A group's `zIndex` is its nesting depth (roots at 0), so nested groups stack above
their ancestors. Leaves sit above all boxes at `1001`. A group drag applies the delta to every descendant's saved position, so the subtree stays together. Group drags and automatic layout share `translateSubtree` in `utils/hierarchyBounds.js`. Each descendant
moves once, including nested groups and leaf siblings. Drag frames and drag-stop use the
original snapshot, so the final commit does not apply the delta a second time.

Placement uses those same boxes. `buildLayoutGraph` submits a group at its computed rectangle, not at
its saved position. The saved position of a group is where the label last rendered as a leaf, so using
it would account for the container at coordinates that it does not occupy.

### 6.10 Parallel Edge Offset

The parallel edge fan applies only when an edge has no route. The router (§6.13) gives every edge between a pair of
boxes its own lane in their shared corridor. `virtualWaypoints` returns `null` when an edge has waypoints. The fan
below appears only before a view's first routing pass, or after a user deletes the bends of an edge.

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

The offset applies perpendicular to the line between the two resolved anchor points (§6.14), not to the line between
box centres. Measuring from the anchors keeps an asymmetric pair fanning out cleanly instead of crossing. For edges without
manual waypoints, two **virtual waypoints** are auto-generated at 1/3 and 2/3 along that axis:

```
direction vector:  d = (Tx-Sx, Ty-Sy),  |d|
perpendicular:     p = (-dy/|d|, dx/|d|) × offset

wp1 = (Sx,Sy) + d×(1/3) + p
wp2 = (Sx,Sy) + d×(2/3) + p
```

For edges with manual waypoints, no virtual waypoints are added. The user's waypoints are used as-is.

Edge IDs encode the parallel pair: `${relName}--${startLabel}--${endLabel}`

### 6.11 Edge Waypoints

`PolylineEdge.vue` renders edges as polylines. Users can:

- **Drag a waypoint**. Move it freely
- **Double-click a waypoint**. Remove it
- **Hover a segment midpoint handle**. Drag to insert a new waypoint

All coordinates are converted from screen pixels to flow coordinates using Vue Flow's `screenToFlowCoordinate()`.
Waypoints live in `localWaypoints`, a `ref` holding a plain object keyed by edge ID. It lives in `SchemaGraph.vue`,
not in the edge `data` object. This avoids triggering Vue Flow's edge re-initialisation on every drag tick. Both edge
components receive it by injection.

Waypoints from the router carry more than bends. Their first and last entries also encode the attachment points that
the route targets (§6.13). `PolylineEdge` recovers those by projecting the adjacent waypoint onto the node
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

Midpoint handles appear on hover. Existing waypoint knobs are hidden by default and revealed on hover:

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

The layered algorithm is the only automatic layout. ELK owns placement, ports, edge labels and routes as one
optimisation, so ports and placement agree with the drawing. The direction toggle next to **Auto-layout** chooses
`LR` or `TB`. A hand-drag reroutes edges with the custom router (§6.13). The next membership change or **Auto-layout**
press puts the boxes back into the layered arrangement.

The wrapper lives in `composables/useElkLayout.js`:

```js
computeElkLayout(nodes, edges, dimensions, direction = 'LR')
  → Promise<{ nodes: {[nodeId]: {x, y}}, edges: {[edgeId]: Array<{x, y}>} }>
```

The ELK instance (`new ELK()`) is module-level. `edges[edgeId]` holds the bend points of the ELK route. The renderer
derives the attachment points by projecting the adjacent bend onto the box border (§8.1).

**When it runs.** Adding or removing a label or a relationship type runs the layout again, including the picker, the
drop path and the context-menu **Add Connected…** entries. A request waits until every box has a measured size, as
routing does, because ELK input carries node dimensions. `_layoutPending` holds the request and `onNodesChange` retries
it as measurements arrive. The finished run frames the viewport.

**Labels.** Each edge is submitted with an ELK edge label whose width and height match `PolylineEdge`'s
`labelBgWidth` and `labelBgHeight`, including any display-property rows. ELK therefore reserves room for the whole
badge. The layer gap is a fixed `LAYER_GAP = 60`; ELK widens the gap where a badge sits. `elk.edgeLabels.placement` is
`CENTER` and `elk.layered.edgeLabels.sideSelection` is `SMART_DOWN`.

**Spacing options.** `NETWORK_SIMPLEX` layering, `GREEDY` cycle breaking, `LAYER_SWEEP` crossing minimisation,
`BRANDES_KOEPF` node placement with `BALANCED` alignment, `spacing.nodeNode` 40, `spacing.edgeEdge` 24 (ELK's default
10 is thinner than a badge), `spacing.nodeSelfLoop` 60, `separateConnectedComponents` true.

**Self-loops.** A self-loop is submitted like any other edge. It gets a source port on the flow side and a target port
on a perpendicular side (`SOUTH` for `LR`, `EAST` for `TB`), so the route wraps around a corner of the box. ELK
reserves space for it next to the node. Its bend points are stored like any other route.

`buildLayoutGraph()` derives ELK's input from `flowNodes` and `flowEdges`, the *rendered* graph. It does not use
`view.labels` or `view.relationshipTypes`. This has three effects:

- In Boxes mode `flowEdges` remaps relationship edges onto GroupNode ids. Keys from `view.*` would not match a rendered
  edge, so its route would not appear.
- Inheritance edges are included, so Edges mode places and routes them like everything else.
- A GroupNode and its children are never both submitted. A group's position is *derived* from its children's bounds
  (§6.9), so placing the two independently would only produce overlap the next recompute undoes. Only top-level shapes
  go in, and `applyLayoutPositions()` moves a group by translating every descendant. There is deliberately no nested
  `children` and no `elk.hierarchyHandling`. Because children are not placed, a group keeps whatever internal
  arrangement it had. The box just grows to enclose them.

`runAutoLayout` returns without a run if no node is measured yet. The store writes the ELK routes into
`view.layout.edgeWaypoints` and the direction into `view.layout.routeDirection` (§6.5).

---

### 6.13 Edge Routing

`composables/useOrthogonalRouter.js` routes edges for hand-placed box positions. It runs after a node drag, after a
hierarchy-mode switch, and on a loaded view that has no stored route. The layered automatic layout uses ELK's own
routes (§6.12) and does not call it.

```js
routeEdges(boxes, edges, overrides = {})
  → { [edgeId]: Array<{x, y}> }      // bend points; endpoints excluded
```

It is a pure function on rectangles and is unit-tested in `test/orthogonalRouter.test.js` (`npm test`). Self-loops and
edges with an unknown endpoint are skipped.

Ports are allocated before topology search. Pair offsets then separate parallel and reverse edges.

**Phase A. Topology.** A* search on an orthogonal visibility graph. Grid lines sit on each inflated box's boundary and
centre, on every allocated attachment point, down the middle of every wide gap, and on one corridor outside all the
content so a route can always escape around everything. That keeps the grid at O(nodes) lines per axis rather than one
line per edge, which is what makes a 137-edge view affordable. Such a view routes in single-digit milliseconds.
Edges are routed in id order so the drawing is reproducible.

In Boxes mode each rectangle carries its enclosing group's `parentId`. An edge can cross
the ancestors of either endpoint, but every unrelated label or group remains an obstacle,
including siblings inside the same container. Blocked-segment grids are cached per set of
exempt ancestors. Their coordinate lines and route-usage penalties remain shared. This
requires more grids in a deeply nested view than in a flat one, where all pairs use one grid.
Relationship edges in Boxes mode use `zIndex: 1000`, above container fills and below leaves
at `1001`. Otherwise the permitted inner route segments would be hidden by their ancestors.

Cost is path length, `bendCost` per corner, `earlyTurnBias` per pixel of *lateness* of each corner, and `reuseCost` for
a segment that another route already uses.

`earlyTurnBias` is what keeps a route stable while a box is dragged, and it is worth understanding because the obvious
formulations do not work. A one-bend route between two boxes can put its corner at either corner of their bounding box:
next to the source, or next to the target. Both cost the same: one bend and identical Manhattan length. Heap order therefore decides the winner. A single grid
change during a drag can flip it. The route then snaps across the whole corridor and takes its badge with it. Biasing toward the middle of the gap does not settle it, because the two
candidates are equidistant from the middle by construction. Neither does measuring lateness along the axis of the new
direction, for the same symmetry reason. Lateness is therefore measured on the **source stub's own axis**, where the two
are not symmetric: turning beside the source scores zero, turning beside the target scores the whole gap. The result is
that every route leaving a side turns at that side's stub line, which also means two different pairs meeting one box
turn at the same level rather than at unrelated ones.

**Ports.** Before anything is routed, `allocatePorts` hands every edge on a box side its own attachment coordinate, at
a uniform `laneGap` pitch centred on the side. Pairs are ordered by where the other box lies along the side's axis (the
rule §6.14 uses, because that ordering is what stops edges sharing a side from crossing) and each pair gets a contiguous
run of slots, one per member. Otherwise each pair centres its lanes on the middle of the side. Two different pairs then
attach at the same point on that side and leave the box on top of each other. Crowding shrinks the pitch
rather than pushing points past the corners. The allocated coordinates are added to the grid, since a search starts on
one.

**Phase B. Lanes.** Edges between the same pair of boxes share one corridor and differ only by lane. This is not an
optimisation. Routing them independently lets an antiparallel pair turn at opposite ends of the gap and draw an X that
no lane assignment can undo. The code searches one *lead* path per node pair. Its siblings are copies offset sideways by
`laneGap`, which lands them on the slots allocated above.

The offset is always computed in the lead path's orientation and the result reversed afterwards for an edge that runs
the other way. Measuring from each edge's own direction of travel puts an edge and its reverse partner on the same
geometric side, and they cross. Offsetting in one orientation makes them properly nested parallel curves, which cannot.

`clampToBorder` keeps the offset endpoints on their own border and re-corners the adjoining segment.

A straight port-to-port edge comes back from the search with no interior points, which would lose the attachment
offsets, so `midBends` synthesises two. They sit at a third and two thirds of the run, not both at the midpoint:
coincident points divide the run into two halves, and since the renderer centres the badge on whichever segment holds
the middle of the route, the badge would centre on a half-run and land hard against a box.

There is deliberately **no** separate nudge pass for individual segments. Attachment points are allocated per side and
the reuse penalty pushes unrelated routes onto neighbouring corridors. A pass that moved individual segments would
move one member of a pair and not the other. That destroys the symmetry of the two routes.

```
clearance      18    how far a route stays from a box
laneGap        20    lane separation and attachment-point pitch; above the 18 px badge height
bendCost       60    px-equivalent cost of a corner
earlyTurnBias  0.08  per-pixel cost of turning late rather than early
reuseCost      120   cost of reusing a segment that another route uses
borderInset    10    how far an attachment point stays from a corner
```

**Rounding.** Ports and stubs are rounded to integers, and `squash()` forces sub-pixel steps onto an axis. An odd box
height would otherwise put a port half a pixel off its own stub, and that step reads as a separate segment in the other
direction. The lane phase then shifts it along the wrong axis and breaks the corner it shares with its neighbour.

**What the router cannot do.** Crossings that the *placement* forces are not removable by routing. Boxes in a single row
with a hub in the middle is the standard example: reaching the far peer means tunnelling past the near one, and the
detour has to cross something. The layered layout avoids that class of placement, so user drags are the main path
that reaches this router.

**When it runs.** `SchemaGraph.requestRouting()` is called by a node drag-stop, a hierarchy-mode switch, and a view
loaded from disk with no stored route. A request is *held* until every box has a measured size. A freshly added label
has none until Vue Flow's `ResizeObserver` fires, and routing against a partial set would drop every edge touching
it. `onNodesChange` retries the held request as measurements arrive.

A view loaded from disk keeps its stored routes so hand-placed bends survive. A view that has never been routed gets one
pass once its nodes are measured (`routeOnceIfUnrouted`).

---

### 6.14 Connection Points

`composables/useConnectionPoints.js` assigns an attachment point to every edge end that has no route of its own. Since
the layered layout (§6.12) and the router (§6.13) give every edge a route and its own attachment point, this only
governs the window before a view's first layout and the case where a user has deleted an edge's bends.
`projectOntoBorder`, exported from the same
module, is the part both edge components use on every routed edge.

`computeAnchors(nodeGeom, edges)` is called once in the `flowEdges` computed, where it has full-graph visibility, and
stamps `edge.data.sourceAnchor` / `targetAnchor`. It works in three steps:

1. **Side.** `pickSide(cx, cy, w, h, px, py)` returns which side a ray toward the other endpoint exits through. A
   near-zero delta on one axis yields `Infinity` for that axis's `t`, so it cannot wrongly win as the smaller value.
   The router picks sides the same way, so a routed and an unrouted edge leave from the same side.
2. **Order.** Edges landing on the same side are sorted by the other endpoint's position projected onto that side's
   axis. Sorting before spreading is what stops edges sharing a side from crossing each other.
3. **Spread.** Each edge gets `frac = band.lo + (band.hi - band.lo) × (i + 1) / (n + 1)` along the side.

One edge lands at mid-side. Three edges land at roughly quarter points. A fourth and fifth edge get their own points
instead of a shared point.

```
Nominal band  0.04 … 0.96   (inset so an anchor never lands on a corner)
Widest band   0.02 … 0.98   (used only when the nominal cannot hold MIN_SEP_PX)
MIN_SEP_PX    14
```

`fitBand()` falls back to the widest band when the nominal one cannot keep anchors 14 px apart. Past that the spacing
simply degrades: crowding is not hidden by collapsing edges onto one point, because on a hand-placed node it is a
legitimate signal that the node carries more edges than its side can show.

**Self-loop reservation.** `PolylineEdge.loopWaypointsForSide` attaches a loop a quarter of the box width in from the
right edge. `frac 0.75`. On both the top and bottom sides. Each self-loop therefore reserves the band `0.62 … 0.88`
on those two sides, and other edges landing there are spread across `0.04 … 0.58` only. Multiple self-loops share the
one reservation. Stacking them apart is `selfLoopIndex`'s job (§6.3).

`resolveAnchor(geom, anchor)` turns a `{side, frac}` anchor into absolute coordinates. It also accepts a `{side, point}`
anchor. The `point` value `1`, `2` or `3` maps to 25%, 50% or 75%. This keeps anchors in saved views valid.

`projectOntoBorder(geom, point)` is exported from the same module: it lands a point on the border perpendicular to the
side it faces, clamped 4 px in from the corners. Both edge components use it for routed edges.

**Canvas background depth:** `SchemaGraph` applies `background: var(--bg-elevated)` to both `.vue-flow` and
`.vue-flow__background` through `:deep()` scoped CSS. This makes the canvas one step lighter than the side panels
(`--bg-surface`). The result separates the work surface from the chrome.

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
│  * name                                  │    (only if display.properties set)
└──────────────────────────────────────────┘
```

- Left border: 4px solid accent (blue-violet by default, or overridden by `label.display.colour`)
- If `label.display.colour` set: full border 1.5px in that colour (no accent left strip)
- If `role === 'TAG'` (standalone): dashed border, violet tint
- Text colour adapts to background luminance (see §7.3)

**TAG chips**. When absorbed TAGs are associated with this node (see §6.2), a `<div class="tag-chips">` row is rendered
between the header and the properties. Each chip is a `<span class="tag-chip">` with the TAG label name. On coloured
nodes the chip background adapts to the node's background luminance.

Invisible `<Handle>` elements on all four sides allow edges to attach from any direction (
`opacity: 0; pointer-events: none`).

### 7.2 GroupNode.vue

Used only in **Boxes** hierarchy mode, for parent labels.

Structurally similar to `LabelNode` but:

- `width: 100%; height: 100%`. Sized entirely by Vue Flow (set from the computed group size)
- No fixed left border stripe. Full border using `label.display.colour` or default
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

### 8.1 PolylineEdge.vue: Rendering Pipeline

`PolylineEdge.vue` renders relationship type edges as sequences of straight line segments (entirely in SVG). The
pipeline has six stages:

```
Stage 1  Node geometry          centres + dimensions from Vue Flow
Stage 2  Virtual waypoints      auto-generated for parallel pairs (no user waypoints yet)
Stage 3  allPoints              full ordered sequence: start, [waypoints], end
Stage 4  Endpoint resolution    adjacent bend projected onto the border, else the shared anchor
Stage 5  Arrowhead polygon      triangle computed from the tip + penultimate point
Stage 6  Label placement        midpoint of the flow-aligned segment, rotated to its angle
```

---

#### Stage 1: Node Geometry

`nodeGeometry` resolves both endpoint nodes from Vue Flow via `findNode()`. For each node it reads:

| Source      | Width                   | Height                   |
|-------------|-------------------------|--------------------------|
| `GroupNode` | `node.data.groupWidth`  | `node.data.groupHeight`  |
| `LabelNode` | `node.dimensions.width` | `node.dimensions.height` |

`GroupNode` dimensions are pre-computed by `SchemaGraph` and stored in `node.data` because they are set as a CSS `style`
string. Vue Flow does not measure them the same way it measures `LabelNode`.

If either dimension is missing (node not yet measured), `nodeGeometry` returns `null` and the edge falls back to the raw
`sourceX/sourceY/targetX/targetY` provided by Vue Flow. **This is a known source of flicker on first render.**

```
scx = node.position.x + sw / 2     (source centre X)
scy = node.position.y + sh / 2     (source centre Y)
tcx = node.position.x + tw / 2     (target centre X)
tcy = node.position.y + th / 2     (target centre Y)
```

---

#### Stage 2: Virtual Waypoints (Parallel Edges)

`virtualWaypoints` applies the parallel fan from §6.10. The edge ignores virtual waypoints after the user adds manual
waypoints.

---

#### Stage 3: allPoints Assembly

```
if user waypoints present:     [start, ...userWaypoints, end]
else if virtualWaypoints:      [start, wp1, wp2, end]
else:                          [start, end]
```

`start` and `end` are the border intersection points (Stage 4).

---

#### Stage 4: Endpoint Resolution

Every non-self-loop lands on its node border perpendicular to the side it faces. Two sources, in precedence order:

1. **Its own bends** (`projectedEndpoints`). This applies when the edge has waypoints from the router or from a user
   bend. The code projects the adjacent waypoint onto the facing border with `projectOntoBorder` (§6.14). For a routed edge
   this reproduces the attachment point the router chose, which is why it never has to be stored (§6.13).
2. **The shared anchor** (`resolvedAnchors`). With no waypoints, the `{side, frac}` anchor `SchemaGraph.vue` assigned
   the edge is resolved against the node box (§6.14).

If neither source is available yet, the anchors are recomputed asynchronously as `flowEdges` re-evaluates. The
endpoints fall back to the box centres rather than to nothing.

Self-loops take neither path: they derive their attachment faces from their own waypoint rectangle (§8.2).

Because the approach is perpendicular and the tip lands exactly on the border, there is **no line shortening**. The
arrowhead body extends backwards from the tip, so it sits wholly outside the node's HTML element even though Vue Flow
renders that element above the SVG layer.

---

#### Stage 5: Arrowhead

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

#### Stage 6: Label Placement

Placement lives in `composables/useEdgeLabel.js` (`chooseLabelSegment` and `labelAnchor`). Its rules are unit tested
(`test/edgeLabel.test.js`). `PolylineEdge` supplies the points, the badge width and the sibling position, and
derives `labelAngle` from the chosen segment.

An orthogonal route's channel run crosses the gap perpendicular to the flow, so placing the badge there would stand
every label on its end. The flow axis is read from the route itself: the first segment always leaves the source along
it. Among the segments with that orientation the badge takes the one holding the **middle of the route by path
length**.

```
first segment horizontal  →  flow-aligned segment holding the route's midpoint
first segment vertical    →  same, on the vertical runs
otherwise (no bends, or user-placed diagonal bends)
                          →  middle segment by index
```

Middle placement keeps the badge away from both boxes. The longest-segment rule can leave a badge against a node. The
route controls badge stability under a drag, not this rule. `earlyTurnBias` in §6.13 controls route stability, and the
badge moves with its route.

Two details that are easy to get wrong:

- **Collinear legs are one run.** A straight route carries synthesised bends only to encode its attachment points
  (§6.13). As separate segments, those thirds are much shorter than a badge. The code coalesces consecutive collinear
  segments before it considers any of them.
- **A badge with no room along the flow moves off it.** When no flow-aligned run can hold the badge, it goes on the
  longest segment of any orientation that can. On a top-down layout that is a horizontal leg, where the label also reads
  upright. Only if no segment has room does it fall back to the flow-aligned run nearest the middle.

The code derives this from the edge geometry, not from injected state. The offscreen graphs for PNG export (§5.3) are
separate component instances. Session-scoped state would place their labels differently from the canvas on screen.

`labelPos` centres the badge on that segment. Edges between the same pair of labels run one lane apart, which is barely
more than a badge is thick. Their badges are spread *along* the run, symmetrically about the centre, by
`labelBgWidth + BADGE_GAP` per step. The group still reads as centred instead of each badge sitting at its own
arbitrary fraction. The spread is clamped by `BADGE_MARGIN` to keep every badge inside its own segment.

The offset direction is canonicalised to the geometrically lower end of the segment rather than taken from the
direction of travel: an edge and its reverse partner traverse their runs in opposite directions, so an offset from each
one's own start would move both to the same physical point.

`siblingIndex` / `siblingCount` come from `SchemaGraph`'s parallel-edge grouping and count only the edges the router
pairs up, excluding self-loops.

The label is an SVG `<g>` with `rotate(angle)` clamped to `(−90°, 90°]` so text never appears upside-down. On a
flow-aligned segment that means upright under LR and rotated under TB. An opaque background `<rect>`
(`width = label.length × 7.5 + 12 px, height = 18 px`) visually breaks the polyline at the label position.

---

### 8.2 Self-Loop Rendering

When `source === target` and the loop has stored waypoints from the layered layout, `PolylineEdge` draws them like any
other routed edge. The endpoints are projected onto the node border from the first and last waypoint, and the path has
the same rounded corners as a normal edge. The badge sits on the middle segment.

A self-loop with no stored route, or one the user has dragged by its badge, takes the geometric path below.
`loopWaypointsForSide()` generates **four waypoints** forming a rectangular path around one side of the node.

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
is constant. This gives a 10 px gap between adjacent rotated badge edges, matching the gap for top/bottom loops.

For **top/bottom** sides the label is not rotated. `GAP_H` (horizontal clearance beyond the node width) is computed per
edge from its own `lbw`, but for typical label lengths this value is floored at 20 px for all loops, so the vertical
side lines are colinear and merge naturally. The stacking increment is also `lbh + 10`.

**Drag**. Individual waypoint handles are hidden for self-loops. The user drags the loop by its relationship type
badge. On pointer-up, `nearestSide()` finds the side that holds the badge, then regenerates all four waypoints for that
side with the loop's `selfLoopIndex` as the slot. Co-located loops dragged to the same side stack correctly.

---

### 8.3 InheritanceEdge.vue

Renders `classification.parent` hierarchy edges as dashed polylines with a UML hollow-triangle arrowhead at the parent end. Used only
in **Edges** hierarchy mode.

```
  Child ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ ─ △ Parent
```

Inheritance edges carry routes like every other edge: from the layered layout (§6.12), or from the router (§6.13)
after a drag. The component uses a `<polyline>`, not a `<line>`. Endpoint
resolution uses the same precedence as `PolylineEdge` (§8.1 Stage 4): `projectOntoBorder` against the adjacent bend when the edge has waypoints, otherwise the
shared `{side, frac}` anchor, otherwise box centres. The component injects `localWaypoints` read-only. Bends are never
user-editable here, because an inheritance edge is structural and is only ever routed by the layout.

The arrowhead is computed from the **final** segment, so it points correctly on a bent route. Its tip sits at the node
border with no inward trim. Half-angle 30° for a slimmer UML style. Stroke: `stroke-dasharray="6 4"`.

The component guards on `v-if="nodeGeometry"`. The edge is not rendered until both nodes are measured.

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

**`html.page-scrollable` override**. The Generate view adds this class to `<html>` on mount and removes it on unmount.
It breaks the fixed-height chain that the rest of the app relies on (canvas needs `overflow: hidden`. Generate needs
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

- `.vue-flow` background: `var(--bg-base)`
- `.vue-flow__controls`: themed background, border and radius
- `.vue-flow__controls-button`: themed text and hover colours
- `.vue-flow__selection`: `--accent-dim` fill and accent border
- `.vue-flow__background`: matches `--bg-base`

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
