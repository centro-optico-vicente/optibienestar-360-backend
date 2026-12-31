package com.fenixcore.optibienestar360.modules.scheduling.service;

import com.fenixcore.optibienestar360.modules.scheduling.repository.ScheduledJobRunRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps {@code scheduled_job_runs.heartbeat_at} fresh for the runs this
 * instance is executing, and closes the runs whose instance died.
 *
 * <p>Owns its thread instead of using {@code @Scheduled}: instances with
 * {@code app.scheduler.enabled=false} have no Spring scheduling, yet they
 * still execute manual {@code /run-now} runs that need a heartbeat.</p>
 */
@Component
@Slf4j
public class JobRunHeartbeat {

    static final Duration INTERVAL = Duration.ofSeconds(30);

    /** Several missed beats, so a long GC pause or a brief database outage does not look like a crash. */
    static final Duration STALE_AFTER = Duration.ofMinutes(3);

    static final String STALE_MESSAGE = "Interrupted: the instance running this job stopped responding";

    private final ScheduledJobRunRepository runRepository;
    private final boolean schedulerEnabled;
    private final Set<Long> inFlight = ConcurrentHashMap.newKeySet();
    private ScheduledExecutorService executor;

    public JobRunHeartbeat(ScheduledJobRunRepository runRepository,
                           @Value("${app.scheduler.enabled:true}") boolean schedulerEnabled) {
        this.runRepository = runRepository;
        this.schedulerEnabled = schedulerEnabled;
    }

    @PostConstruct
    void start() {
        executor = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("sched-heartbeat").daemon(true).factory());
        executor.scheduleWithFixedDelay(this::beat, INTERVAL.toSeconds(), INTERVAL.toSeconds(), TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }

    void track(Long runId) {
        inFlight.add(runId);
    }

    void untrack(Long runId) {
        inFlight.remove(runId);
    }

    /** An exception escaping here would cancel every later beat, so each step logs and goes on. */
    void beat() {
        Set<Long> ids = Set.copyOf(inFlight);
        if (!ids.isEmpty()) {
            try {
                runRepository.touchHeartbeat(ids);
            } catch (RuntimeException ex) {
                log.warn("Failed to refresh the heartbeat of {} job run(s)", ids.size(), ex);
            }
        }
        if (schedulerEnabled) {
            try {
                closeStaleRuns();
            } catch (RuntimeException ex) {
                log.warn("Failed to close stale scheduled job runs", ex);
            }
        }
    }

    int closeStaleRuns() {
        int closed = runRepository.failStaleRunning(STALE_AFTER.toSeconds(), STALE_MESSAGE);
        if (closed > 0) {
            log.warn("Closed {} scheduled job run(s) left RUNNING by an instance that stopped responding", closed);
        }
        return closed;
    }
}
