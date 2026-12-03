package io.github.vinnyyv.queryforge.agent;

import java.util.List;

/**
 * Final result of one agent run.
 *
 * @param success     whether a conclusion was reached (false: round limit or too many consecutive SQL failures)
 * @param answer      the final answer shown to the user
 * @param sql         the last successfully executed SQL (may be null, e.g. for chit-chat)
 * @param queryResult that SQL's result as a JSON string
 * @param chartOption the last successfully generated ECharts option JSON (null when no chart)
 * @param steps       the full execution trace
 */
public record AgentResult(boolean success, String answer, String sql, String queryResult,
                          String chartOption, List<AgentStep> steps) {
}
