package io.github.vinnyyv.queryforge.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Public demo mode (demo.* in application.yml, switched on with DEMO_MODE=true). Off by default, so local use is unchanged.
 * <p>
 * A public URL must not let strangers drain the Gemini quota (one question costs about 3-8 model calls) or read each
 * other's questions, so demo mode adds per-IP and global quotas, a concurrency cap and per-visitor history.
 *
 * @param enabled          whether demo mode is on
 * @param perIpPerHour     questions one client IP may ask in a sliding hour
 * @param perIpPerDay      questions one client IP may ask in a sliding 24 hours
 * @param dailyLimit       questions all visitors together may ask per UTC day (keeps the model's daily free quota safe)
 * @param maxConcurrent    agent runs allowed at the same time
 * @param maxQuestionChars longest question accepted
 */
@ConfigurationProperties(prefix = "demo")
public record DemoProperties(boolean enabled, int perIpPerHour, int perIpPerDay, int dailyLimit,
                             int maxConcurrent, int maxQuestionChars) {
}
