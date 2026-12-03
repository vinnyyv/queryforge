package io.github.vinnyyv.queryforge.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ToolCallJsonRepairTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void validJsonReturnedAsIs() {
        String json = "{\"sql\": \"SELECT 1\"}";
        assertThat(ToolCallJsonRepair.repair(json, mapper)).isEqualTo(json);
    }

    @Test
    void repairsMissingClosingBrace() {
        // A corrupted shape actually caught in evaluation: the closing "}" is missing
        String broken = "{\"chartType\": \"line\", \"categories\": [\"2026-01\"], "
                + "\"series\": [{\"name\": \"New users\", \"data\": [13, 12]}]";
        assertThat(ToolCallJsonRepair.repair(broken, mapper)).isEqualTo(broken + "}");
    }

    @Test
    void repairsMultipleMissingClosers() {
        String broken = "{\"series\": [{\"data\": [1, 2";
        assertThat(ToolCallJsonRepair.repair(broken, mapper)).isEqualTo(broken + "]}]}");
    }

    @Test
    void repairsUnterminatedString() {
        String broken = "{\"sql\": \"SELECT 1";
        assertThat(ToolCallJsonRepair.repair(broken, mapper)).isEqualTo(broken + "\"}");
    }

    @Test
    void bracesInsideStringsAreIgnored() {
        String json = "{\"sql\": \"SELECT '}' FROM t WHERE a = '['\"}";
        assertThat(ToolCallJsonRepair.repair(json, mapper)).isEqualTo(json);
    }

    @Test
    void escapedQuoteInsideStringHandled() {
        String broken = "{\"title\": \"He said \\\"hello";
        assertThat(ToolCallJsonRepair.repair(broken, mapper)).isEqualTo(broken + "\"}");
    }

    @Test
    void unrepairableFallsBackToEmptyObject() {
        assertThat(ToolCallJsonRepair.repair("not json at all }{", mapper)).isEqualTo("{}");
        assertThat(ToolCallJsonRepair.repair(null, mapper)).isEqualTo("{}");
        assertThat(ToolCallJsonRepair.repair("  ", mapper)).isEqualTo("{}");
    }
}
