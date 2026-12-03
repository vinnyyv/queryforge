package io.github.vinnyyv.queryforge.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The Gemini adapter requires tool results to be valid JSON: verifies plain text is encoded and JSON passes through unchanged */
class ToolModelPayloadTest {

    private final ObjectMapper om = new ObjectMapper();

    @Test
    void markdownIsEncodedAsJsonString() throws Exception {
        String md = "## Relevant tables\n- id BIGINT";
        String payload = AgentExecutor.toModelPayload(md, om);
        assertThat(om.readValue(payload, String.class)).isEqualTo(md);
    }

    @Test
    void jsonObjectPassesThroughUnchanged() {
        String json = "{\"rowCount\":1,\"rows\":[{\"c\":\"Sports\"}]}";
        assertThat(AgentExecutor.toModelPayload(json, om)).isEqualTo(json);
    }

    @Test
    void bareNumberLikeTextIsStillEncoded() throws Exception {
        // "42" is a valid JSON scalar, but for tool errors and text it is safer to always send a string
        assertThat(om.readTree(AgentExecutor.toModelPayload("42", om)).isTextual()).isTrue();
    }

    @Test
    void nullBecomesEmptyString() {
        assertThat(AgentExecutor.toModelPayload(null, om)).isEqualTo("\"\"");
    }
}
