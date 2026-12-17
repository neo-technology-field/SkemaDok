/**
 * User-owned presentation edits for labels and relationships.
 *
 * Colour and displayed properties do not depend on role or collected statistics. They live in
 * `display` and survive role changes, re-collection and merge. Displayed property order stays the
 * user order and is never sorted here.
 */

/**
 * @param {object} label current-model label, mutated in place
 * @param {string|null} colour CSS colour value, or null for no colour
 * @returns {object} the same label, for chaining
 */
export function setLabelColour(label, colour) {
  label.display.colour = colour ?? null
  return label
}

/**
 * @param {object} entity current-model label or relationship type
 * @param {string} propertyName property name to test
 * @returns {boolean} whether the property appears on the graph entity
 */
export function isPropertyDisplayed(entity, propertyName) {
  return entity.display.properties.includes(propertyName)
}

/**
 * Adds or removes one displayed property, preserving the order of the others.
 *
 * @param {object} entity current-model label or relationship type, mutated in place
 * @param {string} propertyName property name to toggle
 * @returns {object} the same entity, for chaining
 */
export function toggleDisplayProperty(entity, propertyName) {
  const displayed = [...entity.display.properties]
  const index = displayed.indexOf(propertyName)
  if (index === -1) {
    displayed.push(propertyName)
  } else {
    displayed.splice(index, 1)
  }
  entity.display.properties = displayed
  return entity
}
