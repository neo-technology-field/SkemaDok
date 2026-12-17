/**
 * Pure role and classification edits for a label annotation.
 *
 * A role owns structural fields: HIERARCHY owns `classification.parent`, TAG owns
 * `classification.taggedEntities`. Everything else on the label is manual
 * annotation or collected statistics and must survive a role change untouched.
 *
 * The document uses the 2.0 shape, so classification is always present. This module reads
 * 2.0 fields only.
 */

/**
 * Applies a role change to a label in place.
 *
 * Fields that the new role cannot use are cleared. A change into a role from another also clears
 * its own field. A stale parent on an ENTITY label cannot appear as a choice the user never made.
 * Re-selecting the current role keeps its field. Loading a document does not call this method, so an
 * inconsistent saved tuple changes only on explicit role selection.
 */
export function setLabelRole(label, role) {
  const classification = label.classification
  const entering = role !== classification.role

  classification.role = role
  if (role !== 'HIERARCHY' || entering) {
    classification.parent = null
  }
  if (role !== 'TAG' || entering) {
    classification.taggedEntities = []
  }
  return label
}

/**
 * Sets the HIERARCHY parent, including an intentional clear with null.
 *
 * Deliberate difference from core LabelHierarchy: this setter records the chosen name without
 * validating the chain. A missing or removed parent, a TAG parent and a cycle can exist in an
 * edited document, and the model reports the broken chain.
 *
 * @param {object} label current-model label, mutated in place
 * @param {string|null} parent parent label name, or null for no parent
 * @returns {object} the same label, for chaining
 */
export function setClassificationParent(label, parent) {
  label.classification.parent = parent ?? null
  return label
}

/**
 * Replaces the TAG hosts, including an intentional clear with an empty list.
 *
 * @param {object} label current-model label, mutated in place
 * @param {string[]} hosts entity label names the tag applies to
 * @returns {object} the same label, for chaining
 */
export function setClassificationTaggedEntities(label, hosts) {
  label.classification.taggedEntities = Array.isArray(hosts) ? [...hosts] : []
  return label
}
