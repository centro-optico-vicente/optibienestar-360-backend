package com.fenixcore.optibienestar360.modules.scheduling.repository;

import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJobRun;
import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJobRun.Outcome;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

@Transactional(readOnly = true)
public interface ScheduledJobRunRepository extends JpaRepository<ScheduledJobRun, Long>, JpaSpecificationExecutor<ScheduledJobRun> {

    Optional<ScheduledJobRun> findByUuid(UUID uuid);

    Page<ScheduledJobRun> findByScheduledJobId(Long scheduledJobId, Pageable pageable);

    /**
     * Usage check for {@code ScheduledJobsService.countUsages}. {@code
     * ScheduledJobRun.scheduledJob} is a real {@code @ManyToOne} FK and
     * {@link com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJob}
     * declares no reverse {@code @OneToMany} at all (no cascade to consider) —
     * so any run history genuinely blocks a hard delete of its job. Counts
     * ALL rows regardless of outcome.
     */
    long countByScheduledJobId(Long scheduledJobId);

    /**
     * Concurrency gate — used by {@code JobExecutionService} before starting
     * a new run when {@code allow_concurrent=false}. Backed by the partial
     * index {@code idx_scheduled_job_runs_running}.
     */
    boolean existsByScheduledJobIdAndOutcome(Long scheduledJobId, String outcome);

    default boolean hasRunningFor(Long scheduledJobId) {
        return existsByScheduledJobIdAndOutcome(scheduledJobId, Outcome.RUNNING.name());
    }

    /** Whether some instance already claimed this cron instant, whatever became of the run. */
    boolean existsByScheduledJobIdAndScheduledFireAt(Long scheduledJobId, Instant scheduledFireAt);

    /** Signs of life for the runs the calling instance is executing. Uses the database clock, like {@link #failStaleRunning}. */
    @Modifying
    @Transactional
    @Query(value = """
            UPDATE scheduled_job_runs
               SET heartbeat_at = now()
             WHERE scheduled_job_runs_id IN (:ids)
               AND outcome = 'RUNNING'
            """, nativeQuery = true)
    int touchHeartbeat(@Param("ids") Collection<Long> ids);

    /**
     * Closes as {@code FAILED} the {@code RUNNING} rows without a recent
     * heartbeat: their process died mid-run (e.g. an OOM kill) and they would
     * otherwise block their job forever through {@link #hasRunningFor}. Runs
     * of other live instances keep beating and are left alone.
     *
     * @return number of orphaned runs closed
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(value = """
            UPDATE scheduled_job_runs
               SET outcome = 'FAILED',
                   finished_at = GREATEST(started_at, now()),
                   duration_ms = GREATEST(0, (EXTRACT(EPOCH FROM (now() - started_at)) * 1000)::bigint),
                   error_message = :message,
                   updated_at = now()
             WHERE outcome = 'RUNNING'
               AND COALESCE(heartbeat_at, started_at) < now() - make_interval(secs => :staleSeconds)
            """, nativeQuery = true)
    int failStaleRunning(@Param("staleSeconds") long staleSeconds, @Param("message") String message);
}
