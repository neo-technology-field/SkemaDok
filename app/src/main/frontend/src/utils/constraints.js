/**
 * Constraint and index lookups for the canvas.
 *
 * Root arrays store constraints and indexes once with an explicit entity kind. A node label and a
 * relationship type with the same name never share a lookup. Composite uniqueness data comes from
 * the same root constraints. The frontend keeps no per-label copy.
 *
 * The Java file boundary normalises constraint types, so the frontend matches current tokens only.
 */

/** Constraint kinds that enforce uniqueness, and can therefore carry tuple counts. */
const UNIQUENESS_CONSTRAINT_TYPES = new Set([
  'NODE_PROPERTY_UNIQUENESS',
  'RELATIONSHIP_PROPERTY_UNIQUENESS',
  'NODE_KEY',
  'RELATIONSHIP_KEY',
])

/**
 * @param {object[]} constraints root constraints
 * @param {'NODE'|'RELATIONSHIP'} kind entity kind to match
 * @param {string} entityName label or relationship name
 * @returns {object[]} constraints declared on that entity
 */
export function constraintsFor(constraints, kind, entityName) {
  return constraints.filter(c => c.target.kind === kind && c.target.names.includes(entityName))
}

/**
 * @param {object[]} indexes root indexes
 * @param {'NODE'|'RELATIONSHIP'} kind entity kind to match
 * @param {string} entityName label or relationship name
 * @returns {object[]} indexes declared on that entity
 */
export function indexesFor(indexes, kind, entityName) {
  return indexes.filter(index => index.target.kind === kind && index.target.names.includes(entityName))
}

/**
 * Composite uniqueness constraints on a node label, with their tuple statistics. The root
 * constraints are the only definition.
 *
 * @param {object[]} constraints root constraints
 * @param {string} labelName node label name
 * @returns {object[]} node uniqueness constraints with more than one property
 */
export function compositeConstraintsForLabel(constraints, labelName) {
  return constraintsFor(constraints, 'NODE', labelName)
      .filter(c => UNIQUENESS_CONSTRAINT_TYPES.has(c.type) && c.properties.length > 1)
}

/**
 * Whether an index draws the indexed underline for one property. LOOKUP indexes
 * cover every token rather than a named property, so they never mark one.
 *
 * @param {object[]} indexes root indexes already narrowed to the entity
 * @param {string} propertyName property name to test
 * @returns {boolean} whether the property is indexed
 */
export function isPropertyIndexed(indexes, propertyName) {
  return indexes.some(index =>
      index.type !== 'LOOKUP' && index.state === 'ONLINE' && index.properties.includes(propertyName))
}

/**
 * @param {object[]} constraints root constraints already narrowed to the entity
 * @param {string} propertyName property name to test
 * @returns {boolean} whether a uniqueness constraint covers the property
 */
export function isPropertyConstrained(constraints, propertyName) {
  return constraints.some(c =>
      UNIQUENESS_CONSTRAINT_TYPES.has(c.type) && c.properties.includes(propertyName))
}
