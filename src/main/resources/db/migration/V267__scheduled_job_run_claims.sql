SET search_path TO app, public;

-- ============================================================================
-- V267: scheduled jobs run once when several backend instances are up.
--   * scheduled_job_runs.scheduled_fire_at: the cron instant a run belongs to.
--     Every instance computes the same instant, so the unique index lets only
--     one of them claim it, even if the first run already finished.
--   * scheduled_job_runs.heartbeat_at: refreshed by the instance executing the
--     run. A RUNNING row with an old heartbeat is an orphan; a recent one
--     belongs to a live instance and must not be closed by another one booting.
--   * person_credit_entries: a membership charge is paid with credit at most
--     once, whichever path applies it (nightly job, manual run, approval).
-- ============================================================================

ALTER TABLE scheduled_job_runs
    ADD COLUMN scheduled_fire_at TIMESTAMPTZ,
    ADD COLUMN heartbeat_at TIMESTAMPTZ;

CREATE UNIQUE INDEX uq_scheduled_job_runs_fire
    ON scheduled_job_runs (scheduled_job_id, scheduled_fire_at)
    WHERE scheduled_fire_at IS NOT NULL;

COMMENT ON COLUMN scheduled_job_runs.scheduled_fire_at IS
    'Instante del cron al que corresponde la ejecución; único por tarea para que un solo backend la tome. NULL en ejecuciones manuales y de arranque';
COMMENT ON COLUMN scheduled_job_runs.heartbeat_at IS
    'Última señal de vida del backend que ejecuta la tarea; si envejece con la ejecución en RUNNING, se considera huérfana';

-- Never fix money rows silently: stop with a clear message if duplicates exist.
DO $$
DECLARE
    duplicated INTEGER;
BEGIN
    SELECT COUNT(*) INTO duplicated
    FROM (SELECT charge_id
          FROM person_credit_entries
          WHERE entry_type = 'APPLIED' AND charge_id IS NOT NULL AND is_active
          GROUP BY charge_id
          HAVING COUNT(*) > 1) d;
    IF duplicated > 0 THEN
        RAISE EXCEPTION 'V267: % membership charge(s) have credit applied more than once; review person_credit_entries before migrating', duplicated;
    END IF;
END $$;

CREATE UNIQUE INDEX uq_person_credit_entries_applied_charge
    ON person_credit_entries (charge_id)
    WHERE entry_type = 'APPLIED' AND charge_id IS NOT NULL AND is_active;
