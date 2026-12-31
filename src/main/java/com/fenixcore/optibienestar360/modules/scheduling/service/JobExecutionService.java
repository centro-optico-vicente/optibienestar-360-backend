package com.fenixcore.optibienestar360.modules.scheduling.service;

import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJob;
import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJobRun;
import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJobRun.Outcome;
import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJobRun.TriggerSource;
import com.fenixcore.optibienestar360.modules.scheduling.repository.ScheduledJobRepository;
import com.fenixcore.optibienestar360.modules.scheduling.repository.ScheduledJobRunRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Orchestrates a single scheduled-job execution — same code path serves the
 * cron-driven invocation from {@code DynamicScheduledJobsRegistry} and the
 * manual {@code POST /run-now} endpoint.
 *
 * <p>Concurrency model:</p>
 * <ul>
 *   <li>Each invocation runs through {@code schedulerExecutor} (pool of 5).</li>
 *   <li>Bookkeeping (startRun + finalizeRun) commits in independent
 *       transactions via {@link TransactionTemplate} so the RUNNING row is
 *       visible to concurrent calls and to other backend instances the
 *       instant it's inserted.</li>
 *   <li>Several instances may be up (rolling deploy, replicas) and all of
 *       them arm the same crons. A run starts only after claiming it: under a
 *       lock on the job row, the gate is checked and the RUNNING row written.
 *       A cron fire is claimed by its instant, so an instance arriving after
 *       the first one already finished does not run it again.</li>
 *   <li>Manual trigger uses {@link CompletableFuture#get(long, TimeUnit)}
 *       with {@code max_sync_seconds} — on timeout we return 202 but the
 *       future keeps running and finalizes the row when done.</li>
 * </ul>
 *
 * <p>Runner registry: built once at {@link PostConstruct} from the auto-injected
 * {@link List} of beans, keyed by their {@link ScheduledJobRunner#code()}.
 * Duplicate codes fail-fast at startup with a clear error.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class JobExecutionService {

    private final ScheduledJobRepository jobRepository;
    private final ScheduledJobRunRepository runRepository;
    private final List<ScheduledJobRunner> runners;
    private final JobRunHeartbeat heartbeat;

    @Qualifier("schedulerExecutor")
    private final ThreadPoolTaskExecutor schedulerExecutor;

    private final TransactionTemplate txTemplate;

    private Map<String, ScheduledJobRunner> runnersByCode;

    @PostConstruct
    void buildRunnerIndex() {
        runnersByCode = new HashMap<>();
        for (ScheduledJobRunner runner : runners) {
            ScheduledJobRunner previous = runnersByCode.put(runner.code(), runner);
            if (previous != null) {
                throw new IllegalStateException(
                        "Duplicate scheduled job runner code: " + runner.code()
                        + " (beans " + previous.getClass().getName()
                        + " and " + runner.getClass().getName() + ")");
            }
        }
        log.info("Scheduled job runners indexed: {}", runnersByCode.keySet());
    }

    /**
     * Fully-qualified class name of the {@code ScheduledJobRunner} bean
     * registered for {@code code}, if any. Backs the read-only "executor"
     * panel in the admin edit modal so a job code with no matching runner
     * (a job that will never actually run) is visible instead of silent.
     */
    public Optional<String> runnerClassName(String code) {
        ScheduledJobRunner runner = runnersByCode.get(code);
        return Optional.ofNullable(runner).map(r -> r.getClass().getName());
    }

    /**
     * Closes run rows left {@code RUNNING} by a process that died mid-run
     * (OOM kill, SIGKILL, host reboot). Only rows without a recent heartbeat
     * are touched, so an instance booting during a rolling deploy does not
     * close the runs of the one it replaces. A run orphaned moments before
     * this call is picked up later by {@link JobRunHeartbeat}.
     *
     * @return number of orphaned runs closed
     */
    public int failOrphanedRuns() {
        return heartbeat.closeStaleRuns();
    }

    // ─── Manual trigger (hybrid sync/async) ────────────────────────────────

    public ManualRunResult runNow(UUID jobUuid, UUID actorUserUuid) {
        ScheduledJob job = jobRepository.findByUuid(jobUuid)
                .orElseThrow(() -> new NoSuchElementException("scheduled_job.not_found"));

        ScheduledJobRunner runner = runnersByCode.get(job.getCode());
        if (runner == null) {
            throw new IllegalArgumentException("scheduled_job.runner.not_registered");
        }

        ScheduledJobRun run = txTemplate.execute(status -> {
            ScheduledJob locked = jobRepository.findByUuidForUpdate(jobUuid)
                    .orElseThrow(() -> new NoSuchElementException("scheduled_job.not_found"));
            if (!locked.isAllowConcurrent() && runRepository.hasRunningFor(locked.getId())) {
                throw new IllegalArgumentException("scheduled_job.run.already_in_flight");
            }
            return startRun(locked, TriggerSource.MANUAL, actorUserUuid, null);
        });
        Long runId = run.getId();
        UUID runUuid = run.getUuid();

        heartbeat.track(runId);
        CompletableFuture<AttemptedResult> future;
        try {
            future = CompletableFuture.supplyAsync(() -> runWithRetries(runner, job), schedulerExecutor);
        } catch (RuntimeException rejected) {
            // Pool full or shutting down: without a heartbeat the RUNNING row is closed as stale.
            heartbeat.untrack(runId);
            throw rejected;
        }
        future = future
                .whenComplete((attempted, throwable) -> {
                    AttemptedResult finalAttempt = throwable != null
                            ? new AttemptedResult(JobRunResult.failure("Runner threw: " + throwable.getMessage()), 1)
                            : attempted;
                    try {
                        txTemplate.executeWithoutResult(status -> finalizeRun(runId, finalAttempt));
                    } catch (RuntimeException ex) {
                        log.error("Failed to finalize run {} for job {}", runUuid, job.getCode(), ex);
                    } finally {
                        heartbeat.untrack(runId);
                    }
                });

        int waitSeconds = Math.max(0, job.getMaxSyncSeconds());
        if (waitSeconds == 0) {
            return ManualRunResult.async(runUuid);
        }

        try {
            JobRunResult result = future.get(waitSeconds, TimeUnit.SECONDS).result();
            return ManualRunResult.synced(runUuid, result);
        } catch (TimeoutException timeout) {
            // Future keeps running; whenComplete will finalize the row.
            return ManualRunResult.async(runUuid);
        } catch (Exception ex) {
            log.error("Manual run for job {} failed inside sync wait", job.getCode(), ex);
            return ManualRunResult.synced(runUuid, JobRunResult.failure(ex.getMessage()));
        }
    }

    // ─── Scheduled trigger (called by registry, fire-and-forget) ──────────

    /**
     * Entry point for the registry's {@code Trigger}-driven invocations. We
     * re-fetch the job by uuid to pick up any cron / enabled edits that
     * happened between the trigger computation and the fire. Returns
     * immediately if the job is no longer eligible, or if another instance
     * already claimed this fire.
     *
     * @param fireAt the cron instant being fired, identical in every instance
     */
    public void runScheduled(UUID jobUuid, Instant fireAt) {
        runTriggered(jobUuid, TriggerSource.SCHEDULED, fireAt);
    }

    /**
     * Startup catch-up for a job whose {@code scheduled_jobs.last_run_at} is
     * still {@code null} — it has never executed, e.g. freshly seeded or the
     * app hasn't stayed up long enough to hit its own cron. Runs it once,
     * immediately, so its data isn't stale until the next scheduled firing.
     *
     * <p>Called from {@code DynamicScheduledJobsRegistry#onApplicationReady}
     * <em>after</em> the job's normal cron trigger is armed — that trigger
     * keeps owning every future firing; this only fills the gap for the one
     * that already should have happened. Dispatched onto
     * {@code schedulerExecutor} so it never blocks application startup; the
     * claim re-checks {@code lastRunAt} in case another trigger or another
     * instance already ran it in the meantime.</p>
     */
    public void triggerStartupCatchUp(UUID jobUuid) {
        schedulerExecutor.execute(() -> runTriggered(jobUuid, TriggerSource.STARTUP, null));
    }

    private void runTriggered(UUID jobUuid, TriggerSource source, Instant fireAt) {
        ScheduledJob job = jobRepository.findByUuid(jobUuid).orElse(null);
        if (job == null || !job.isActive() || !job.isEnabled()) return;

        // Before claiming: during a deploy the previous version may lack the
        // runner of a new job and must leave the fire to the instance that has it.
        ScheduledJobRunner runner = runnersByCode.get(job.getCode());
        if (runner == null) {
            log.warn("No runner registered for code {} — {} fire skipped", job.getCode(), source);
            return;
        }

        ScheduledJobRun run = txTemplate.execute(status -> claimRun(jobUuid, source, fireAt));
        if (run == null) return;
        Long runId = run.getId();
        heartbeat.track(runId);

        AttemptedResult attempted;
        try {
            attempted = runWithRetries(runner, job);
        } catch (Throwable t) {
            attempted = new AttemptedResult(JobRunResult.failure("Runner threw: " + t.getMessage()), 1);
        }
        AttemptedResult finalAttempt = attempted;

        try {
            txTemplate.executeWithoutResult(status -> finalizeRun(runId, finalAttempt));
        } catch (RuntimeException ex) {
            log.error("Failed to finalize {} run {} for job {}", source, run.getUuid(), job.getCode(), ex);
        } finally {
            heartbeat.untrack(runId);
        }
    }

    /**
     * Decides, under a lock on the job row, whether this instance executes the
     * fire. Runs in its own short transaction: the lock is released before the
     * runner starts, and from then on the RUNNING row is what keeps others out.
     *
     * @return the started run, or {@code null} when it must not run here
     */
    private ScheduledJobRun claimRun(UUID jobUuid, TriggerSource source, Instant fireAt) {
        ScheduledJob job = jobRepository.findByUuidForUpdate(jobUuid).orElse(null);
        if (job == null || !job.isActive() || !job.isEnabled()) return null;

        if (fireAt != null && runRepository.existsByScheduledJobIdAndScheduledFireAt(job.getId(), fireAt)) {
            log.debug("Fire {} of {} already claimed by another instance", fireAt, job.getCode());
            return null;
        }
        if (source == TriggerSource.STARTUP
                && (job.getLastRunAt() != null || runRepository.hasRunningFor(job.getId()))) {
            return null; // the catch-up is one-off: it already ran or is running
        }
        if (!job.isAllowConcurrent() && runRepository.hasRunningFor(job.getId())) {
            log.info("Skipping {} fire for {} — previous run still in flight", source, job.getCode());
            recordSkip(job, source, fireAt);
            return null;
        }
        return startRun(job, source, null, fireAt);
    }

    // ─── Internals ─────────────────────────────────────────────────────────

    private JobRunResult safeRun(ScheduledJobRunner runner) {
        try {
            JobRunResult result = runner.run();
            return result != null ? result : JobRunResult.failure("Runner returned null");
        } catch (Throwable t) {
            log.error("Runner {} threw exception", runner.code(), t);
            return JobRunResult.failure("Runner threw: " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    /**
     * Runs the job with fixed-backoff retries per {@code job}'s
     * {@code maxRetryAttempts}/{@code retryDelaySeconds}. Attempt 1 is
     * always tried; on failure it waits {@code retryDelaySeconds} and tries
     * again, up to {@code 1 + maxRetryAttempts} total attempts. Runs on the
     * {@code schedulerExecutor} thread pool (both call sites), never on the
     * HTTP request thread, so the blocking sleep is safe.
     */
    private AttemptedResult runWithRetries(ScheduledJobRunner runner, ScheduledJob job) {
        int maxAttempts = 1 + Math.max(0, job.getMaxRetryAttempts());
        int delaySeconds = Math.max(0, job.getRetryDelaySeconds());

        JobRunResult result = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            result = safeRun(runner);
            if (result.success() || attempt == maxAttempts) {
                return new AttemptedResult(result, attempt);
            }
            log.warn("Job {} failed on attempt {}/{}, retrying in {}s",
                    job.getCode(), attempt, maxAttempts, delaySeconds);
            if (delaySeconds > 0) {
                try {
                    Thread.sleep(delaySeconds * 1000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return new AttemptedResult(result, attempt);
                }
            }
        }
        return new AttemptedResult(result, maxAttempts);
    }

    private record AttemptedResult(JobRunResult result, int attempts) {}

    private ScheduledJobRun startRun(ScheduledJob job, TriggerSource source, UUID actorUuid, Instant fireAt) {
        ScheduledJobRun run = new ScheduledJobRun();
        run.setScheduledJob(job);
        Instant now = Instant.now();
        run.setStartedAt(now);
        run.setHeartbeatAt(now);
        run.setScheduledFireAt(fireAt);
        run.setOutcome(Outcome.RUNNING.name());
        run.setTriggeredBy(source.name());
        run.setTriggeredByUserUuid(actorUuid);
        run = runRepository.save(run);

        // `job` is managed: callers load it with the row lock in this same transaction
        job.setLockHeld(true);

        return run;
    }

    private void finalizeRun(Long runId, AttemptedResult attempted) {
        JobRunResult result = attempted.result();
        ScheduledJobRun run = runRepository.findById(runId).orElseThrow();
        run.setFinishedAt(Instant.now());
        run.setDurationMs(run.getFinishedAt().toEpochMilli() - run.getStartedAt().toEpochMilli());
        run.setOutcome((result.success() ? Outcome.SUCCESS : Outcome.FAILED).name());
        run.setSummary(result.summary());
        run.setErrorMessage(result.errorMessage());
        run.setAttemptCount(attempted.attempts());

        ScheduledJob job = run.getScheduledJob();
        jobRepository.findById(job.getId()).ifPresent(managed -> {
            managed.setLockHeld(false);
            managed.setLastRunAt(run.getFinishedAt());
            managed.setLastRunStatus(run.getOutcome());
        });
    }

    private void recordSkip(ScheduledJob job, TriggerSource source, Instant fireAt) {
        ScheduledJobRun skip = new ScheduledJobRun();
        skip.setScheduledJob(job);
        skip.setStartedAt(Instant.now());
        skip.setFinishedAt(Instant.now());
        skip.setDurationMs(0L);
        skip.setOutcome(Outcome.SKIPPED_CONCURRENT.name());
        skip.setTriggeredBy(source.name());
        skip.setScheduledFireAt(fireAt);
        runRepository.save(skip);
    }
}
