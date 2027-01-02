package com.fenixcore.optibienestar360.modules.scheduling.entity;

import com.fenixcore.optibienestar360.core.entity.BaseAuditEntity;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Immutable audit ledger of every scheduled-job execution attempt. One row
 * per attempt; the {@link #outcome} captures the terminal state of the
 * run (or {@code RUNNING} while in flight).
 *
 * <p>{@link #summary} is a per-runner JSONB payload — e.g. for the
 * membership status sweep:
 * <pre>{@code {"scanned": 23, "suspended": 2, "expired": 1}}</pre>
 * Letting each runner pick its own shape avoids a column-per-job and keeps
 * the framework table runner-agnostic.</p>
 *
 * <p>{@link #triggeredByUserUuid} is required when {@link #triggeredBy} is
 * {@link TriggerSource#MANUAL} (V22 CHECK enforces this) so the audit
 * trail never loses actor identity for manual interventions.</p>
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "scheduled_job_runs")
@AttributeOverride(name = "id", column = @Column(name = "scheduled_job_runs_id", nullable = false, updatable = false))
public class ScheduledJobRun extends BaseAuditEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "scheduled_job_id", nullable = false)
    private ScheduledJob scheduledJob;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt = Instant.now();

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(length = 20, nullable = false)
    private String outcome = Outcome.RUNNING.name();

    @Column(name = "triggered_by", length = 20, nullable = false)
    private String triggeredBy;

    @Column(name = "triggered_by_user_uuid")
    private UUID triggeredByUserUuid;

    /**
     * Per-runner result payload. Persisted as JSONB. Hibernate 6 maps it
     * via {@link JdbcTypeCode}(SqlTypes.JSON) — no extra dialect dependency.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private Map<String, Object> summary;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    /**
     * Cron instant this run belongs to (V267). Unique per job, so only one
     * backend instance can claim a given fire. {@code null} for manual and
     * startup runs.
     */
    @Column(name = "scheduled_fire_at")
    private Instant scheduledFireAt;

    /** Last sign of life from the instance executing the run (V267); an old value on a {@code RUNNING} row marks an orphan. */
    @Column(name = "heartbeat_at")
    private Instant heartbeatAt;

    /** How many attempts (1 = first try succeeded/failed with no retry) it took to reach {@link #outcome}. */
    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 1;

    /** Terminal states the V22 CHECK pins {@link #outcome} to (plus {@code RUNNING}). */
    public enum Outcome {
        RUNNING, SUCCESS, FAILED, TIMEOUT, SKIPPED_CONCURRENT, CANCELED
    }

    /** How the run was started. */
    public enum TriggerSource {
        /** The dynamic registry's cron trigger fired this run. */
        SCHEDULED,
        /** An admin invoked {@code POST /run-now} directly. */
        MANUAL,
        /**
         * {@code JobExecutionService#triggerStartupCatchUp} ran this because
         * the job had never executed ({@code last_run_at IS NULL}) when the
         * app came up — a one-off catch-up, not a replay of an interrupted run.
         */
        STARTUP
    }
}
