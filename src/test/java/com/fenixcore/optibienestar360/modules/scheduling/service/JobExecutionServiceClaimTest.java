package com.fenixcore.optibienestar360.modules.scheduling.service;

import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJob;
import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJobRun;
import com.fenixcore.optibienestar360.modules.scheduling.entity.ScheduledJobRun.Outcome;
import com.fenixcore.optibienestar360.modules.scheduling.repository.ScheduledJobRepository;
import com.fenixcore.optibienestar360.modules.scheduling.repository.ScheduledJobRunRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Which instance gets to execute a fire when several backends are up. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class JobExecutionServiceClaimTest {

    private static final Instant FIRE = Instant.parse("2026-12-31T06:30:00Z");

    @Mock private ScheduledJobRepository jobRepository;
    @Mock private ScheduledJobRunRepository runRepository;
    @Mock private ScheduledJobRunner runner;
    @Mock private JobRunHeartbeat heartbeat;
    @Mock private ThreadPoolTaskExecutor executor;
    @Mock private PlatformTransactionManager transactionManager;

    private JobExecutionService service;
    private ScheduledJob job;

    @BeforeEach
    void setUp() {
        when(runner.code()).thenReturn("CREDIT_AUTO_APPLY");
        when(runner.run()).thenReturn(JobRunResult.success(Map.of()));

        job = new ScheduledJob();
        job.setId(1L);
        job.setUuid(UUID.randomUUID());
        job.setCode("CREDIT_AUTO_APPLY");
        job.setActive(true);
        when(jobRepository.findByUuid(job.getUuid())).thenReturn(Optional.of(job));
        when(jobRepository.findByUuidForUpdate(job.getUuid())).thenReturn(Optional.of(job));
        when(jobRepository.findById(1L)).thenReturn(Optional.of(job));
        when(runRepository.save(any(ScheduledJobRun.class))).thenAnswer(inv -> {
            ScheduledJobRun run = inv.getArgument(0);
            run.setId(10L);
            when(runRepository.findById(10L)).thenReturn(Optional.of(run));
            return run;
        });
        doAnswer(inv -> {
            inv.<Runnable>getArgument(0).run();
            return null;
        }).when(executor).execute(any(Runnable.class));

        service = new JobExecutionService(jobRepository, runRepository, List.of(runner), heartbeat, executor,
                new TransactionTemplate(transactionManager));
        service.buildRunnerIndex();
    }

    @Test
    void anUnclaimedFireRunsAndRecordsItsInstant() {
        service.runScheduled(job.getUuid(), FIRE);

        verify(runner).run();
        ScheduledJobRun saved = savedRun();
        assertThat(saved.getScheduledFireAt()).isEqualTo(FIRE);
        assertThat(saved.getHeartbeatAt()).isNotNull();
        assertThat(saved.getOutcome()).isEqualTo(Outcome.SUCCESS.name());
        verify(heartbeat).track(10L);
        verify(heartbeat).untrack(10L);
    }

    @Test
    void aFireClaimedByAnotherInstanceIsNotRunAgain_evenIfItAlreadyFinished() {
        when(runRepository.existsByScheduledJobIdAndScheduledFireAt(1L, FIRE)).thenReturn(true);

        service.runScheduled(job.getUuid(), FIRE);

        verify(runner, never()).run();
        verify(runRepository, never()).save(any());
    }

    @Test
    void aFireThatOverlapsThePreviousRunIsRecordedAsSkipped() {
        when(runRepository.hasRunningFor(1L)).thenReturn(true);

        service.runScheduled(job.getUuid(), FIRE);

        verify(runner, never()).run();
        ScheduledJobRun saved = savedRun();
        assertThat(saved.getOutcome()).isEqualTo(Outcome.SKIPPED_CONCURRENT.name());
        assertThat(saved.getScheduledFireAt()).isEqualTo(FIRE);
    }

    @Test
    void theStartupCatchUpDoesNotRepeatWhatAnotherInstanceRan() {
        job.setLastRunAt(Instant.now());

        service.triggerStartupCatchUp(job.getUuid());

        verify(runner, never()).run();
        verify(runRepository, never()).save(any());
    }

    @Test
    void aManualRunIsRejectedWhileAnotherInstanceRunsTheJob() {
        when(runRepository.hasRunningFor(1L)).thenReturn(true);

        assertThatThrownBy(() -> service.runNow(job.getUuid(), UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("scheduled_job.run.already_in_flight");
        verify(runner, never()).run();
    }

    private ScheduledJobRun savedRun() {
        ArgumentCaptor<ScheduledJobRun> captor = ArgumentCaptor.forClass(ScheduledJobRun.class);
        verify(runRepository).save(captor.capture());
        return captor.getValue();
    }
}
