package com.neo4j.skemadok.cli;

import com.neo4j.skemadok.collector.RelTypeGrouper;
import com.neo4j.skemadok.collector.SchemaCollector;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.model.SchemaDocument;
import com.neo4j.skemadok.schemafile.SchemaFiles;
import org.neo4j.driver.AuthToken;
import org.neo4j.driver.AuthTokens;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;

/**
 * Connects to Neo4j, introspects the schema, and writes the result to a JSON file.
 * The output file is human-readable so the customer can review what is being shared.
 *
 * <p>The thin collector uses the same current writer as the application. It never binds the
 * domain model through Jackson directly, so there is one set of required-key, ordering and
 * atomic-save rules for every producer.
 */
@Command(
        name = "collect",
        description = "Connect to Neo4j and collect schema information into a JSON file.",
        mixinStandardHelpOptions = true
)
public class CollectCommand implements Callable<Integer> {

    private static final Logger log = LoggerFactory.getLogger(CollectCommand.class);
    private final SchemaFiles files;

    @Option(names = {"-a", "--uri"}, required = true,
            description = "Neo4j Bolt URI (e.g. bolt://localhost:7687 or neo4j+s://xxxxx.databases.neo4j.io)")
    private String uri;
    @ArgGroup(multiplicity = "1")
    private AuthOptions authOptions;
    @Option(names = {"-d", "--database"}, defaultValue = "neo4j",
            description = "Target database name (default: ${DEFAULT-VALUE})")
    private String database;

    @Option(names = {"-o", "--output"}, defaultValue = "schema.json",
            description = "Output file path (default: ${DEFAULT-VALUE})")
    private Path outputFile;

    @Option(names = {"--group-threshold"},
            defaultValue = "" + RelTypeGrouper.DEFAULT_THRESHOLD,
            description = "Minimum number of instances required to collapse a family of "
                    + "parameterised relationship type names (e.g. REL_2024_01, REL_2024_02) "
                    + "into a single grouped entry. Lower values group more aggressively; "
                    + "use 0 to disable grouping entirely. (default: ${DEFAULT-VALUE})")
    private int groupThreshold;

    @Option(names = {"--group-exempt"},
            paramLabel = "BASES",
            description = "Comma-separated relationship type bases that are never grouped, "
                    + "overriding the built-in generic list (PART_OF, MEMBER_OF, BELONGS_TO, "
                    + "CONTAINS, CHILD_OF, PARENT_OF, RELATED_TO, ...). "
                    + "An empty value disables exemptions.")
    private String groupExempt;

    @Option(names = {"--group-allow"},
            paramLabel = "BASES",
            description = "Comma-separated relationship type bases that stay groupable even "
                    + "when the exemption list contains them. Applied after --group-exempt.")
    private String groupAllow;

    @Option(names = {"--distinct-value-counts"}, negatable = true, defaultValue = "true",
            fallbackValue = "true",
            description = "Collect a distinct-value count per scalar node property — capped for unconstrained "
                    + "properties, exact for uniqueness-constrained ones (default: ${DEFAULT-VALUE}). "
                    + "Disable with --no-distinct-value-counts.")
    private boolean distinctValueCounts;

    @Option(names = {"--distinct-value-cap"}, defaultValue = "1000",
            description = "Cap for the distinct-value-count query; properties with more distinct "
                    + "values than this are reported as a lower bound rather than exact. (default: ${DEFAULT-VALUE})")
    private int distinctValueCap;

    /**
     * @param files the shared current-schema file boundary the collector writes through
     */
    public CollectCommand(SchemaFiles files) {
        this.files = files;
    }

    @Override
    public Integer call() {
        log.info("Connecting to {} (database: {})…", uri, database);
        try {
            AuthToken authToken = authOptions.token != null
                    ? AuthTokens.bearer(authOptions.token)
                    : AuthTokens.basic(authOptions.basic.username, new String(authOptions.basic.password));
            var collector = new SchemaCollector(distinctValueCounts, distinctValueCap);
            SchemaDocument document = collector.collect(uri, authToken, database, groupThreshold,
                    effectiveExemptBases(groupExempt, groupAllow));

            files.write(outputFile, document);

            long grouped = document.relationshipTypes().values().stream()
                    .filter(RelationshipType::parameterised).count();
            long raw = document.relationshipTypes().values().stream()
                    .mapToLong(type -> type.parameterised() ? type.pattern().instances().size() : 1)
                    .sum();

            if (grouped > 0) {
                log.info("Collected: {} labels, {} relationship types ({} groups collapsed from {} raw types, threshold={})",
                        document.nodeLabels().size(), document.relationshipTypes().size(),
                        grouped, raw, groupThreshold);
            } else {
                log.info("Collected: {} labels, {} relationship types, {} indexes, {} constraints",
                        document.nodeLabels().size(), document.relationshipTypes().size(),
                        document.indexes().size(), document.constraints().size());
            }
            log.info("Output: {}", outputFile.toAbsolutePath());
            return 0;
        } catch (Exception e) {
            log.error("Collection failed: {}", e.getMessage());
            return 1;
        }
    }

    /**
     * Resolves the exemption bases from the raw option. An absent option keeps the built-in
     * generic list, an empty value disables exemptions, and a present value replaces the list.
     */
    static Set<String> parseExemptBases(String raw) {
        if (raw == null) return RelTypeGrouper.DEFAULT_EXEMPT_BASES;
        if (raw.isBlank()) return Set.of();
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(base -> !base.isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Resolves the effective exemption bases. The allow list removes bases from the chosen
     * exemption list, so a default-exempt generic base such as PART_OF can group again.
     */
    static Set<String> effectiveExemptBases(String rawExempt, String rawAllow) {
        var exempt = parseExemptBases(rawExempt);
        if (rawAllow == null || rawAllow.isBlank()) return exempt;
        var allowed = Arrays.stream(rawAllow.split(","))
                .map(CollectCommand::normaliseBase)
                .filter(base -> !base.isEmpty())
                .collect(Collectors.toSet());
        if (allowed.isEmpty()) return exempt;
        return exempt.stream()
                .filter(base -> !allowed.contains(normaliseBase(base)))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String normaliseBase(String base) {
        var normalised = base.trim().toUpperCase(Locale.ROOT);
        while (normalised.endsWith("_")) {
            normalised = normalised.substring(0, normalised.length() - 1);
        }
        return normalised;
    }

    static class AuthOptions {
        @ArgGroup(exclusive = false, multiplicity = "1")
        BasicAuth basic;

        @Option(names = {"--token"},
                description = "Bearer token for SSO-enabled Neo4j instances. Obtain from Neo4j Browser "
                        + "or your identity provider before running this command.")
        String token;

        static class BasicAuth {
            @Option(names = {"-u", "--username"}, required = true, description = "Database username")
            String username;

            @Option(names = {"-p", "--password"}, required = true, description = "Database password",
                    interactive = true, arity = "0..1")
            char[] password;
        }
    }
}
