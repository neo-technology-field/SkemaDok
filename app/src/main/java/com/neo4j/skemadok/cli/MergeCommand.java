package com.neo4j.skemadok.cli;

import com.neo4j.skemadok.merge.MergeConflictException;
import com.neo4j.skemadok.merge.SchemaMerger;
import com.neo4j.skemadok.model.NodeLabel;
import com.neo4j.skemadok.model.RelationshipType;
import com.neo4j.skemadok.schemafile.SchemaFiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.nio.file.Path;
import java.util.concurrent.Callable;

/**
 * Merges a fresh schema snapshot into an existing annotated schema file.
 *
 * <p>Both inputs are opened through the file facade, so a legacy annotated file is migrated
 * in memory before the merge. New labels and relationships are added, removed ones are
 * flagged but not deleted, and user annotations are preserved. The output is written
 * explicitly and only after the merge succeeds.
 */
@Command(
        name = "merge",
        description = "Merge a new schema snapshot into an existing annotated schema file.",
        mixinStandardHelpOptions = true
)
public class MergeCommand implements Callable<Integer> {

    private static final Logger log = LoggerFactory.getLogger(MergeCommand.class);
    private final SchemaMerger merger;
    private final SchemaFiles files;
    @Parameters(index = "0", description = "Existing annotated schema file (target of merge)")
    private Path existingFile;
    @Parameters(index = "1", description = "New schema snapshot to merge in")
    private Path newFile;
    @Option(names = {"-o", "--output"},
            description = "Output file (default: overwrites the existing file)")
    private Path outputFile;

    public MergeCommand(SchemaMerger merger, SchemaFiles files) {
        this.merger = merger;
        this.files = files;
    }

    @Override
    public Integer call() {
        try {
            var existing = files.read(existingFile);
            var incoming = files.read(newFile);
            var merged = merger.merge(existing, incoming);

            Path target = outputFile != null ? outputFile : existingFile;
            files.write(target, merged);

            long removedLabels = merged.nodeLabels().values().stream().filter(NodeLabel::removed).count();
            long removedTypes = merged.relationshipTypes().values().stream()
                    .filter(RelationshipType::removed).count();

            log.info("Merged: {} labels, {} relationship types",
                    merged.nodeLabels().size(), merged.relationshipTypes().size());
            if (removedLabels > 0 || removedTypes > 0) {
                log.warn("{} label(s) and {} relationship type(s) no longer exist "
                        + "(flagged with removed:true, not deleted)", removedLabels, removedTypes);
            }
            log.info("Output: {}", target.toAbsolutePath());
            return 0;
        } catch (MergeConflictException e) {
            log.error("{}", e.getMessage());
            return 1;
        } catch (Exception e) {
            log.error("Merge failed: {}", e.getMessage());
            return 1;
        }
    }
}
