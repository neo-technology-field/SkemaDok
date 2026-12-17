package com.neo4j.skemadok;

import com.neo4j.skemadok.cli.CollectCommand;
import com.neo4j.skemadok.cli.CollectorCommand;
import com.neo4j.skemadok.schemafile.SchemaFiles;
import com.neo4j.skemadok.schemafile.SchemaJson;
import picocli.CommandLine;

/**
 * Entry point for the thin collector JAR. There is no Spring context and no web server.
 *
 * <p>The collector writes through the shared schema-file boundary, so the file format,
 * migration and atomic replacement rules are the same ones the full application uses.
 */
public class CollectorApplication {

    public static void main(String[] args) {
        var files = SchemaFiles.standard(new SchemaJson());

        CommandLine.IFactory factory = new CommandLine.IFactory() {
            @Override
            public <K> K create(Class<K> clazz) throws Exception {
                if (clazz == CollectCommand.class) {
                    return clazz.cast(new CollectCommand(files));
                }
                return CommandLine.defaultFactory().create(clazz);
            }
        };

        System.exit(new CommandLine(new CollectorCommand(), factory).execute(args));
    }
}
