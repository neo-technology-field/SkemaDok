// Viewport geometry for keeping a selected label on screen. Opening the annotation panel takes width away from the canvas while the Vue Flow viewport keeps its transform. A label the user just selected can then sit outside the visible canvas and be unclickable, even though its own position has not changed. Re-fitting the whole graph would throw away the framing the user chose, so the correction here is the smallest pan that puts the node back inside the canvas at the current zoom.

/**
 * Computes the smallest viewport translation that brings a node box into the visible canvas at the
 * current zoom.
 *
 * The box uses flow coordinates. The viewport translation and canvas size use screen pixels. The
 * method returns only `x` and `y`. Zoom never changes, so the user scale stays.
 *
 * A box larger than the padded canvas cannot show in full. Its top-left corner aligns to the
 * padding instead. An oversized group then shows its header rather than an arbitrary corner.
 */
export function panToReveal(box, viewport, padding = 40) {
  const zoom = viewport.zoom
  const inset = Math.min(padding, Math.max(Math.min(viewport.width, viewport.height) / 2 - 1, 0))
  const availableW = Math.max(viewport.width - 2 * inset, 1)
  const availableH = Math.max(viewport.height - 2 * inset, 1)

  const axis = (start, size, translation, viewportSize, available) => {
    const screenStart = start * zoom + translation
    const screenSize = size * zoom
    if (screenSize > available) {
      // Oversized: pin the leading edge so the box header stays readable.
      return inset - start * zoom
    }
    if (screenStart < inset) return inset - start * zoom
    if (screenStart + screenSize > viewportSize - inset) {
      return viewportSize - inset - (start + size) * zoom
    }
    return translation
  }

  const x = axis(box.x, box.width, viewport.x, viewport.width, availableW)
  const y = axis(box.y, box.height, viewport.y, viewport.height, availableH)
  if (x === viewport.x && y === viewport.y) return null
  return {x, y}
}
