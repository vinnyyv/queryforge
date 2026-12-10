package io.github.vinnyyv.queryforge.web.demo;

import io.github.vinnyyv.queryforge.config.DemoProperties;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DemoGuardTest {

    /** A clock the test can move forward */
    static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-10T10:00:00Z"));

    private DemoGuard guard(int perHour, int perDay, int daily, int concurrent) {
        return new DemoGuard(new DemoProperties(true, perHour, perDay, daily, concurrent, 100), clock);
    }

    private static String code(Runnable r) {
        try {
            r.run();
            return null;
        } catch (QuotaExceededException e) {
            return e.code();
        }
    }

    @Test
    void disabledAdmitsEverything() {
        DemoGuard g = new DemoGuard(new DemoProperties(false, 0, 0, 0, 1, 1), clock);
        for (int i = 0; i < 50; i++) {
            g.acquire("1.1.1.1", "a much longer question than one char");
        }
        assertThat(g.remainingToday()).isEqualTo(-1);
    }

    @Test
    void perIpHourlyWindowSlides() {
        DemoGuard g = guard(2, 10, 100, 5);
        g.acquire("ip", "q").close();
        clock.advance(Duration.ofMinutes(30));
        g.acquire("ip", "q").close();
        assertThat(code(() -> g.acquire("ip", "q"))).isEqualTo("RATE_LIMITED");
        assertThat(code(() -> g.acquire("other", "q").close())).isNull();
        clock.advance(Duration.ofMinutes(31));   // the first question left the hour window
        assertThat(code(() -> g.acquire("ip", "q").close())).isNull();
    }

    @Test
    void retryAfterPointsAtWindowExpiry() {
        DemoGuard g = guard(1, 10, 100, 5);
        g.acquire("ip", "q").close();
        clock.advance(Duration.ofMinutes(20));
        assertThatThrownBy(() -> g.acquire("ip", "q"))
                .isInstanceOfSatisfying(QuotaExceededException.class,
                        e -> assertThat(e.retryAfterSeconds()).isEqualTo(40 * 60));
    }

    @Test
    void perIpDailyCap() {
        DemoGuard g = guard(10, 3, 100, 5);
        for (int i = 0; i < 3; i++) {
            g.acquire("ip", "q").close();
            clock.advance(Duration.ofHours(2));
        }
        assertThat(code(() -> g.acquire("ip", "q"))).isEqualTo("RATE_LIMITED");
    }

    @Test
    void globalDailyBudgetResetsAtUtcMidnight() {
        DemoGuard g = guard(10, 10, 2, 5);
        g.acquire("a", "q").close();
        g.acquire("b", "q").close();
        assertThat(g.remainingToday()).isZero();
        assertThat(code(() -> g.acquire("c", "q"))).isEqualTo("DAILY_LIMIT");
        clock.now = Instant.parse("2026-12-11T00:00:01Z");
        assertThat(g.remainingToday()).isEqualTo(2);
        assertThat(code(() -> g.acquire("c", "q").close())).isNull();
    }

    @Test
    void concurrencySlotIsFreedOnClose() {
        DemoGuard g = guard(10, 10, 100, 1);
        DemoGuard.Permit first = g.acquire("a", "q");
        assertThat(code(() -> g.acquire("b", "q"))).isEqualTo("BUSY");
        first.close();
        first.close();   // idempotent: must not hand out a second slot
        DemoGuard.Permit second = g.acquire("b", "q");
        assertThat(code(() -> g.acquire("c", "q"))).isEqualTo("BUSY");
        second.close();
    }

    @Test
    void rejectedRequestsDoNotConsumeQuota() {
        DemoGuard g = guard(10, 10, 100, 1);
        DemoGuard.Permit held = g.acquire("a", "q");
        for (int i = 0; i < 5; i++) {
            code(() -> g.acquire("b", "q"));   // BUSY each time
        }
        held.close();
        assertThat(g.remainingToday()).isEqualTo(99);
    }

    @Test
    void overlongQuestionIsRejected() {
        DemoGuard g = guard(10, 10, 100, 1);
        assertThatThrownBy(() -> g.acquire("a", "x".repeat(101))).isInstanceOf(IllegalArgumentException.class);
        assertThat(g.remainingToday()).isEqualTo(100);
    }
}
