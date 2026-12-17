// Ownership and readiness for one viewport reveal. The scheduler waits for the panel width, measured canvas, node dimensions and any routing pass. A new request or cancel invalidates queued callbacks. Environment callbacks supply timing, sampling and geometry so tests need no browser.

/**
 * Creates a scheduler that runs at most one reveal request at a time.
 *
 * @param {object}   env
 * @param {Function} env.defer        queues a callback before the first frame (e.g. `nextTick`)
 * @param {Function} env.requestFrame queues a callback for the next animation frame, returning a handle
 * @param {Function} env.cancelFrame  cancels a handle returned by `requestFrame`
 * @param {Function} env.sample       receives the target id and returns `null` when not ready, or
 *                                    `{ready, canvas: {width, height}, viewport: {x, y, zoom}}`.
 *                                    `ready` must already cover canvas measurement, viewport jobs
 *                                    and usable target geometry.
 * @param {Function} env.apply        receives the target id and the settled sample. Runs once
 * @param {number}  [env.framesPerWindow=20] frames spent waiting before the request is re-armed
 * @param {number}  [env.windows=6]   number of bounded waiting windows before giving up
 * @returns {{request: (targetId: string) => void, cancel: () => void}}
 */
export function createRevealScheduler({
  defer, requestFrame, cancelFrame, sample, apply, framesPerWindow = 20, windows = 6,
}) {
  let generation = 0
  let frameHandle = null

  const cancel = () => {
    generation += 1
    if (frameHandle !== null) {
      cancelFrame(frameHandle)
      frameHandle = null
    }
  }

  const request = (targetId) => {
    cancel()
    const mine = generation
    let framesInWindow = 0
    let windowIndex = 0
    let lastSignature = null

    const armWindow = () => {
      framesInWindow = 0
      lastSignature = null
      defer(() => {
        if (mine === generation) tick()
      })
    }

    const nextWindow = () => {
      windowIndex += 1
      if (windowIndex >= windows) return
      armWindow()
    }

    const tick = () => {
      if (mine !== generation) return
      frameHandle = requestFrame(() => {
        frameHandle = null
        if (mine !== generation) return
        framesInWindow += 1

        const state = sample(targetId)
        if (state?.ready) {
          // A settled reveal needs two identical samples. The first can still be the frame before a routing pass or a late measurement.
          const signature = `${state.canvas.width}|${state.canvas.height}`
              + `|${state.viewport.x}|${state.viewport.y}|${state.viewport.zoom}`
          if (signature === lastSignature) {
            apply(targetId, state)
            return
          }
          lastSignature = signature
        } else {
          lastSignature = null
        }

        if (framesInWindow >= framesPerWindow) nextWindow()
        else tick()
      })
    }

    armWindow()
  }

  return {request, cancel}
}
