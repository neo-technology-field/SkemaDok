import {test} from 'node:test'
import assert from 'node:assert/strict'
import {panToReveal} from '../src/utils/viewportReveal.js'

const viewport = (overrides = {}) => ({x: 0, y: 0, zoom: 1, width: 800, height: 600, ...overrides})
const box = (x, y, width, height) => ({x, y, width, height})

test('a node fully inside the padded canvas needs no pan', () => {
  assert.equal(panToReveal(box(100, 100, 160, 80), viewport(), 40), null)
})

test('a node clipped on the right pans left by exactly the overflow', () => {
  // Right edge at 860 screen px against a padded limit of 760: 100 px too far.
  assert.deepEqual(panToReveal(box(700, 100, 160, 80), viewport(), 40), {x: -100, y: 0})
})

test('a node clipped on the left pans right by exactly the overflow', () => {
  assert.deepEqual(panToReveal(box(0, 100, 160, 80), viewport({x: -120}), 40), {x: 40, y: 0})
})

test('a node clipped on both axes corrects both translations', () => {
  assert.deepEqual(panToReveal(box(900, 700, 160, 80), viewport(), 40),
      {x: 800 - 40 - 1060, y: 600 - 40 - 780})
})

test('the same box is clipped only at the higher zoom, and the correction is the screen overflow', () => {
  // Right edge 500 flow units: inside an 800 px canvas at zoom 1, 1000 px at zoom 2, so only the scaled view needs the 240 px correction.
  const subject = box(340, 100, 160, 80)
  assert.equal(panToReveal(subject, viewport(), 40), null)
  assert.deepEqual(panToReveal(subject, viewport({zoom: 2}), 40), {x: -240, y: 0})
})

test('an already correct translation is reported as no change', () => {
  assert.equal(panToReveal(box(700, 100, 160, 80), viewport({x: -100}), 40), null)
})

test('an oversized group box reveals its header at the padding', () => {
  const huge = box(0, 0, 2000, 1600)
  assert.deepEqual(panToReveal(huge, viewport(), 40), {x: 40, y: 40})
})

test('an oversized box offset in flow units still pins its leading edge', () => {
  assert.deepEqual(panToReveal(box(500, 300, 2000, 1600), viewport(), 40), {x: -460, y: -260})
})

test('the returned translation never carries a zoom', () => {
  const result = panToReveal(box(700, 100, 160, 80), viewport(), 40)
  assert.deepEqual(Object.keys(result).sort(), ['x', 'y'])
})

test('padding larger than half the canvas is clamped, not inverted', () => {
  // A 100 px inset on a 60 px canvas would fold the visible area inside out. The inset is clamped to just under half the canvas, so the box stays inside it.
  const result = panToReveal(box(0, 0, 10, 10), viewport({width: 60, height: 60}), 100)
  assert.ok(Number.isFinite(result.x) && Number.isFinite(result.y))
  assert.ok(result.x >= 0 && result.x + 10 <= 60, 'box must stay inside the canvas')
  assert.ok(result.y >= 0 && result.y + 10 <= 60, 'box must stay inside the canvas')
})
