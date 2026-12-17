/**
 * Manual annotation edits on nested model paths.
 *
 * Annotations and parameter names survive re-collection and merge. Keeping write paths in one
 * module stops an editor from adding a flat 1.0 field. Every editor applies one empty-value rule:
 * an explicit clear stores empty text, not a missing key.
 */

/**
 * @param {object} entity current-model label or relationship type, mutated in place
 * @param {string} description documentation text, empty when cleared
 * @returns {object} the same entity, for chaining
 */
export function setEntityDescription(entity, description) {
  entity.annotations.description = description ?? ''
  return entity
}

/**
 * @param {object} entity current-model label or relationship type, mutated in place
 * @param {string} dataSource originating system, empty when cleared
 * @returns {object} the same entity, for chaining
 */
export function setEntityDataSource(entity, dataSource) {
  entity.annotations.dataSource = dataSource ?? ''
  return entity
}

/**
 * @param {object} property current-model property, mutated in place
 * @param {string} description documentation text, empty when cleared
 * @returns {object} the same property, for chaining
 */
export function setPropertyDescription(property, description) {
  property.annotations.description = description ?? ''
  return property
}

/**
 * @param {object} property current-model property, mutated in place
 * @param {string} dataSource originating system, empty when cleared
 * @returns {object} the same property, for chaining
 */
export function setPropertyDataSource(property, dataSource) {
  property.annotations.dataSource = dataSource ?? ''
  return property
}

/**
 * Names one pattern slot. A blank name falls back to the positional default the
 * reader supplies for unnamed legacy slots, so a slot can never become nameless.
 *
 * @param {object} parameter current-model pattern parameter, mutated in place
 * @param {string} name user-chosen slot name
 * @returns {object} the same parameter, for chaining
 */
export function setParameterName(parameter, name) {
  parameter.annotations.name = name || ('v' + (parameter.position + 1))
  return parameter
}

/**
 * @param {object} parameter current-model pattern parameter, mutated in place
 * @param {string} description documentation text, empty when cleared
 * @returns {object} the same parameter, for chaining
 */
export function setParameterDescription(parameter, description) {
  parameter.annotations.description = description ?? ''
  return parameter
}
