package io.github.vinnyyv.queryforge.rag;

import org.springframework.ai.document.Document;

import java.util.List;
import java.util.Map;

/**
 * Data model shared by the schema catalog, the retriever and the schema_search tool.
 * A {@link SchemaCatalog} produces these objects (for example by reading MySQL metadata).
 */
public final class SchemaModel {

    private SchemaModel() {
    }

    /** One column: name, SQL type, and notes (primary key, foreign key target, allowed values, comment). */
    public record Col(String name, String type, String comment) {
    }

    /** One table or view. {@code kind} is "table" or "view"; {@code purpose} holds the comment and row estimate. */
    public record Tbl(String name, String kind, String purpose, List<Col> cols) {
    }

    /** The known values of a column, used to link words in a question to the column that holds them. */
    public record DimValue(String column, String dimName, List<String> values, String note) {
    }

    /** One retrieval document with the metadata used to group results. {@code type} is table, column or value. */
    public record SchemaDoc(String id, String type, String table, String name, String text) {
        public Document toDocument() {
            return Document.builder()
                    .id(id)
                    .text(text)
                    .metadata(Map.of("type", type, "name", name, "table", table))
                    .build();
        }
    }
}
