package io.github.vinnyyv.queryforge.agent;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Bracket-balancing repair for streamed tool-call arguments.
 * <p>
 * Streaming providers occasionally drop the tail of tool-call arguments (about 1 in 20 in tests with one provider,
 * typically a missing closing "}"). Sending corrupt JSON back is rejected with a 400 and kills the whole
 * ReAct loop, so this does a minimal repair:
 * one scan closes unterminated quotes and brackets; if that fails it falls back to "{}", and the tool then reports
 * "arguments are not valid JSON" to the model, which goes through the normal self-correction path.
 */
final class ToolCallJsonRepair {

    private ToolCallJsonRepair() {
    }

    /** Returns valid JSON that is safe to send back to the model API: the original, a tail repair, or "{}" as a fallback */
    static String repair(String arguments, ObjectMapper objectMapper) {
        if (arguments == null || arguments.isBlank()) {
            return "{}";
        }
        if (isValidJson(arguments, objectMapper)) {
            return arguments;
        }
        String balanced = balance(arguments);
        if (isValidJson(balanced, objectMapper)) {
            return balanced;
        }
        return "{}";
    }

    private static boolean isValidJson(String s, ObjectMapper objectMapper) {
        try {
            return objectMapper.readTree(s) != null;
        } catch (Exception e) {
            return false;
        }
    }

    /** Closes unterminated string quotes and {} / [] (ignoring brackets and escaped quotes inside strings) */
    private static String balance(String s) {
        Deque<Character> closers = new ArrayDeque<>();
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (c == '\\') {
                escaped = inString;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                continue;
            }
            if (inString) {
                continue;
            }
            switch (c) {
                case '{' -> closers.push('}');
                case '[' -> closers.push(']');
                case '}', ']' -> {
                    if (!closers.isEmpty() && closers.peek() == c) {
                        closers.pop();
                    }
                }
                default -> { /* other characters do not affect the bracket stack */ }
            }
        }
        StringBuilder repaired = new StringBuilder(s);
        if (inString) {
            repaired.append('"');
        }
        while (!closers.isEmpty()) {
            repaired.append(closers.pop());
        }
        return repaired.toString();
    }
}
