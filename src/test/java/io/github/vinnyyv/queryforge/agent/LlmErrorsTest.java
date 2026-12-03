package io.github.vinnyyv.queryforge.agent;

import com.google.genai.errors.ClientException;
import com.google.genai.errors.ServerException;
import org.junit.jupiter.api.Test;

import java.io.InterruptedIOException;

import static org.assertj.core.api.Assertions.assertThat;

class LlmErrorsTest {

    /** Spring AI wraps SDK exceptions as RuntimeException("Failed to generate content", cause) */
    private static RuntimeException wrapped(Throwable cause) {
        return new RuntimeException("Failed to generate content", cause);
    }

    @Test
    void overloaded503IsRetryableUnavailable() {
        var err = LlmErrors.classify(wrapped(new ServerException(503, "UNAVAILABLE", "high demand")));
        assertThat(err.code()).isEqualTo("LLM_UNAVAILABLE");
        assertThat(err.retryable()).isTrue();
        assertThat(err.httpStatus()).isEqualTo(503);
    }

    @Test
    void quota429IsRateLimited() {
        var err = LlmErrors.classify(wrapped(new ClientException(429, "RESOURCE_EXHAUSTED", "quota")));
        assertThat(err.code()).isEqualTo("LLM_RATE_LIMITED");
        assertThat(err.retryable()).isTrue();
    }

    @Test
    void invalidKeyIsNotRetryable() {
        var err = LlmErrors.classify(wrapped(new ClientException(400, "INVALID_ARGUMENT", "API key not valid")));
        assertThat(err.code()).isEqualTo("LLM_AUTH_OR_REQUEST");
        assertThat(err.retryable()).isFalse();
    }

    @Test
    void retiredModelIsModelNotFound() {
        var err = LlmErrors.classify(wrapped(new ClientException(404, "NOT_FOUND", "no longer available")));
        assertThat(err.code()).isEqualTo("LLM_MODEL_NOT_FOUND");
    }

    @Test
    void okHttpCallTimeoutIsTimeout() {
        var err = LlmErrors.classify(wrapped(new RuntimeException(new InterruptedIOException("timeout"))));
        assertThat(err.code()).isEqualTo("LLM_TIMEOUT");
        assertThat(err.httpStatus()).isEqualTo(504);
    }

    @Test
    void dnsAndConnectionFailuresAreRetryableNetworkErrors() {
        var dns = LlmErrors.classify(wrapped(new RuntimeException(new java.net.UnknownHostException("generativelanguage.googleapis.com"))));
        assertThat(dns.code()).isEqualTo("LLM_NETWORK");
        assertThat(dns.retryable()).isTrue();
        assertThat(LlmErrors.classify(wrapped(new java.net.ConnectException("refused"))).code()).isEqualTo("LLM_NETWORK");
    }

    @Test
    void unknownErrorFallsBackToInternal() {
        var err = LlmErrors.classify(new IllegalStateException("boom"));
        assertThat(err.code()).isEqualTo("INTERNAL_ERROR");
        assertThat(err.message()).contains("boom");
    }
}
