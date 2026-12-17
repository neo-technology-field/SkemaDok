import {test} from 'node:test'
import assert from 'node:assert/strict'
import {createRevealScheduler} from '../src/utils/revealScheduler.js'

const settled = (x = 0) => ({
  ready: true,
  canvas: {width: 800, height: 600},
  viewport: {x, y: 0, zoom: 1},
})

/**
 * Drives the scheduler with a fake clock. `samples` is a queue: each frame takes
 * the next sample, and the last one repeats.
 */
function harness(samples, options = {}) {
  const state = {deferred: [], frames: [], cancelled: [], applied: [], nextFrameId: 0}
  let index = 0
  const scheduler = createRevealScheduler({
    defer: fn => state.deferred.push(fn),
    requestFrame: fn => {
      state.frames.push(fn)
      state.nextFrameId += 1
      return state.nextFrameId
    },
    cancelFrame: id => state.cancelled.push(id),
    sample: id => {
      const value = samples[Math.min(index, samples.length - 1)]
      index += 1
      return typeof value === 'function' ? value(id) : value
    },
    apply: (id, sample) => state.applied.push({id, sample}),
    framesPerWindow: 3,
    windows: 3,
    ...options,
  })
  const runDeferred = () => {
    const queued = state.deferred
    state.deferred = []
    queued.forEach(fn => fn())
  }
  const runFrame = () => {
    const queued = state.frames
    state.frames = []
    queued.forEach(fn => fn())
  }
  return {scheduler, state, runDeferred, runFrame}
}

test('a superseded request never applies, even when its callbacks still run', () => {
  const {scheduler, state, runDeferred, runFrame} = harness([settled(), settled()])
  scheduler.request('First')
  scheduler.request('Second')

  // The first request's deferred callback is still queued and is executed here.
  runDeferred()
  for (let i = 0; i < 6; i += 1) {
    runDeferred()
    runFrame()
  }

  assert.deepEqual(state.applied.map(a => a.id), ['Second'])
})

test('cancelling clears queued deferred callbacks and frames', () => {
  const {scheduler, state, runDeferred, runFrame} = harness([settled(), settled()])
  scheduler.request('Customer')
  runDeferred()
  assert.equal(state.frames.length, 1)

  scheduler.cancel()
  assert.deepEqual(state.cancelled, [1])

  // A frame callback that still runs after cancellation must do nothing.
  runFrame()
  runDeferred()
  runFrame()
  assert.deepEqual(state.applied, [])
  assert.equal(state.frames.length, 0)
})

test('cancelling before the deferred callback runs stops the request entirely', () => {
  const {scheduler, state, runDeferred} = harness([settled(), settled()])
  scheduler.request('Customer')
  scheduler.cancel()
  runDeferred()
  assert.equal(state.frames.length, 0)
  assert.deepEqual(state.applied, [])
})

test('a request applies only after the viewport is stable for two samples', () => {
  const h = harness([settled(10), settled(20), settled(30), settled(30), settled(30)])
  h.scheduler.request('Store')
  h.runDeferred()
  h.runFrame()
  h.runFrame()
  assert.deepEqual(h.state.applied, [], 'changing translations are not stable')

  h.runFrame()
  h.runDeferred()
  h.runFrame()
  assert.deepEqual(h.state.applied, [], 'one settled sample is not enough')

  h.runFrame()
  assert.equal(h.state.applied.length, 1)
  assert.equal(h.state.applied[0].sample.viewport.x, 30)
})

test('a late node measurement is waited for, not treated as a no-op', () => {
  // Four unready samples span the first bounded window, the next one is stable.
  const h = harness([
    null, null, null,
    settled(5), settled(5),
  ])
  h.scheduler.request('Promotion')
  h.runDeferred()
  h.runFrame()
  h.runFrame()
  h.runFrame()
  assert.deepEqual(h.state.applied, [])

  // Window boundary: the request is re-armed through defer, then completes.
  h.runDeferred()
  h.runFrame()
  h.runFrame()
  assert.equal(h.state.applied.length, 1)
  assert.equal(h.state.applied[0].id, 'Promotion')
})

test('readiness that never arrives gives up after the bounded windows', () => {
  const h = harness([null])
  h.scheduler.request('Missing')
  for (let i = 0; i < 12; i += 1) {
    h.runDeferred()
    h.runFrame()
  }
  assert.deepEqual(h.state.applied, [])
  assert.equal(h.state.frames.length, 0)
  assert.equal(h.state.deferred.length, 0)
})

test('a ready sample without an active request is ignored', () => {
  const h = harness([settled()])
  h.runFrame()
  assert.deepEqual(h.state.applied, [])
})
