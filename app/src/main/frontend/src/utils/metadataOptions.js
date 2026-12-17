/**
 * Presentation options for the metadata entity list.
 *
 * A node label and a relationship type can share a name. Option identity and selection include the
 * entity kind. Each option holds the current model entity reference and only the fields for its
 * kind. The wrapper derives on every render and is not part of the document.
 */

import {relDisplayName} from './format.js'

/**
 * @param {object} label current-model node label
 * @returns {object} kind-qualified presentation option
 */
export function labelOption(label) {
  return {
    key: `label:${label.name}`,
    kind: 'label',
    name: label.name,
    displayName: label.name,
    count: label.statistics.nodeCount,
    role: label.classification.role,
    entity: label,
  }
}

/**
 * @param {object} relationship current-model relationship type
 * @returns {object} kind-qualified presentation option
 */
export function relationshipOption(relationship) {
  return {
    key: `relationship:${relationship.name}`,
    kind: 'relationship',
    name: relationship.name,
    displayName: relDisplayName(relationship),
    count: relationship.statistics.count,
    role: null,
    entity: relationship,
  }
}

/**
 * Builds the grouped list options in the document's stored order.
 *
 * @param {object[]} labels current node labels
 * @param {object[]} relationshipTypes current relationship types
 * @returns {{label: string, items: object[]}[]} label and relationship groups
 */
export function buildEntityGroups(labels, relationshipTypes) {
  return [
    {label: 'Labels', items: labels.map(labelOption)},
    {label: 'Relationships', items: relationshipTypes.map(relationshipOption)},
  ]
}

/**
 * Resolves a selected option to the editor selection without guessing its kind
 * from the entity name.
 *
 * @param {object|null} option presentation option from {@link buildEntityGroups}
 * @returns {{key: string, entity: object, isLabel: boolean}|null} editor selection
 */
export function selectionForOption(option) {
  if (!option) return null
  return {key: option.key, entity: option.entity, isLabel: option.kind === 'label'}
}
