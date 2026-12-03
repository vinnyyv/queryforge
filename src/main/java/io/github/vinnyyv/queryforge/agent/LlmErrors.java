package io.github.vinnyyv.queryforge.agent;

import com.google.genai.errors.ApiException;

import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.util.concurrent.TimeoutException;

/**
 * Classifies model-call exceptions into user-facing errors (Spring AI wraps everything as "Failed to generate content" with the cause in the chain).
 * Classification and wording only: exceptions are not swallowed and control flow is unchanged, so ReAct/Critic failure semantics stay the same.
 */
public final class LlmErrors {

    /**
     * @param code       stable error code the frontend and eval script can branch on
     * @param message    message shown to the user (English)
     * @param retryable  whether retrying later may succeed (true for overload/rate limit/timeout; false for key or model-name errors)
     * @param httpStatus HTTP status returned by /api/chat
     */
    public record LlmError(String code, String message, boolean retryable, int httpStatus) {
    }

    private LlmErrors() {
    }

    public static LlmError classify(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof ApiException api) {
                return fromStatus(api.code());
            }
            if (t instanceof UnknownHostException || t instanceof ConnectException) {
                // Local network/DNS blip: retryable, classified separately (it is not a model or key problem)
                return new LlmError("LLM_NETWORK", "Could not reach the model service (network error). Please try again.", true, 503);
            }
            if (t instanceof InterruptedIOException || t instanceof TimeoutException) {
                return new LlmError("LLM_TIMEOUT", "The model timed out. Please try again in a moment.", true, 504);
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return new LlmError("INTERNAL_ERROR", "Request failed: " + rootMessage(e), false, 500);
    }

    static LlmError fromStatus(int status) {
        return switch (status) {
            case 429 -> new LlmError("LLM_RATE_LIMITED", "The model quota or rate limit was exceeded. Please try again shortly.", true, 503);
            case 500, 502, 503, 504 -> new LlmError("LLM_UNAVAILABLE", "The model service is busy or unavailable. Please try again shortly.", true, 503);
            case 408 -> new LlmError("LLM_TIMEOUT", "The model timed out. Please try again in a moment.", true, 504);
            case 400, 401, 403 -> new LlmError("LLM_AUTH_OR_REQUEST", "The model rejected the request. Check GEMINI_API_KEY and the request parameters.", false, 502);
            case 404 -> new LlmError("LLM_MODEL_NOT_FOUND", "The configured model is unavailable. Check GEMINI_CHAT_MODEL.", false, 502);
            default -> new LlmError("LLM_ERROR", "The model call failed (HTTP " + status + ").", false, 502);
        };
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return String.valueOf(root.getMessage());
    }
}
