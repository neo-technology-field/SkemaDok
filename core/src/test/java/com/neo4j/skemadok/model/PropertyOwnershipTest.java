package com.neo4j.skemadok.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the pure property-ownership rules, including the acceptance cases M08 and M09.
 * Attribution decides which label owns a combination property and how nullable evidence
 * is trusted. The collector keeps only the database-row decoding.
 */
class PropertyOwnershipTest {

    // M08: base properties stay with the base label 

    @Test
    void combinationPropertyGoesToTheMostSpecificMemberAndStaysNullable() {
        var base = new LabelCount("Base", 100);
        var detail = new LabelCount("Detail", 10);

        var collected = PropertyOwnership.assign(
                List.of(base, detail),
                List.of(
                        observation(List.of("Base"), "name", true, "String"),
                        observation(List.of("Base", "Detail"), "code", true, "Long")));

        assertEquals(List.of("Base", "Detail"), names(collected));

        var baseProperties = collected.get(0).properties();
        assertEquals(List.of("name"), propertyNames(baseProperties));
        assertFalse(baseProperties.get("name").statistics().nullable());

        var detailProperties = collected.get(1).properties();
        assertEquals(List.of("code"), propertyNames(detailProperties));
        assertTrue(detailProperties.get("code").statistics().nullable(),
                "combination-only mandatory flags cannot make a label property non-nullable");
        assertEquals(List.of("Long"), detailProperties.get("code").statistics().types());

        assertSame(base, collected.get(0).population());
        assertSame(detail, collected.get(1).population());
    }

    @Test
    void aPropertyAlreadyOwnedByASingleLabelStaysWithThatLabel() {
        var base = new LabelCount("Base", 100);
        var detail = new LabelCount("Detail", 10);

        var collected = PropertyOwnership.assign(
                List.of(base, detail),
                List.of(
                        observation(List.of("Base"), "name", true, "String"),
                        observation(List.of("Base", "Detail"), "name", false, "Long")));

        assertEquals(List.of("name"), propertyNames(collected.get(0).properties()));
        assertEquals(List.of("Long", "String"),
                collected.get(0).properties().get("name").statistics().types());
        assertFalse(collected.get(0).properties().get("name").statistics().nullable());
        assertTrue(collected.get(1).properties().isEmpty());
    }

    @Test
    void observedTypesAreUnionSorted() {
        var base = new LabelCount("Base", 100);

        var collected = PropertyOwnership.assign(
                List.of(base),
                List.of(
                        observation(List.of("Base"), "value", true, "String", "Long"),
                        observation(List.of("Base"), "value", true, "Long", "Boolean")));

        assertEquals(List.of("Boolean", "Long", "String"),
                collected.getFirst().properties().get("value").statistics().types());
    }

    // M09: deterministic tie-breaking 

    @Test
    void equalPopulationsTieBreakByExactName() {
        var zulu = new LabelCount("Zulu", 10);
        var alpha = new LabelCount("Alpha", 10);

        var collected = PropertyOwnership.assign(
                List.of(zulu, alpha),
                List.of(observation(List.of("Zulu", "Alpha"), "shared", true, "String")));

        assertEquals(List.of("Alpha", "Zulu"), names(collected));
        assertEquals(List.of("shared"), propertyNames(collected.get(0).properties()));
        assertTrue(collected.get(1).properties().isEmpty());
    }

    @Test
    void ownershipAndOrderAreDeterministicForAnyInputOrder() {
        var zulu = new LabelCount("Zulu", 10);
        var alpha = new LabelCount("Alpha", 10);
        var observations = List.of(observation(List.of("Zulu", "Alpha"), "shared", true, "String"));

        var first = PropertyOwnership.assign(List.of(zulu, alpha), observations);
        var second = PropertyOwnership.assign(List.of(alpha, zulu), observations);

        assertEquals(first, second);
        assertEquals(names(first), names(second));
        assertEquals(propertyNames(first.get(0).properties()), propertyNames(second.get(0).properties()));
    }

    // nullable evidence rules 

    @Test
    void nullableIsFalseOnlyWhenEverySingleLabelObservationIsMandatory() {
        var base = new LabelCount("Base", 100);
        var allMandatory = new LabelCount("Mandatory", 10);

        var collected = PropertyOwnership.assign(
                List.of(base, allMandatory),
                List.of(
                        observation(List.of("Base"), "value", true, "String"),
                        observation(List.of("Base"), "value", false, "String"),
                        observation(List.of("Mandatory"), "value", true, "String")));

        assertTrue(collected.get(0).properties().get("value").statistics().nullable());
        assertFalse(collected.get(1).properties().get("value").statistics().nullable());
    }

    @Test
    void aCombinationMandatoryFlagIsIgnoredForNullable() {
        var base = new LabelCount("Base", 100);
        var detail = new LabelCount("Detail", 10);

        var collected = PropertyOwnership.assign(
                List.of(base, detail),
                List.of(observation(List.of("Base", "Detail"), "code", true, "String")));

        assertTrue(collected.get(1).properties().get("code").statistics().nullable());
    }

    @Test
    void propertiesStartWithUnknownDistinctCountsAndEmptyAnnotations() {
        var base = new LabelCount("Base", 100);

        var property = PropertyOwnership.assign(
                List.of(base),
                List.of(observation(List.of("Base"), "name", true, "String")))
                .getFirst().properties().get("name");

        assertEquals(DistinctCount.unknown(), property.statistics().distinctCount());
        assertEquals(new Annotations("", ""), property.annotations());
    }

    // completeness and validation 

    @Test
    void everyRegisteredLabelIsReturnedOnceInNameOrder() {
        var zulu = new LabelCount("Zulu", 1);
        var alpha = new LabelCount("Alpha", 2);

        var collected = PropertyOwnership.assign(List.of(zulu, alpha), List.of());

        assertEquals(List.of("Alpha", "Zulu"), names(collected));
        assertTrue(collected.get(0).properties().isEmpty());
        assertTrue(collected.get(1).properties().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> collected.clear());
    }

    @Test
    void blankPropertyNamesContributeNoProperty() {
        var base = new LabelCount("Base", 100);

        var collected = PropertyOwnership.assign(
                List.of(base),
                List.of(observation(List.of("Base"), "", true, "String")));

        assertTrue(collected.getFirst().properties().isEmpty());
    }

    @Test
    void observationsMustNameRegisteredLabels() {
        var base = new LabelCount("Base", 100);

        var failure = assertThrows(IllegalArgumentException.class,
                () -> PropertyOwnership.assign(
                        List.of(base),
                        List.of(observation(List.of("Ghost"), "name", true, "String"))));

        assertTrue(failure.getMessage().contains("Ghost"));
    }

    @Test
    void duplicateLabelCountsAreRejected() {
        var failure = assertThrows(IllegalArgumentException.class,
                () -> PropertyOwnership.assign(
                        List.of(new LabelCount("Base", 100), new LabelCount("Base", 10)),
                        List.of()));

        assertTrue(failure.getMessage().contains("Base"));
    }

    @Test
    void labelCountsFollowIdentityAndCountRules() {
        assertThrows(IllegalArgumentException.class, () -> new LabelCount("", 1));
        assertThrows(IllegalArgumentException.class, () -> new LabelCount("Base", -1));
    }

    @Test
    void observationsRequireAtLeastOneLabelAndCopyTheirLists() {
        assertThrows(IllegalArgumentException.class,
                () -> observation(List.of(), "name", true, "String"));

        var labels = new ArrayList<>(List.of("Base"));
        var types = new ArrayList<>(List.of("String"));
        var observation = new PropertyObservation(labels, "name", types, true);

        labels.clear();
        types.clear();

        assertEquals(List.of("Base"), observation.labels());
        assertEquals(List.of("String"), observation.types());
    }

    @Test
    void observationsRejectNullListsAndNames() {
        assertThrows(NullPointerException.class,
                () -> new PropertyObservation(null, "name", List.of("String"), true));
        assertThrows(NullPointerException.class,
                () -> new PropertyObservation(List.of("Base"), null, List.of("String"), true));
        assertThrows(NullPointerException.class,
                () -> new PropertyObservation(List.of("Base"), "name", null, true));
    }

    @Test
    void blankObservationPropertyNameIsAllowed() {
        var observation = new PropertyObservation(List.of("Base"), " ", List.of("String"), true);

        assertEquals(" ", observation.propertyName());
    }

    @Test
    void assignRejectsNullInputs() {
        assertThrows(NullPointerException.class, () -> PropertyOwnership.assign(null, List.of()));
        assertThrows(NullPointerException.class,
                () -> PropertyOwnership.assign(List.of(new LabelCount("Base", 1)), null));
    }

    // fixtures 

    private static List<String> names(List<CollectedLabel> collected) {
        return collected.stream().map(label -> label.population().label()).toList();
    }

    private static List<String> propertyNames(Properties properties) {
        return properties.values().stream().map(Property::name).toList();
    }

    private static PropertyObservation observation(List<String> labels, String propertyName,
            boolean mandatory, String... types) {
        return new PropertyObservation(labels, propertyName, List.of(types), mandatory);
    }
}
