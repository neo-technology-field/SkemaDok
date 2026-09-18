package com.neo4j.skemadok.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.neo4j.skemadok.collector.RelTypeGrouper;
import com.neo4j.skemadok.collector.SchemaCollector;
import com.neo4j.skemadok.model.RelationshipTypeInfo;
import com.neo4j.skemadok.model.SchemaDocument;
import org.neo4j.driver.AuthToken;
import org.neo4j.driver.AuthTokens;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.nio.file.Path;
import java.util.concurrent.Callable;

/**
 * Connects to Neo4j, introspects the schema, and writes the result to a JSON file.
 * The output file is human-readable so the customer can review what is being shared.
 */
@Command(
        name = "collect",
        description = "Connect to Neo4j and collect schema information into a JSON file.",
        mixinStandardHelpOptions = true
)
public class CollectCommand implements Callable<Integer> {

    private static final Logger log = LoggerFactory.getLogger(CollectCommand.class);

    @Option(names = {"-a", "--uri"}, required = true,
            description = "Neo4j Bolt URI (e.g. bolt://localhost:7687 or neo4j+s://xxxxx.databases.neo4j.io)")
    private String uri;

    @ArgGroup(multiplicity = "1")
    private AuthOptions authOptions;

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

    @Option(names = {"--distinct-value-counts"}, negatable = true, defaultValue = "true",
            description = "Collect a capped distinct-value count per scalar node property "
                    + "(default: ${DEFAULT-VALUE}). Disable with --no-distinct-value-counts.")
    private boolean distinctValueCounts;

    @Option(names = {"--distinct-value-cap"}, defaultValue = "1000",
            description = "Cap for the distinct-value-count query; properties with more distinct "
                    + "values than this are reported as capped rather than exact. (default: ${DEFAULT-VALUE})")
    private int distinctValueCap;

    private final ObjectMapper objectMapper;

    public CollectCommand(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public Integer call() {
        log.info("Connecting to {} (database: {})…", uri, database);
        try {
            AuthToken authToken = authOptions.token != null
                    ? AuthTokens.bearer(authOptions.token)
                    : AuthTokens.basic(authOptions.basic.username, new String(authOptions.basic.password));
            var collector = new SchemaCollector(distinctValueCounts, distinctValueCap);
            SchemaDocument doc = collector.collect(uri, authToken, database, groupThreshold);
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(outputFile.toFile(), doc);

            long grouped = doc.getRelationshipTypes().stream().filter(RelationshipTypeInfo::isParameterized).count();
            long raw = doc.getRelationshipTypes().stream()
                    .mapToLong(r -> r.isParameterized() ? r.getInstances().size() : 1).sum();

            if (grouped > 0) {
                log.info("Collected: {} labels, {} relationship types ({} groups collapsed from {} raw types, threshold={})",
                        doc.getNodeLabels().size(), doc.getRelationshipTypes().size(), grouped, raw, groupThreshold);
            } else {
                log.info("Collected: {} labels, {} relationship types, {} indexes, {} constraints",
                        doc.getNodeLabels().size(), doc.getRelationshipTypes().size(),
                        doc.getIndexes().size(), doc.getConstraints().size());
            }
            log.info("Output: {}", outputFile.toAbsolutePath());
            return 0;
        } catch (Exception e) {
            log.error("Collection failed: {}", e.getMessage());
            return 1;
        }
    }
}
