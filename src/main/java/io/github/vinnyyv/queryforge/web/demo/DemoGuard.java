package io.github.vinnyyv.queryforge.web.demo;

import io.github.vinnyyv.queryforge.config.DemoProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Admission control for the public demo: decides whether a question may start an agent run.
 * <p>
 * Three layers, checked in this order so a rejected request never consumes anything:
 * <ol>
 * <li>Global daily budget (UTC day): protects the model's daily free quota no matter how many IPs are used.</li>
 * <li>Per-IP sliding windows (1 hour and 24 hours): one visitor cannot use up the global budget.</li>
 * <li>Concurrency slots: a burst cannot hit the model's per-minute limit or tie up the database.</li>
 * </ol>
 * In-memory and single-instance by design (the demo runs one container); a cluster would move the counters to Redis.
 * The returned {@link Permit} must be closed when the run ends, which for SSE is on the agent thread, not when the
 * controller method returns: that is why this is called from the controller instead of a servlet filter.
 * With demo mode off, every call is admitted and nothing is recorded.
 */
@Component
public class DemoGuard {

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration DAY = Duration.ofHours(24);
    /** Above this many tracked IPs, stale entries are swept so the map cannot grow without bound */
    private static final int SWEEP_THRESHOLD = 10_000;

    private final DemoProperties props;
    private final Clock clock;
    private final Semaphore slots;
    /** Start times of admitted questions per IP within the last 24 hours, oldest first. Guarded by this */
    private final Map<String, Deque<Instant>> history = new HashMap<>();
    private LocalDate day;
    private int usedToday;

    @Autowired
    public DemoGuard(DemoProperties props) {
        this(props, Clock.systemUTC());
    }

    DemoGuard(DemoProperties props, Clock clock) {
        this.props = props;
        this.clock = clock;
        this.slots = new Semaphore(Math.max(1, props.maxConcurrent()));
        this.day = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    }

    public boolean enabled() {
        return props.enabled();
    }

    /** Lifetime of one admitted run; closing it frees the concurrency slot (idempotent) */
    public interface Permit extends AutoCloseable {
        @Override
        void close();
    }

    private static final Permit NO_PERMIT = () -> { };

    /**
     * Admits a question or throws.
     *
     * @throws IllegalArgumentException question too long (400)
     * @throws QuotaExceededException   a quota is used up or all slots are busy (429)
     */
    public Permit acquire(String clientIp, String question) {
        if (!props.enabled()) {
            return NO_PERMIT;
        }
        if (question != null && question.length() > props.maxQuestionChars()) {
            throw new IllegalArgumentException(
                    "Questions are limited to " + props.maxQuestionChars() + " characters in this demo.");
        }
        Instant now = clock.instant();
        synchronized (this) {
            rollDay();
            if (usedToday >= props.dailyLimit()) {
                long untilMidnight = Duration.between(now,
                        day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()).toSeconds();
                throw new QuotaExceededException("DAILY_LIMIT",
                        "The demo has used its question budget for today. It resets at 00:00 UTC.", untilMidnight);
            }
            Deque<Instant> mine = history.computeIfAbsent(clientIp, k -> new ArrayDeque<>());
            prune(mine, now);
            if (mine.size() >= props.perIpPerDay()) {
                throw new QuotaExceededException("RATE_LIMITED",
                        "You've reached the demo limit of " + props.perIpPerDay() + " questions per day.",
                        secondsUntilExpiry(mine.peekFirst(), DAY, now));
            }
            Instant hourAgo = now.minus(HOUR);
            Instant oldestInHour = mine.stream().filter(t -> t.isAfter(hourAgo)).findFirst().orElse(null);
            long inHour = mine.stream().filter(t -> t.isAfter(hourAgo)).count();
            if (inHour >= props.perIpPerHour()) {
                throw new QuotaExceededException("RATE_LIMITED",
                        "You've reached the demo limit of " + props.perIpPerHour() + " questions per hour.",
                        secondsUntilExpiry(oldestInHour, HOUR, now));
            }
            if (!slots.tryAcquire()) {
                throw new QuotaExceededException("BUSY",
                        "The demo is busy answering other questions. Try again in a few seconds.", 10);
            }
            mine.addLast(now);
            usedToday++;
            if (history.size() > SWEEP_THRESHOLD) {
                sweep(now);
            }
        }
        AtomicBoolean released = new AtomicBoolean();
        return () -> {
            if (released.compareAndSet(false, true)) {
                slots.release();
            }
        };
    }

    /** Questions everyone can still ask today; -1 when demo mode is off */
    public synchronized int remainingToday() {
        if (!props.enabled()) {
            return -1;
        }
        rollDay();
        return Math.max(0, props.dailyLimit() - usedToday);
    }

    private void rollDay() {
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        if (!today.equals(day)) {
            day = today;
            usedToday = 0;
        }
    }

    private static void prune(Deque<Instant> times, Instant now) {
        Instant cutoff = now.minus(DAY);
        while (!times.isEmpty() && !times.peekFirst().isAfter(cutoff)) {
            times.pollFirst();
        }
    }

    private void sweep(Instant now) {
        history.values().forEach(d -> prune(d, now));
        history.values().removeIf(Deque::isEmpty);
    }

    private static long secondsUntilExpiry(Instant oldest, Duration window, Instant now) {
        if (oldest == null) {
            return 60;
        }
        return Math.max(1, Duration.between(now, oldest.plus(window)).toSeconds());
    }
}
