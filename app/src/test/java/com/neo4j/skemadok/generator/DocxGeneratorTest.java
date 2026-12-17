package com.neo4j.skemadok.generator;

import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DocxGeneratorTest {

    private final DocxGenerator generator = new DocxGenerator();

    @Test
    void d01MigratedFixtureRendersCountsAnnotationsQuarterAndViewLayout() throws IOException {
        var doc = SchemaDocumentFixture.migrated();
        var dir = Files.createTempDirectory("docx-migrated-");
        try {
            var output = generator.generateForDownload(
                    doc, java.util.Map.of(), dir, GenerateOptions.defaults());

            var text = readText(output);
            assertThat(text).contains("6 nodes");
            assertThat(text).contains("2 nodes");
            assertThat(text).contains("2 relationships");
            assertThat(text).contains("Person record");
            assertThat(text).contains("CRM");
            assertThat(text).contains("quarter");
            assertThat(text).contains("Reporting quarter");
            assertThat(text).contains("People overview");
            assertThat(doc.views().getFirst().getLayout().getNodes().get("Employee"))
                    .isEqualTo(new com.neo4j.skemadok.model.NodePosition(300.0, 400.0));
        } finally {
            deleteTree(dir);
        }
    }

    private static String readText(Path file) throws IOException {
        var parts = new ArrayList<String>();
        try (var input = new FileInputStream(file.toFile());
             var document = new XWPFDocument(input)) {
            document.getParagraphs().forEach(paragraph -> parts.add(paragraph.getText()));
            for (XWPFTable table : document.getTables()) {
                table.getRows().forEach(row -> row.getTableCells()
                        .forEach(cell -> parts.add(cell.getText())));
            }
        }
        return String.join("\n", parts);
    }

    private static void deleteTree(Path dir) throws IOException {
        try (var paths = Files.walk(dir)) {
            for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
