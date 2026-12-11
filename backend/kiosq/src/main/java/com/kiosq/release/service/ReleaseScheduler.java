package com.kiosq.release.service;

import com.kiosq.order.service.OrderActivity;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Triggers {@link ReleaseJob#runOnce()} on startup (catch-up after a restart) and checks every 5 minutes.
 * Overlapping runs are skipped; exceptions never stop the schedule.
 *
 * <p>A 5-minute check does not always touch the database. When no order has changed since the last pass and
 * nothing is due yet, the check is skipped (see {@link ReleaseWakePolicy}). This lets a scale-to-zero database
 * sleep when nobody is using Kiosq. A full pass still runs at least every {@code kiosq.release.max-idle-skip}.
 */
@Configuration
@EnableScheduling
public class ReleaseScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReleaseScheduler.class);

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private final ReleaseJob job;
    private final OrderActivity activity;
    private final Clock clock;
    private final Duration maxIdleSkip;

    private volatile Instant lastRunAt;
    private volatile long lastRunVersion;
    private volatile Instant nextDueAt;

    public ReleaseScheduler(ReleaseJob job, OrderActivity activity, Clock clock,
                            @Value("${kiosq.release.max-idle-skip:PT6H}") String maxIdleSkip) {
        this.job = job;
        this.activity = activity;
        this.clock = clock;
        Duration parsed = Duration.parse(maxIdleSkip.trim());
        if (parsed.isNegative() || parsed.isZero()) {
            throw new IllegalStateException("kiosq.release.max-idle-skip must be positive");
        }
        this.maxIdleSkip = parsed;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        run("startup", true);
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 300_000)
    public void every5Minutes() {
        run("scheduled", false);
    }

    private void run(String trigger, boolean force) {
        if (!RUNNING.compareAndSet(false, true)) {
            log.info("Release job already running, skipping {} run", trigger);
            return;
        }
        try {
            Instant now = clock.instant();
            // Read before the pass: a change committed during the pass moves the counter, so the next tick runs.
            long version = activity.version();
            if (!force && !ReleaseWakePolicy.shouldRun(now, lastRunAt, lastRunVersion, version, nextDueAt,
                    maxIdleSkip)) {
                return;
            }
            job.runOnce();
            nextDueAt = job.nextDueAt();
            lastRunVersion = version;
            lastRunAt = now;
        } catch (Exception e) {
            // Forget the last pass so the next tick runs a full pass again.
            lastRunAt = null;
            log.error("Release job failed on {} run; will retry on next run", trigger, e);
        } finally {
            RUNNING.set(false);
        }
    }
}
