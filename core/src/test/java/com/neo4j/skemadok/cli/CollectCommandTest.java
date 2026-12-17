package com.neo4j.skemadok.cli;

import com.neo4j.skemadok.schemafile.SchemaFiles;
import com.neo4j.skemadok.schemafile.SchemaJson;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.lang.reflect.Field;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The distinct-value switch is negatable and default-on. Picocli needs an explicit
 * fallback value before it can turn a default-true flag off through {@code --no-...}.
 */
class CollectCommandTest {

    private static boolean parseDistinctFlag(String... extraArgs) throws Exception {
        var command = new CollectCommand(SchemaFiles.standard(new SchemaJson()));
        var args = new String[extraArgs.length + 6];
        args[0] = "-a";
        args[1] = "bolt://localhost:7687";
        args[2] = "-u";
        args[3] = "neo4j";
        args[4] = "-p";
        args[5] = "secret";
        System.arraycopy(extraArgs, 0, args, 6, extraArgs.length);
        new CommandLine(command).parseArgs(args);
        Field field = CollectCommand.class.getDeclaredField("distinctValueCounts");
        field.setAccessible(true);
        return field.getBoolean(command);
    }

    @Test
    void distinctValueCountsAreOnByDefault() throws Exception {
        assertTrue(parseDistinctFlag());
    }

    @Test
    void noDistinctValueCountsSwitchesCollectionOff() throws Exception {
        assertFalse(parseDistinctFlag("--no-distinct-value-counts"));
    }

    @Test
    void absentGroupExemptUsesBuiltInDefaults() {
        assertTrue(CollectCommand.parseExemptBases(null).contains("PART_OF"));
        assertTrue(CollectCommand.parseExemptBases(null).contains("MEMBER_OF"));
    }

    @Test
    void groupExemptReplacesBuiltInDefaults() {
        assertEquals(Set.of("PART_OF", "MEMBER_OF"), CollectCommand.parseExemptBases("PART_OF, MEMBER_OF"));
    }

    @Test
    void emptyGroupExemptDisablesExemptions() {
        assertTrue(CollectCommand.parseExemptBases("").isEmpty());
    }

    @Test
    void groupAllowRemovesBaseFromDefaultExemptions() {
        var effective = CollectCommand.effectiveExemptBases(null, "PART_OF");
        assertFalse(effective.contains("PART_OF"));
        assertTrue(effective.contains("MEMBER_OF"));
    }

    @Test
    void groupAllowIgnoresCaseAndTrailingUnderscore() {
        var effective = CollectCommand.effectiveExemptBases(null, "part_of_");
        assertFalse(effective.contains("PART_OF"));
    }

    @Test
    void groupAllowAppliesAfterCustomGroupExempt() {
        var effective = CollectCommand.effectiveExemptBases("PART_OF,MEMBER_OF", "PART_OF");
        assertEquals(Set.of("MEMBER_OF"), effective);
    }

    @Test
    void groupAllowDoesNothingWithoutExemptions() {
        assertTrue(CollectCommand.effectiveExemptBases("", "PART_OF").isEmpty());
    }
}
