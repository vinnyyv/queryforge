package io.github.vinnyyv.queryforge.rag;

import io.github.vinnyyv.queryforge.rag.SchemaModel.Col;
import io.github.vinnyyv.queryforge.rag.SchemaModel.DimValue;
import io.github.vinnyyv.queryforge.rag.SchemaModel.Tbl;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Unit tests for the pieces of introspection that do not need a database. */
class IntrospectedSchemaCatalogTest {

    @Test
    void parsesEnumAndSetValuesIncludingEscapedQuotes() {
        assertThat(IntrospectedSchemaCatalog.parseEnumValues("enum('G','PG','PG-13','R','NC-17')"))
                .containsExactly("G", "PG", "PG-13", "R", "NC-17");
        assertThat(IntrospectedSchemaCatalog.parseEnumValues("set('Trailers','Behind the Scenes')"))
                .containsExactly("Trailers", "Behind the Scenes");
        assertThat(IntrospectedSchemaCatalog.parseEnumValues("enum('it''s','ok')")).containsExactly("it's", "ok");
    }

    @Test
    void buildsTableColumnAndValueDocumentsInEnglish() {
        Tbl film = new Tbl("film", "table", "~1000 rows; referenced by inventory",
                List.of(new Col("film_id", "smallint unsigned", "primary key"),
                        new Col("rating", "enum('G','PG')", "one of G, PG")));
        var catalog = new IntrospectedSchemaCatalog("sakila", "", List.of(film),
                List.of(new DimValue("film.rating", "film.rating", List.of("G", "PG"), "ENUM values")));

        assertThat(catalog.documents()).extracting(SchemaModel.SchemaDoc::id)
                .containsExactly("table:film", "col:film.film_id", "col:film.rating", "value:film.rating");
        assertThat(catalog.documents().getFirst().text()).contains("Table film", "~1000 rows").doesNotContain("referenced by");
        assertThat(catalog.table("film").orElseThrow().purpose()).contains("referenced by inventory");
        assertThat(catalog.table("FILM")).isPresent();
        assertThat(catalog.domainDescription()).contains("sakila");
        assertThat(catalog.searchHint()).contains("English");
    }
}
