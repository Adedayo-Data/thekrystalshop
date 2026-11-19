package com.kiosq.release.service;

import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Triggers {@link ReleaseJob#runOnce()} on startup (catch-up after the free server sleeps)
 * and every 5 minutes. Overlapping runs are skipped; exceptions never stop the schedule.
 */
@Configuration
@EnableScheduling
public class ReleaseScheduler {

    private static final Logger log = LoggerFactory.getLogger(ReleaseScheduler.class);

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private final ReleaseJob job;

    public ReleaseScheduler(ReleaseJob job) {
        this.job = job;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        run("startup");
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 300_000)
    public void every5Minutes() {
        run("scheduled");
    }

    private void run(String trigger) {
        if (!RUNNING.compareAndSet(false, true)) {
            log.info("Release job already running, skipping {} run", trigger);
            return;
        }
        try {
            job.runOnce();
        } catch (Exception e) {
            log.error("Release job failed on {} run; will retry on next run", trigger, e);
        } finally {
            RUNNING.set(false);
        }
    }
}
