import {test} from 'node:test'
import assert from 'node:assert/strict'
import {createDeferredSelection} from '../src/utils/deferredSelection.js'

function harness() {
  const queued = []
  const boundary = createDeferredSelection(fn => queued.push(fn))
  return {
    boundary,
    flush() {
      const pending = queued.splice(0)
      pending.forEach(fn => fn())
    },
    pending: () => queued.length,
  }
}

test('a cancelled callback runs neither the selection nor the reveal', () => {
  const h = harness()
  const calls = []
  h.boundary.schedule(() => {
    calls.push('selectNode')
    calls.push('revealSelected')
  })
  h.boundary.cancel()
  h.flush()
  assert.deepEqual(calls, [])
})

test('a view change before the flush queues no selection work', () => {
  const h = harness()
  const calls = []
  let view = 'Operations'
  h.boundary.schedule(() => {
    calls.push('selectNode')
    calls.push('revealSelected')
  }, () => view === 'Operations')

  // The user switches view; the queued callback is flushed afterwards.
  view = 'Warehouse'
  h.boundary.cancel()
  h.flush()
  assert.deepEqual(calls, [])
})

test('a validity check alone stops the obsolete callback', () => {
  const h = harness()
  const calls = []
  let selected = 'Legacy'
  h.boundary.schedule(() => {
    calls.push('selectNode')
    calls.push('revealSelected')
  }, () => selected === 'Legacy')

  selected = 'Order'
  h.flush()
  assert.deepEqual(calls, [])
})

test('the newest request runs after an earlier one was cancelled', () => {
  const h = harness()
  const calls = []
  h.boundary.schedule(() => calls.push('stale'))
  h.boundary.cancel()
  h.boundary.schedule(() => calls.push('fresh'))
  h.flush()
  assert.deepEqual(calls, ['fresh'])
})

test('two queued callbacks both survive until a cancel arrives', () => {
  const h = harness()
  const calls = []
  h.boundary.schedule(() => calls.push('first'))
  h.boundary.schedule(() => calls.push('second'))
  assert.equal(h.pending(), 2)

  h.boundary.cancel()
  h.flush()
  assert.deepEqual(calls, [])

  h.boundary.schedule(() => calls.push('after'))
  h.flush()
  assert.deepEqual(calls, ['after'])
})

test('a valid callback still runs with its validity check in place', () => {
  const h = harness()
  const calls = []
  h.boundary.schedule(() => calls.push('ran'), () => true)
  h.flush()
  assert.deepEqual(calls, ['ran'])
})
