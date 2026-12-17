/**
 * Builds the display name for a relationship type, encoding variable slots.
 *
 * A plain type has `pattern: null` and returns its name unchanged. A family has a
 * pattern and returns its base with one trailing underscore removed plus each slot
 * named in position order, e.g. WORKS_FOR_{year}_{quarter}. Family status is never
 * inferred from the raw name.
 *
 * @param {object} rel current-model relationship type
 * @returns {string} human-readable relationship name
 */
export function relDisplayName(rel) {
  if (rel.pattern === null) return rel.name
  const base = rel.name.endsWith('_') ? rel.name.slice(0, -1) : rel.name
  return base + rel.pattern.parameters.map(p => `_{${p.annotations.name}}`).join('')
}

/**
 * Compact count formatter for node and relationship counts.
 * Boundaries are chosen so Math.round never overflows into the next unit
 * (e.g. 999,500 → "1M", not "1000k").
 */
export function formatCount(n) {
  if (n == null) return ''
  if (n < 1_000) return String(n)
  if (n < 10_000) return (n / 1_000).toFixed(1).replace(/\.0$/, '') + 'k'
  if (n < 999_500) return Math.round(n / 1_000) + 'k'
  if (n < 10_000_000) return (n / 1_000_000).toFixed(1).replace(/\.0$/, '') + 'M'
  if (n < 999_500_000) return Math.round(n / 1_000_000) + 'M'
  return (n / 1_000_000_000).toFixed(1).replace(/\.0$/, '') + 'B'
}
