package io.github.vinnyyv.queryforge.rag;

import io.github.vinnyyv.queryforge.rag.SchemaModel.Col;
import io.github.vinnyyv.queryforge.rag.SchemaModel.DimValue;
import io.github.vinnyyv.queryforge.rag.SchemaModel.Tbl;

import java.util.List;

/** Small hand-built catalogs for unit tests that must not touch a database. */
public final class TestCatalogs {

    private TestCatalogs() {
    }

    private static Tbl table(String name, String purpose, Col... cols) {
        return new Tbl(name, "table", purpose, List.of(cols));
    }

    private static Col col(String name, String type, String notes) {
        return new Col(name, type, notes);
    }

    /** A cut-down version of the Sakila DVD-rental schema, shaped like what IntrospectedSchemaCatalog produces. */
    public static SchemaCatalog sakilaLike() {
        List<Tbl> tables = List.of(
                table("film", "~1000 rows; referenced by inventory, film_category, film_actor",
                        col("film_id", "smallint unsigned", "primary key"),
                        col("title", "varchar(128)", ""),
                        col("rental_rate", "decimal(4,2)", ""),
                        col("rating", "enum('G','PG','PG-13','R','NC-17')", "one of G, PG, PG-13, R, NC-17")),
                table("category", "~16 rows; referenced by film_category",
                        col("category_id", "tinyint unsigned", "primary key"),
                        col("name", "varchar(25)", "")),
                table("film_category", "~1000 rows",
                        col("film_id", "smallint unsigned", "primary key; foreign key → film.film_id"),
                        col("category_id", "tinyint unsigned", "primary key; foreign key → category.category_id")),
                table("inventory", "~4581 rows; referenced by rental",
                        col("inventory_id", "mediumint unsigned", "primary key"),
                        col("film_id", "smallint unsigned", "foreign key → film.film_id"),
                        col("store_id", "tinyint unsigned", "foreign key → store.store_id")),
                table("rental", "~16044 rows; referenced by payment",
                        col("rental_id", "int", "primary key"),
                        col("rental_date", "datetime", ""),
                        col("inventory_id", "mediumint unsigned", "foreign key → inventory.inventory_id"),
                        col("customer_id", "smallint unsigned", "foreign key → customer.customer_id"),
                        col("return_date", "datetime", "")),
                table("payment", "~16044 rows",
                        col("payment_id", "smallint unsigned", "primary key"),
                        col("customer_id", "smallint unsigned", "foreign key → customer.customer_id"),
                        col("rental_id", "int", "foreign key → rental.rental_id"),
                        col("amount", "decimal(5,2)", ""),
                        col("payment_date", "datetime", "")),
                table("customer", "~599 rows",
                        col("customer_id", "smallint unsigned", "primary key"),
                        col("first_name", "varchar(45)", ""),
                        col("last_name", "varchar(45)", ""),
                        col("address_id", "smallint unsigned", "foreign key → address.address_id")),
                table("address", "~603 rows",
                        col("address_id", "smallint unsigned", "primary key"),
                        col("city_id", "smallint unsigned", "foreign key → city.city_id")),
                table("city", "~600 rows",
                        col("city_id", "smallint unsigned", "primary key"),
                        col("city", "varchar(50)", ""),
                        col("country_id", "smallint unsigned", "foreign key → country.country_id")),
                table("country", "~109 rows",
                        col("country_id", "smallint unsigned", "primary key"),
                        col("country", "varchar(50)", "")));
        List<DimValue> dims = List.of(
                new DimValue("film.rating", "film.rating", List.of("G", "PG", "PG-13", "R", "NC-17"), "ENUM values"),
                new DimValue("category.name", "category.name", List.of("Action", "Comedy", "Sports", "Sci-Fi"),
                        "sampled distinct values"));
        return new IntrospectedSchemaCatalog("sakila",
                "the Sakila sample database of a DVD rental business", tables, dims);
    }
}
