package com.fenixcore.optibienestar360.modules.scheduling;

import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJob;
import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJobRun;
import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJobRun.Outcome;
import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJobRun.TriggerSource;
import com.fenixcore.optibienestar360.modules.scheduling.repository.ScheduledJobRepository;
import com.fenixcore.optibienestar360.modules.scheduling.repository.ScheduledJobRunRepository;
import com.fenixcore.optibienestar360.support.PostgresSpringBootTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Recovery of runs left {@code RUNNING} by a process that died mid-run,
 * against real Postgres: the orphan is closed as {@code FAILED} with a
 * duration, finished runs and runs with a recent heartbeat are untouched, and the job's concurrency
 * gate opens again. Same skip-if-unreachable pattern as {@code LinkStatusIT}.
 */
@PostgresSpringBootTest
class OrphanedJobRunRecoveryIT {

    @Autowired private ScheduledJobRepository jobRepository;
    @Autowired private ScheduledJobRunRepository runRepository;

    private static final long STALE_SECONDS = 180;

    private final List<Long> created = new ArrayList<>();
    private final List<Long> createdJobs = new ArrayList<>();

    @BeforeAll
    static void assumePostgresReachable() {
        String host = System.getenv().getOrDefault("DATABASE_HOST", "localhost");
        int port = Integer.parseInt(System.getenv().getOrDefault("DATABASE_PORT", "5432"));
        boolean reachable;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 1000);
            reachable = true;
        } catch (IOException ex) {
            reachable = false;
        }
        Assumptions.assumeTrue(reachable, "No Postgres reachable at " + host + ":" + port + " — skipping orphaned run recovery validation");
    }

    @AfterEach
    void cleanUp() {
        runRepository.deleteAllById(created);
        jobRepository.deleteAllById(createdJobs);
    }

    /**
     * A job of its own, disabled so the registry never arms it. The seeded jobs are no good here:
     * on a fresh database the app fires them all right after startup, so one of them may really be
     * running while a test asserts that it is not.
     */
    private ScheduledJob ownJob() {
        ScheduledJob job = new ScheduledJob();
        job.setCode("ORPHAN_IT_" + UUID.randomUUID());
        job.setDisplayName("Orphaned run recovery IT");
        job.setCronExpression("0 0 0 1 1 *");
        job.setEnabled(false);
        job.setStatus(ScheduledJob.JobStatus.DISABLED.name());
        ScheduledJob saved = jobRepository.save(job);
        createdJobs.add(saved.getId());
        return saved;
    }

    private ScheduledJobRun save(ScheduledJob job, Outcome outcome, Instant startedAt) {
        ScheduledJobRun run = new ScheduledJobRun();
        run.setScheduledJob(job);
        run.setStartedAt(startedAt);
        run.setOutcome(outcome.name());
        run.setTriggeredBy(TriggerSource.SCHEDULED.name());
        if (outcome != Outcome.RUNNING) {
            run.setFinishedAt(startedAt.plusSeconds(1));
            run.setDurationMs(1000L);
        }
        ScheduledJobRun saved = runRepository.save(run);
        created.add(saved.getId());
        return saved;
    }

    @Test
    void anOrphanedRunIsClosedAsFailedAndUnblocksItsJob() {
        ScheduledJob job = ownJob();
        Instant startedAt = Instant.now().minus(Duration.ofHours(1));
        ScheduledJobRun orphan = save(job, Outcome.RUNNING, startedAt);
        assertThat(runRepository.hasRunningFor(job.getId())).isTrue();

        int closed = runRepository.failStaleRunning(STALE_SECONDS, "Interrupted");

        assertThat(closed).isGreaterThanOrEqualTo(1);
        ScheduledJobRun reloaded = runRepository.findById(orphan.getId()).orElseThrow();
        assertThat(reloaded.getOutcome()).isEqualTo(Outcome.FAILED.name());
        assertThat(reloaded.getFinishedAt()).isNotNull();
        assertThat(reloaded.getDurationMs()).isBetween(3_500_000L, 3_700_000L);
        assertThat(reloaded.getErrorMessage()).isEqualTo("Interrupted");
        assertThat(runRepository.hasRunningFor(job.getId())).isFalse();
    }

    @Test
    void aLongRunWithARecentHeartbeatIsLeftRunning() {
        ScheduledJobRun live = save(ownJob(), Outcome.RUNNING, Instant.now().minus(Duration.ofHours(1)));

        assertThat(runRepository.touchHeartbeat(List.of(live.getId()))).isEqualTo(1);
        runRepository.failStaleRunning(STALE_SECONDS, "Interrupted");

        assertThat(runRepository.findById(live.getId()).orElseThrow().getOutcome()).isEqualTo(Outcome.RUNNING.name());
    }

    @Test
    void theSameFireCannotBeClaimedTwice() {
        ScheduledJob job = ownJob();
        Instant fireAt = Instant.parse("2020-01-01T07:00:00Z");
        ScheduledJobRun first = save(job, Outcome.SUCCESS, fireAt);
        first.setScheduledFireAt(fireAt);
        runRepository.save(first);

        assertThat(runRepository.existsByScheduledJobIdAndScheduledFireAt(job.getId(), fireAt)).isTrue();
        ScheduledJobRun second = save(job, Outcome.SUCCESS, fireAt);
        second.setScheduledFireAt(fireAt);
        assertThatThrownBy(() -> runRepository.saveAndFlush(second)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void finishedRunsAreLeftUntouched() {
        ScheduledJob job = ownJob();
        ScheduledJobRun done = save(job, Outcome.SUCCESS, Instant.now().minus(Duration.ofMinutes(5)));

        runRepository.failStaleRunning(STALE_SECONDS, "Interrupted");

        ScheduledJobRun reloaded = runRepository.findById(done.getId()).orElseThrow();
        assertThat(reloaded.getOutcome()).isEqualTo(Outcome.SUCCESS.name());
        assertThat(reloaded.getDurationMs()).isEqualTo(1000L);
        assertThat(reloaded.getErrorMessage()).isNull();
    }
}
