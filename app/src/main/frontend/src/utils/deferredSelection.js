// Ownership for deferred selection work. Vue `nextTick` queues a callback without the context that scheduled it. A selection change, close, restore, view switch or unmount can cancel queued work before it runs. The boundary stores an ownership check at schedule time.

/**
 * Creates a guard for deferred selection work.
 *
 * @param {Function} defer queues a callback for the current task boundary, such as `nextTick`
 * @returns {{schedule: (task: Function, isStillValid?: Function) => void, cancel: () => void}}
 *   `schedule` runs `task` only when no cancel follows it and `isStillValid` returns true at flush
 *   time. `cancel` invalidates queued callbacks.
 */
export function createDeferredSelection(defer) {
  let token = 0

  return {
    schedule(task, isStillValid) {
      const mine = token
      defer(() => {
        if (mine !== token) return
        if (isStillValid && !isStillValid()) return
        task()
      })
    },
    cancel() {
      token += 1
    },
  }
}
