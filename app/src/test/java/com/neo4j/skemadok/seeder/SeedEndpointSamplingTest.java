package com.neo4j.skemadok.seeder;

import com.neo4j.skemadok.generation.NodeIdRange;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * G03 boundary evidence at the Bolt executor's endpoint sampling and partition seams.
 *
 * <p>The methods are the executor's own sampling and split routines. The assertions use a
 * fixed seed and single-ID or small ranges so inclusion and exclusion stay deterministic
 * rather than statistical.
 */
class SeedEndpointSamplingTest {

    private static long total(List<NodeIdRange> ranges) {
        return ranges.stream().mapToLong(NodeIdRange::size).sum();
    }

    private static Set<Long> ids(List<NodeIdRange> ranges) {
        return ranges.stream()
                .flatMapToLong(range -> LongStream.range(
                        range.startInclusive(), range.endExclusive()))
                .boxed()
                .collect(Collectors.toSet());
    }

    @Test
    void g03SamplesOnlyTheUnionOfSeparatedRangesWithNonZeroStarts() {
        var ranges = List.of(new NodeIdRange(10, 13), new NodeIdRange(13, 13),
                new NodeIdRange(20, 23));
        var rng = new SplittableRandom(42L);
        var sampled = new HashSet<Long>();
        for (int i = 0; i < 200; i++) {
            sampled.add(SeedExecutor.sampleSeedId(ranges, total(ranges), rng));
        }

        assertEquals(ids(ranges), sampled);
        assertFalse(sampled.contains(13L), "the empty range's start is not a member");
        assertFalse(sampled.contains(19L), "an ID from the gap must never be sampled");
        assertFalse(sampled.contains(23L), "the exclusive end must never be sampled");
    }

    @Test
    void g03SingleIdRangeAlwaysSamplesThatId() {
        var ranges = List.of(new NodeIdRange(42, 43));
        var rng = new SplittableRandom(7L);

        for (int i = 0; i < 20; i++) {
            assertEquals(42L, SeedExecutor.sampleSeedId(ranges, total(ranges), rng));
        }
    }

    @Test
    void g03SplittingPreservesThePartitionedPopulationWithoutGapsOrExclusiveEnds() {
        var ranges = List.of(new NodeIdRange(10, 17), new NodeIdRange(30, 33));
        var sourceIds = ids(ranges);

        var parts = SeedExecutor.splitRanges(ranges, 4);

        assertEquals(4, parts.size());
        assertEquals(total(ranges), parts.stream().mapToLong(SeedEndpointSamplingTest::total).sum());
        var covered = new HashSet<Long>();
        for (var part : parts) {
            var partIds = ids(part);
            assertEquals(total(part), partIds.size());
            assertTrue(sourceIds.containsAll(partIds),
                    "a partition must stay inside the source ranges");
            assertTrue(Collections.disjoint(covered, partIds),
                    "partitions must not share an ID");
            covered.addAll(partIds);
        }
        assertEquals(sourceIds, covered);
    }

    @Test
    void g03EmptyRangesHaveNoPopulationAndProduceNoSamplingInput() {
        var empty = new NodeIdRange(7, 7);

        assertEquals(0L, total(List.of(empty)));

        var parts = SeedExecutor.splitRanges(List.of(empty), 3);

        assertEquals(3, parts.size());
        assertTrue(parts.stream().allMatch(List::isEmpty));
        assertEquals(0L, parts.stream().mapToLong(SeedEndpointSamplingTest::total).sum());
    }
}
