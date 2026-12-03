package io.github.vinnyyv.queryforge.rag;

import io.github.vinnyyv.queryforge.rag.SchemaModel.DimValue;
import io.github.vinnyyv.queryforge.rag.SchemaModel.SchemaDoc;
import io.github.vinnyyv.queryforge.rag.SchemaModel.Tbl;

import java.util.List;
import java.util.Optional;

/**
 * What the agent knows about the database it queries. The only implementation today is
 * {@link IntrospectedSchemaCatalog}, which learns tables, columns, keys and value lists from MySQL metadata at
 * startup, so the agent works on any MySQL database. The interface keeps retrieval, schema_search rendering,
 * prompts and the Critic independent of where the catalog comes from (for example a hand-written catalog).
 */
public interface SchemaCatalog {

    /** Short name of the catalog source, e.g. "introspected" */
    String source();

    /** Database (schema) name the agent queries, e.g. sakila */
    String databaseName();

    /** One-sentence description of the domain, used in the system prompt */
    String domainDescription();

    /** Retrieval documents at several granularities: tables, columns and value lists */
    List<SchemaDoc> documents();

    Optional<Tbl> table(String name);

    /** Known value sets per column, used for deterministic entity linking */
    List<DimValue> dimValues();

    /** Domain-specific SQL rules appended to the system prompt (may be empty) */
    List<String> promptRules();

    /** Domain-specific hard errors the Critic should check (may be empty) */
    List<String> criticChecks();

    /** How the model should phrase schema_search queries for this catalog */
    String searchHint();

    /** Language of the descriptions inside the catalog (shown in schema_search output) */
    String descriptionLanguage();
}
