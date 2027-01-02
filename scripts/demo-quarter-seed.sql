-- ============================================================
-- demo-quarter-seed.sql — demo data for the LATEST quarter: the three previous
-- calendar months plus the current one up to today (America/Caracas). Dates are
-- computed when it runs, so running it again moves everything to the new quarter.
--
-- Usage (test/demo servers only, as the migration role). The delete script goes
-- first in the same stream and the same transaction: it removes the previous demo
-- quarter, if any, so this one command both loads and refreshes.
--
--   cat scripts/demo-delete.sql scripts/demo-quarter-seed.sql |
--     docker exec -i <postgres-container> psql -U <migration-user> -d <db> -v refresh=1 -f -
--       → dry run: prints the summary, then ROLLBACK.
--   ... -v refresh=1 -v commit=1 -v demo_db=<db> -f -
--       → COMMIT. demo_db must repeat the database name: it is the guard against
--         loading demo data into the wrong database.
--
-- Remove it: demo-delete.sql with -v quarter=1 (see that file).
--
-- What it creates: 12 advisors (2 coordinators, 4 supervisors, 6 advisors), 2
-- campaigns with their own tiers, 4 allies with agreements and products, 40 members
-- with memberships, charges, payments and commissions in every status, hierarchy
-- overrides and benefit usages.
--
-- The advisors cannot log in: each gets a random password nobody knows.
--
-- Tags (demo-delete.sql -v quarter=1 relies on them):
--   e-mails *@demoq.optibienestar.test; documents V-97100001..12 (advisors) and
--   V-98200001..40 (members); referral codes and product codes DEMOQ-*;
--   campaigns "DEMOQ *"; payment references DEMOQ-*.
-- ============================================================
\set ON_ERROR_STOP on
\if :{?refresh}
\else
BEGIN;
\endif
SET LOCAL search_path TO app, public;
SET LOCAL TIME ZONE 'America/Caracas';

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM promoters WHERE referral_code LIKE 'DEMOQ-%') THEN
        RAISE EXCEPTION 'demo quarter already loaded: pipe demo-delete.sql before this file with -v refresh=1';
    END IF;
END $$;

-- ---------- settings: every date and catalog id used below ----------
-- m0 = first day of the current month; m1, m2, m3 = one, two, three months before.
CREATE TEMP TABLE q ON COMMIT DROP AS
SELECT current_date AS today,
       date_trunc('month', current_date)::date                       AS m0,
       (date_trunc('month', current_date) - interval '1 month')::date  AS m1,
       (date_trunc('month', current_date) - interval '2 months')::date AS m2,
       (date_trunc('month', current_date) - interval '3 months')::date AS m3,
       (SELECT currencies_id FROM currencies WHERE code = 'USD') AS usd,
       (SELECT roles_id FROM roles WHERE name = 'ASESOR') AS role_id,
       -- Reviewer of payments and commissions: a real administrator before a demo one.
       (SELECT u.users_id FROM users u
          JOIN user_roles ur ON ur.user_id = u.users_id AND ur.is_active
          JOIN roles r ON r.roles_id = ur.role_id AND r.name IN ('ADMINISTRADOR', 'SYSTEM')
         WHERE u.is_active
         ORDER BY (u.email LIKE '%@optibienestar360.centroopticovicente.com'), (r.name = 'SYSTEM'), u.users_id
         LIMIT 1) AS reviewer_id,
       (SELECT payment_categories_id FROM payment_categories WHERE code = 'INSCRIPTION_FEE') AS cat_inscription,
       (SELECT payment_categories_id FROM payment_categories WHERE code = 'MEMBERSHIP_FEE') AS cat_monthly,
       (SELECT commission_tiers_id FROM commission_tiers
         WHERE applies_to = 'INSCRIPTION' AND threshold_count = 0 AND campaign_id IS NULL
           AND commission_pct IS NOT NULL AND is_active
         ORDER BY commission_tiers_id LIMIT 1) AS tier_inscription,
       ARRAY(SELECT cities_id FROM cities WHERE name IN ('Acarigua', 'Araure', 'Guanare', 'Barquisimeto')
              ORDER BY cities_id) AS cities,
       -- Plans on sale; corporate ones need a contract, so they are left out.
       ARRAY(SELECT plans_id FROM plans WHERE is_active AND type <> 'CORPORATIVO' ORDER BY plans_id) AS plans,
       ARRAY(SELECT occupations_id FROM occupations WHERE is_active ORDER BY occupations_id LIMIT 10) AS occupations,
       ARRAY['María', 'José', 'Ana', 'Luis', 'Carmen', 'Carlos', 'Rosa', 'Pedro', 'Elena', 'Miguel'] AS names;

DO $$
DECLARE c q%ROWTYPE;
BEGIN
    SELECT * INTO c FROM q;
    IF c.usd IS NULL OR c.role_id IS NULL OR c.cat_inscription IS NULL OR c.cat_monthly IS NULL
       OR c.tier_inscription IS NULL OR cardinality(c.plans) = 0 OR cardinality(c.cities) = 0
       OR cardinality(c.occupations) = 0 THEN
        RAISE EXCEPTION 'missing catalogs (USD, ASESOR role, payment categories, inscription tier, plans, cities or occupations)';
    END IF;
    IF c.reviewer_id IS NULL THEN
        RAISE EXCEPTION 'no active ADMINISTRADOR or SYSTEM user to record as reviewer';
    END IF;
END $$;

-- ---------- 1. advisors ----------
CREATE TEMP TABLE tmp_promoters (
    g int PRIMARY KEY, code text, rank_code text, boss text, first_name text, last_name text
) ON COMMIT DROP;
INSERT INTO tmp_promoters VALUES
    (1,  'DEMOQ-COORD01', 'COORDINADOR', NULL,            'Coordinadora', 'Demo Norte'),
    (2,  'DEMOQ-COORD02', 'COORDINADOR', NULL,            'Coordinador',  'Demo Sur'),
    (3,  'DEMOQ-SUP01',   'SUPERVISOR',  'DEMOQ-COORD01', 'Supervisora',  'Demo A'),
    (4,  'DEMOQ-SUP02',   'SUPERVISOR',  'DEMOQ-COORD01', 'Supervisor',   'Demo B'),
    (5,  'DEMOQ-SUP03',   'SUPERVISOR',  'DEMOQ-COORD02', 'Supervisora',  'Demo C'),
    (6,  'DEMOQ-SUP04',   'SUPERVISOR',  'DEMOQ-COORD02', 'Supervisor',   'Demo D'),
    (7,  'DEMOQ-ASE01',   'ASESOR',      'DEMOQ-SUP01',   'Asesora',      'Demo 01'),
    (8,  'DEMOQ-ASE02',   'ASESOR',      'DEMOQ-SUP01',   'Asesor',       'Demo 02'),
    (9,  'DEMOQ-ASE03',   'ASESOR',      'DEMOQ-SUP02',   'Asesora',      'Demo 03'),
    (10, 'DEMOQ-ASE04',   'ASESOR',      'DEMOQ-SUP02',   'Asesor',       'Demo 04'),
    (11, 'DEMOQ-ASE05',   'ASESOR',      'DEMOQ-SUP03',   'Asesora',      'Demo 05'),
    (12, 'DEMOQ-ASE06',   'ASESOR',      'DEMOQ-SUP03',   'Asesor',       'Demo 06');

INSERT INTO persons (first_name, last_name, document_type, document_number, email, phone, gender_id, city_id)
SELECT t.first_name, t.last_name, 'V', (97100000 + t.g)::text,
       lower(t.code) || '@demoq.optibienestar.test', '0412' || lpad(t.g::text, 7, '0'),
       (SELECT genders_id FROM genders WHERE code = CASE WHEN t.g % 2 = 1 THEN 'F' ELSE 'M' END),
       q.cities[1 + t.g % cardinality(q.cities)]
  FROM tmp_promoters t CROSS JOIN q;

INSERT INTO users (person_id, email, password_hash, default_role_id, status)
SELECT p.persons_id, p.email, app.bcrypt_hash(gen_random_uuid()::text || t.g, 10), q.role_id, 'ACTIVE'
  FROM tmp_promoters t CROSS JOIN q
  JOIN persons p ON p.email = lower(t.code) || '@demoq.optibienestar.test';

INSERT INTO user_roles (user_id, role_id)
SELECT u.users_id, q.role_id FROM users u CROSS JOIN q WHERE u.email LIKE '%@demoq.optibienestar.test';

INSERT INTO promoters (user_id, person_id, display_name, description, referral_code, email, phone, status,
                       rank_id, joined_at, assigned_zone, registration_status, registration_channel,
                       approved_at, approved_by, created_at)
SELECT u.users_id, p.persons_id, p.full_name, 'Asesor de demostración', t.code, p.email, p.phone, 'ACTIVE',
       (SELECT promoter_ranks_id FROM promoter_ranks WHERE code = t.rank_code),
       q.m3 - 30 + t.g, 'Portuguesa', 'APPROVED', 'ADMIN',
       (q.m3 - 29 + t.g)::timestamptz, (SELECT uuid FROM users WHERE users_id = q.reviewer_id),
       (q.m3 - 30 + t.g)::timestamptz
  FROM tmp_promoters t CROSS JOIN q
  JOIN persons p ON p.email = lower(t.code) || '@demoq.optibienestar.test'
  JOIN users u ON u.person_id = p.persons_id;

UPDATE promoters pr SET supervisor_id = boss.promoters_id
  FROM tmp_promoters t JOIN promoters boss ON boss.referral_code = t.boss
 WHERE pr.referral_code = t.code;

-- One change of supervisor in the history: ASE06 moved from SUP04 to SUP03.
INSERT INTO promoter_supervisor_assignments (uuid, promoter_id, from_supervisor_id, to_supervisor_id,
                                             actor_user_id, reason, created_at)
SELECT gen_random_uuid(), a.promoters_id, f.promoters_id, a.supervisor_id, q.reviewer_id,
       'Balanceo de carga entre supervisores (demostración)', (q.m2 + 14)::timestamptz + interval '9 hours'
  FROM promoters a CROSS JOIN q JOIN promoters f ON f.referral_code = 'DEMOQ-SUP04'
 WHERE a.referral_code = 'DEMOQ-ASE06';

-- ---------- 2. campaigns ----------
-- A: closed, first two months, 40% on inscriptions. B: running, last month and this one.
INSERT INTO campaigns (uuid, name, description, starts_at, ends_at, enabled, scope, mode, target_count, priority,
                       status, lifecycle_status, closed_at, closed_reason)
SELECT gen_random_uuid(), 'DEMOQ Apertura 360', 'Campaña de demostración: comisión reforzada por inscripción',
       m3::timestamptz, m1::timestamptz - interval '1 second', TRUE, 'ALL', 'GENERAL', 20, 10,
       'CLOSED', 'CLOSED', m1::timestamptz, 'END_DATE'
  FROM q;
INSERT INTO campaigns (uuid, name, description, starts_at, ends_at, enabled, scope, mode, evaluate_only_at_end,
                       pay_only_at_end, target_amount, target_amount_currency_id, priority, status, lifecycle_status)
SELECT gen_random_uuid(), 'DEMOQ Aniversario 360', 'Campaña de demostración: dirigida, se evalúa y paga al cierre',
       m1::timestamptz, (m0 + interval '1 month')::timestamptz - interval '1 second', TRUE, 'INCLUDE', 'TARGETED',
       TRUE, TRUE, 500, usd, 20, 'ACTIVE', 'ACTIVE'
  FROM q;

INSERT INTO commission_tiers (uuid, name, threshold_count, commission_pct, accrual_period_strategy, applies_to,
                              campaign_id, basis)
SELECT gen_random_uuid(), 'DEMOQ Inscripción 40%', 0, 40, 'MONTHLY', 'INSCRIPTION', campaigns_id, 'COUNT'
  FROM campaigns WHERE name = 'DEMOQ Apertura 360';
INSERT INTO hierarchy_override_tiers (uuid, name, rank_id, category, threshold_count, override_pct,
                                      accrual_period_strategy, campaign_id, basis)
SELECT gen_random_uuid(), 'DEMOQ Override coordinador', promoter_ranks_id, 'INSCRIPTION', 0, 15, 'MONTHLY',
       campaigns_id, 'COUNT'
  FROM campaigns CROSS JOIN promoter_ranks WHERE campaigns.name = 'DEMOQ Aniversario 360' AND code = 'COORDINADOR';

INSERT INTO campaign_promoters (uuid, campaign_id, promoter_id)
SELECT gen_random_uuid(), c.campaigns_id, p.promoters_id
  FROM campaigns c JOIN promoters p
    ON (c.name = 'DEMOQ Apertura 360' AND p.referral_code IN ('DEMOQ-ASE01', 'DEMOQ-ASE02', 'DEMOQ-ASE03', 'DEMOQ-SUP01'))
    OR (c.name = 'DEMOQ Aniversario 360' AND p.referral_code IN ('DEMOQ-ASE04', 'DEMOQ-ASE05', 'DEMOQ-ASE06', 'DEMOQ-COORD02'));

-- ---------- 3. allies, agreements and products ----------
CREATE TEMP TABLE tmp_allies (g int PRIMARY KEY, name text, type_code text, agreement text, agreement_status text,
                              published boolean) ON COMMIT DROP;
INSERT INTO tmp_allies VALUES
    (1, 'Óptica Demo Central',      'CENTRO_OPTICO', 'COMMERCIAL', 'ACTIVE', TRUE),
    (2, 'Farmacia Demo Bienestar',  'FARMACIA',      'SUPPLY',     'ACTIVE', TRUE),
    (3, 'Laboratorio Demo Clínico', 'LABORATORIO',   'MEDICAL',    'DRAFT',  FALSE),
    (4, 'Clínica Demo Integral',    'CLINICA',       'MEDICAL',    'ACTIVE', TRUE);

INSERT INTO allies (name, tax_document_type, tax_document_number, email, phone, address, city_id, description,
                    joined_at, segment, captured_by_promoter_id, registration_status, registration_channel,
                    registration_submitted_at, approved_at, approved_by, is_published, published_at, created_at)
SELECT a.name, 'J', (497000000 + a.g)::text, 'aliado' || a.g || '@demoq.optibienestar.test',
       '0255' || lpad(a.g::text, 7, '0'), 'Av. Demo, local ' || a.g, q.cities[1 + a.g % cardinality(q.cities)],
       'Aliado de demostración', q.m3 + a.g * 3, 'B2B',
       (SELECT promoters_id FROM promoters WHERE referral_code = 'DEMOQ-ASE0' || a.g), 'APPROVED', 'ADVISOR',
       (q.m3 + a.g * 3)::timestamptz, (q.m3 + a.g * 3)::timestamptz,
       (SELECT uuid FROM users WHERE users_id = q.reviewer_id), a.published,
       CASE WHEN a.published THEN (q.m3 + a.g * 3)::timestamptz END, (q.m3 + a.g * 3)::timestamptz
  FROM tmp_allies a CROSS JOIN q;

INSERT INTO ally_ally_types (ally_id, ally_type_id)
SELECT al.allies_id, ty.ally_types_id
  FROM tmp_allies a JOIN allies al ON al.email = 'aliado' || a.g || '@demoq.optibienestar.test'
  JOIN ally_types ty ON ty.code = a.type_code;

INSERT INTO ally_agreements (ally_id, agreement_type, start_date, end_date, terms, status)
SELECT al.allies_id, a.agreement, al.joined_at, (al.joined_at + interval '1 year')::date,
       'Convenio de demostración', a.agreement_status
  FROM tmp_allies a JOIN allies al ON al.email = 'aliado' || a.g || '@demoq.optibienestar.test';

CREATE TEMP TABLE tmp_products (g int, code text, name text, category text, kind text, price numeric, pct numeric,
                                review text) ON COMMIT DROP;
INSERT INTO tmp_products VALUES
    (1, 'DEMOQ-OPT-EXAMEN',  'Examen visual',            'EXAMEN',            'SERVICE', 20, 30, 'APPROVED'),
    (1, 'DEMOQ-OPT-LENTES',  'Lentes con antirreflejo',  'LENTES_Y_MONTURAS', 'PRODUCT', 60, 20, 'APPROVED'),
    (2, 'DEMOQ-FAR-MEDIC',   'Medicamentos genéricos',   'MEDICAMENTO',       'PRODUCT', 12, 10, 'APPROVED'),
    (2, 'DEMOQ-FAR-TENSION', 'Control de tensión',       'CONSULTA',          'SERVICE',  5, 15, 'PROPOSED'),
    (3, 'DEMOQ-LAB-PERFIL',  'Perfil 20',                'LABORATORIO',       'SERVICE', 25, 15, 'PROPOSED'),
    (4, 'DEMOQ-CLI-GENERAL', 'Consulta de medicina general', 'CONSULTA',      'SERVICE', 30, 25, 'APPROVED'),
    (4, 'DEMOQ-CLI-RAYOSX',  'Radiografía simple',       'IMAGEN_DIAGNOSTICA', 'SERVICE', 28, 20, 'APPROVED');

INSERT INTO products (code, name, description, product_type, product_category_id, owner_ally_id, is_published, published_at)
SELECT t.code, t.name, 'Oferta de demostración', t.kind,
       (SELECT product_categories_id FROM product_categories WHERE code = t.category), al.allies_id,
       t.review = 'APPROVED', CASE WHEN t.review = 'APPROVED' THEN al.approved_at END
  FROM tmp_products t JOIN allies al ON al.email = 'aliado' || t.g || '@demoq.optibienestar.test';

INSERT INTO ally_products (ally_id, product_id, price_amount, price_currency_id, discount_type, discount_pct,
                           review_status, reviewed_by, reviewed_at, is_published, published_at)
SELECT p.owner_ally_id, p.products_id, t.price, q.usd, 'PERCENTAGE', t.pct, t.review,
       CASE WHEN t.review = 'APPROVED' THEN q.reviewer_id END, p.published_at, p.is_published, p.published_at
  FROM tmp_products t CROSS JOIN q JOIN products p ON p.code = t.code;

-- ---------- 4. members and memberships ----------
-- Enrollments are spread evenly from m3 to today. Suspended and expired members must
-- have enrolled in the first month, or they would not have had time to fall behind.
CREATE TEMP TABLE tmp_members ON COMMIT DROP AS
WITH base AS (
    SELECT g, q.m3 + ((g - 1) * (q.today - q.m3) / 40) AS enrolled, q.plans[1 + g % cardinality(q.plans)] AS plan_id
      FROM generate_series(1, 40) g CROSS JOIN q
), bucket AS (
    SELECT b.*, date_trunc('month', enrolled)::date AS first_month, LEAST(extract(day FROM enrolled)::int, 28) AS bill_day,
           CASE WHEN g % 10 = 0 THEN 'CANCELED'
                WHEN enrolled < q.m2 AND g % 10 IN (1, 2, 7) THEN 'SUSPENDED'
                WHEN enrolled < q.m2 AND g % 10 = 3 THEN 'EXPIRED'
                ELSE 'ACTIVE' END AS bucket,
           -- Month of the payments still in review: the next one to fall due, paid ahead.
           (q.m0 + CASE WHEN q.m0 + LEAST(extract(day FROM enrolled)::int, 28) - 1 > q.today THEN interval '0'
                        ELSE interval '1 month' END)::date AS open_month
      FROM base b CROSS JOIN q
)
SELECT b.*, (98200000 + g)::text AS doc, 'DEMOQ-ASE0' || (1 + g % 6) AS advisor,
       CASE WHEN bucket = 'ACTIVE' AND first_month < open_month AND g % 10 = 4 THEN 'PENDING'
            WHEN bucket = 'ACTIVE' AND first_month < open_month AND g % 10 = 5 THEN 'DRAFT' END AS in_review,
       CASE WHEN enrolled < q.m1 AND g % 4 = 0 THEN 'DEMOQ Apertura 360'
            WHEN enrolled >= q.m1 AND 1 + g % 6 IN (4, 5, 6) THEN 'DEMOQ Aniversario 360' END AS campaign
  FROM bucket b CROSS JOIN q;

INSERT INTO persons (first_name, last_name, document_type, document_number, email, phone, birth_date, gender_id, city_id)
SELECT q.names[1 + m.g % 10], 'Demo ' || lpad(m.g::text, 2, '0'), 'V', m.doc,
       'afiliado' || m.g || '@demoq.optibienestar.test', '0424' || lpad(m.g::text, 7, '0'),
       (date '1965-01-15' + m.g * 300),
       (SELECT genders_id FROM genders WHERE code = CASE WHEN m.g % 2 = 0 THEN 'F' ELSE 'M' END),
       q.cities[1 + m.g % cardinality(q.cities)]
  FROM tmp_members m CROSS JOIN q;

INSERT INTO members (person_id, occupation_id, enrolled_at, promoter_id, confirmed_at, notes, created_at)
SELECT p.persons_id, q.occupations[1 + m.g % cardinality(q.occupations)], m.enrolled, pr.promoters_id,
       m.enrolled::timestamptz, 'Afiliado de demostración', m.enrolled::timestamptz
  FROM tmp_members m CROSS JOIN q
  JOIN persons p ON p.document_type = 'V' AND p.document_number = m.doc
  JOIN promoters pr ON pr.referral_code = m.advisor;

-- Status, reason and paid-through date are completed after the payments (section 8).
INSERT INTO memberships (member_id, plan_id, enrolled_at, next_due_date, inscription_fee, monthly_fee,
                         grace_period_days, billing_start_day, currency_id, campaign_id, reinscription_required,
                         term_mode, term_fixed_month, term_fixed_day, term_period_months, term_started_at, expires_at,
                         created_at)
SELECT mb.members_id, pl.plans_id, m.enrolled, m.enrolled, pl.inscription_fee, pl.monthly_fee, pl.grace_period_days,
       m.bill_day, pl.currency_id, (SELECT campaigns_id FROM campaigns WHERE name = m.campaign),
       pl.reinscription_required, pl.term_mode, pl.term_fixed_month, pl.term_fixed_day, pl.term_period_months,
       CASE WHEN pl.reinscription_required THEN m.enrolled END,
       CASE WHEN pl.reinscription_required THEN (m.enrolled + interval '1 year')::date END, m.enrolled::timestamptz
  FROM tmp_members m
  JOIN persons p ON p.document_type = 'V' AND p.document_number = m.doc
  JOIN members mb ON mb.person_id = p.persons_id
  JOIN plans pl ON pl.plans_id = m.plan_id;

CREATE TEMP TABLE tmp_ms ON COMMIT DROP AS
SELECT m.*, p.persons_id, mb.members_id, mb.promoter_id, ms.memberships_id, ms.inscription_fee, ms.monthly_fee,
       ms.currency_id, ms.campaign_id, ms.grace_period_days
  FROM tmp_members m
  JOIN persons p ON p.document_type = 'V' AND p.document_number = m.doc
  JOIN members mb ON mb.person_id = p.persons_id
  JOIN memberships ms ON ms.member_id = mb.members_id;

-- ---------- 5. payments, payment lines and monthly charges ----------
CREATE TEMP TABLE tmp_pay (memberships_id bigint, kind text, month date, paid_on date, status text) ON COMMIT DROP;

INSERT INTO tmp_pay SELECT memberships_id, 'INSCRIPTION', NULL, enrolled, 'APPROVED' FROM tmp_ms WHERE inscription_fee > 0;

-- Monthly fee: the first one on enrollment, the next ones up to the grace period after the
-- due date (later than that, the grace job would suspend the member).
INSERT INTO tmp_pay
SELECT s.memberships_id, 'MONTHLY', mo.month, d.paid_on, 'APPROVED'
  FROM tmp_ms s CROSS JOIN q
 CROSS JOIN LATERAL (SELECT gs::date AS month FROM generate_series(s.first_month, q.m0, interval '1 month') gs) mo
 CROSS JOIN LATERAL (SELECT CASE WHEN mo.month = s.first_month THEN s.enrolled
                                 WHEN s.in_review IS NOT NULL THEN mo.month + s.bill_day - 1
                                 ELSE mo.month + s.bill_day - 1 + LEAST(s.g % 12, s.grace_period_days) END AS paid_on) d
 WHERE s.monthly_fee > 0 AND d.paid_on <= q.today
   AND (s.bucket = 'ACTIVE' OR mo.month = s.first_month)
   AND (s.in_review IS NULL OR mo.month < s.open_month);

INSERT INTO tmp_pay
SELECT s.memberships_id, 'MONTHLY', s.open_month, GREATEST(q.today - 2, s.enrolled), s.in_review
  FROM tmp_ms s CROSS JOIN q WHERE s.in_review IS NOT NULL AND s.monthly_fee > 0;

-- A rejected first attempt, paid again correctly the same day.
INSERT INTO tmp_pay
SELECT memberships_id, 'MONTHLY', first_month, enrolled, 'REJECTED' FROM tmp_ms WHERE g % 13 = 0 AND monthly_fee > 0;

INSERT INTO payments (membership_id, amount, payment_date, received_at, inscription, applied_period, status,
                      reviewed_by, reviewed_at, review_reason, currency_id, direction, payment_type_id, person_id,
                      promoter_id, campaign_id, admin_notes, created_at)
SELECT s.memberships_id, CASE WHEN t.kind = 'INSCRIPTION' THEN s.inscription_fee ELSE s.monthly_fee END,
       ts.paid, ts.paid, t.kind = 'INSCRIPTION', t.month, t.status,
       CASE WHEN t.status IN ('APPROVED', 'REJECTED') THEN q.reviewer_id END,
       CASE WHEN t.status IN ('APPROVED', 'REJECTED') THEN LEAST(ts.paid + interval '2 hours', now()) END,
       CASE WHEN t.status = 'REJECTED' THEN 'Comprobante ilegible; se pidió reenviarlo (demostración)' END,
       s.currency_id, 'IN', CASE WHEN t.kind = 'INSCRIPTION' THEN q.cat_inscription ELSE q.cat_monthly END,
       s.persons_id, s.promoter_id, CASE WHEN t.kind = 'INSCRIPTION' THEN s.campaign_id END,
       'Pago de demostración', ts.paid
  FROM tmp_pay t CROSS JOIN q JOIN tmp_ms s USING (memberships_id)
 CROSS JOIN LATERAL (SELECT LEAST(t.paid_on::timestamptz + CASE WHEN t.status = 'REJECTED' THEN interval '8 hours'
                                                                ELSE interval '10 hours' END, now()) AS paid) ts;

INSERT INTO payment_lines (payment_id, payment_type_id, bank_id, amount, currency_id, reference_number, phone,
                           status, reviewed_by, reviewed_at, review_reason)
SELECT p.payments_id,
       (SELECT payment_methods_id FROM payment_methods
         WHERE code = CASE WHEN s.g % 3 = 0 THEN 'BANK_TRANSFER' ELSE 'PAGO_MOVIL' END),
       (SELECT banks_id FROM banks WHERE code = CASE WHEN s.g % 2 = 0 THEN '0102' ELSE '0134' END),
       p.amount, p.currency_id, 'DEMOQ-' || lpad(p.payments_id::text, 8, '0'), '0424' || lpad(s.g::text, 7, '0'),
       p.status, p.reviewed_by, p.reviewed_at, p.review_reason
  FROM payments p JOIN tmp_ms s ON s.memberships_id = p.membership_id;

-- A canceled member owes nothing after the last month paid.
INSERT INTO membership_charges (membership_id, period_start, period_end, due_date, amount, gross_amount, currency_id,
                                covered_by_payment_id, status)
SELECT s.memberships_id, mo.month, (mo.month + interval '1 month' - interval '1 day')::date, due.d,
       s.monthly_fee, s.monthly_fee, s.currency_id, p.payments_id,
       CASE WHEN p.payments_id IS NOT NULL THEN 'COVERED' WHEN due.d < q.today THEN 'OVERDUE' ELSE 'PENDING' END
  FROM tmp_ms s CROSS JOIN q
 CROSS JOIN LATERAL (SELECT gs::date AS month FROM generate_series(s.first_month, q.m0, interval '1 month') gs) mo
 CROSS JOIN LATERAL (SELECT mo.month + s.bill_day - 1 AS d) due
  LEFT JOIN payments p ON p.membership_id = s.memberships_id AND p.status = 'APPROVED' AND NOT p.inscription
                      AND p.applied_period = mo.month
 WHERE s.monthly_fee > 0 AND (s.bucket <> 'CANCELED' OR p.payments_id IS NOT NULL);

-- ---------- 6. commissions ----------
-- Inscriptions use the base tier, or the campaign one; monthly fees use the collection
-- tier for the days between the due date and the payment. Status follows the age:
-- this month pending, last month approved, older ones paid, plus a few exceptions.
WITH src AS (
    SELECT p.*, s.g, s.members_id, date_trunc('month', p.reviewed_at)::date AS period,
           GREATEST(p.payment_date::date - (p.applied_period + s.bill_day - 1), 0) AS days
      FROM payments p JOIN tmp_ms s ON s.memberships_id = p.membership_id WHERE p.status = 'APPROVED'
), rated AS (
    SELECT src.*, ct.commission_tiers_id, col.collection_commission_tiers_id,
           COALESCE(ct.name, col.name) AS tier_name, COALESCE(ct.commission_pct, col.commission_pct) AS pct,
           CASE WHEN period >= q.m0 THEN 'PENDING'
                WHEN g % 11 = 0 THEN 'REJECTED'
                WHEN period = q.m1 THEN 'APPROVED'
                WHEN g % 14 = 0 THEN 'VOIDED'
                WHEN g % 9 = 0 THEN 'DISPUTED'
                ELSE 'PAID' END AS st,
           q.reviewer_id, src.period + interval '1 month' AS next_month
      FROM src CROSS JOIN q
      LEFT JOIN commission_tiers ct ON src.inscription AND ct.commission_tiers_id = COALESCE(
                (SELECT x.commission_tiers_id FROM commission_tiers x WHERE x.campaign_id = src.campaign_id), q.tier_inscription)
      LEFT JOIN LATERAL (SELECT * FROM collection_commission_tiers c
                          WHERE NOT src.inscription AND c.is_active AND c.basis = 'DAYS' AND c.campaign_id IS NULL
                            AND c.commission_pct IS NOT NULL AND c.max_days >= src.days
                          ORDER BY c.max_days LIMIT 1) col ON TRUE
)
INSERT INTO commissions (promoter_id, payment_id, member_id, amount, calculation_basis, commission_pct,
                         commission_tier_id, collection_tier_id, collection_days, tier_name_snapshot, applies_to,
                         period_strategy, period_start, period_end, earned_at, currency_id, status,
                         approved_by_user_id, approved_at, rejection_reason, paid_at, payout_reference, voided_at, void_reason)
SELECT promoter_id, payments_id, members_id, round(amount * pct / 100, 2), amount, pct, commission_tiers_id,
       collection_commission_tiers_id, CASE WHEN NOT inscription THEN days END, tier_name,
       CASE WHEN inscription THEN 'INSCRIPTION' ELSE 'MONTHLY' END, 'MONTHLY', period,
       (next_month - interval '1 day')::date, reviewed_at, currency_id, st,
       CASE WHEN st IN ('APPROVED', 'PAID', 'REJECTED') THEN reviewer_id END,
       CASE WHEN st IN ('APPROVED', 'PAID', 'REJECTED') THEN LEAST(reviewed_at + interval '2 days', now()) END,
       CASE WHEN st = 'REJECTED' THEN 'El pago de origen tiene inconsistencias (demostración)' END,
       CASE WHEN st = 'PAID' THEN LEAST(next_month + interval '3 days', now()) END,
       CASE WHEN st = 'PAID' THEN 'DEMOQ-LOTE-' || to_char(period, 'YYYYMM') END,
       CASE WHEN st = 'VOIDED' THEN LEAST(next_month + interval '9 days', now()) END,
       CASE WHEN st = 'VOIDED' THEN 'Se corrigió el pago de origen (demostración)' END
  FROM rated WHERE round(amount * pct / 100, 2) > 0;

-- Hierarchy overrides, as HierarchyOverrideService does: the supervisor earns a share of
-- the commission, and the coordinator a share of what the supervisor earned.
INSERT INTO promoter_hierarchy_overrides (uuid, promoter_id, source_commission_id, category, basis_amount, tier_id,
                                          amount, currency_id, period_strategy, period_start, period_end, earned_at,
                                          status, paid_at, payout_reference)
SELECT gen_random_uuid(), sup.promoters_id, c.commissions_id, t.category, c.amount, t.hierarchy_override_tiers_id,
       round(c.amount * t.override_pct / 100, 2), c.currency_id, c.period_strategy, c.period_start, c.period_end,
       c.earned_at, CASE WHEN c.status = 'PAID' THEN 'PAID' ELSE 'PENDING' END, c.paid_at, c.payout_reference
  FROM commissions c
  JOIN promoters a ON a.promoters_id = c.promoter_id AND a.referral_code LIKE 'DEMOQ-%'
  JOIN promoters sup ON sup.promoters_id = a.supervisor_id
  JOIN LATERAL (SELECT * FROM hierarchy_override_tiers x
                 WHERE x.rank_id = sup.rank_id AND x.threshold_count = 0 AND x.campaign_id IS NULL AND x.is_active
                   AND x.override_pct IS NOT NULL
                   AND x.category = CASE c.applies_to WHEN 'MONTHLY' THEN 'COLLECTION' ELSE c.applies_to END
                 ORDER BY x.hierarchy_override_tiers_id LIMIT 1) t ON TRUE
 WHERE c.status IN ('PENDING', 'APPROVED', 'PAID');

INSERT INTO promoter_hierarchy_overrides (uuid, promoter_id, source_override_id, category, basis_amount, tier_id,
                                          amount, currency_id, period_strategy, period_start, period_end, earned_at,
                                          status, paid_at, payout_reference)
SELECT gen_random_uuid(), co.promoters_id, o.promoter_hierarchy_overrides_id, o.category, o.amount,
       t.hierarchy_override_tiers_id, round(o.amount * t.override_pct / 100, 2), o.currency_id, o.period_strategy,
       o.period_start, o.period_end, o.earned_at, o.status, o.paid_at, o.payout_reference
  FROM promoter_hierarchy_overrides o
  JOIN promoters sup ON sup.promoters_id = o.promoter_id AND sup.referral_code LIKE 'DEMOQ-SUP%'
  JOIN promoters co ON co.promoters_id = sup.supervisor_id
  JOIN LATERAL (SELECT * FROM hierarchy_override_tiers x
                 WHERE x.rank_id = co.rank_id AND x.threshold_count = 0 AND x.campaign_id IS NULL AND x.is_active
                   AND x.override_pct IS NOT NULL AND x.category = o.category
                 ORDER BY x.hierarchy_override_tiers_id LIMIT 1) t ON TRUE;

-- ---------- 7. campaign links and benefit usages ----------
INSERT INTO campaign_transaction_links (uuid, campaign_id, payment_id, source, resolved_at)
SELECT gen_random_uuid(), p.campaign_id, p.payments_id, 'AUTO', p.reviewed_at
  FROM payments p JOIN tmp_ms s ON s.memberships_id = p.membership_id WHERE p.campaign_id IS NOT NULL;

-- One manual inclusion: an older membership added to the running campaign.
WITH ex AS (
    INSERT INTO campaign_transaction_exceptions (uuid, campaign_id, membership_id, action, reason)
    SELECT gen_random_uuid(), c.campaigns_id, s.memberships_id, 'INCLUDE', 'Incluida a mano (demostración)'
      FROM campaigns c JOIN tmp_ms s ON s.g = 4 WHERE c.name = 'DEMOQ Aniversario 360'
    RETURNING campaign_id, membership_id
)
INSERT INTO campaign_transaction_links (uuid, campaign_id, membership_id, source, resolved_at)
SELECT gen_random_uuid(), campaign_id, membership_id, 'EXCEPTION_INCLUDE', now() FROM ex;

-- Every other active member used a benefit once or twice.
INSERT INTO benefit_usages (membership_id, ally_id, ally_product_id, product_category_id, usage_date, usage_datetime,
                            consumption_amount, consumption_currency_id, copay_amount, copay_currency_id, status, notes,
                            ally_rating, rated_at)
SELECT s.memberships_id, o.ally_id, o.ally_products_id, o.product_category_id, d.day,
       LEAST(d.day::timestamptz + interval '11 hours', now()), o.price_amount, o.price_currency_id,
       round(o.price_amount * (100 - o.discount_pct) / 100, 2), o.price_currency_id,
       CASE WHEN s.g % 15 = 0 THEN 'REVERSED' WHEN s.g % 16 = 0 THEN 'DISPUTED' ELSE 'REGISTERED' END,
       'Consumo de demostración', r.stars, CASE WHEN r.stars IS NOT NULL THEN now() END
  FROM tmp_ms s CROSS JOIN q
 CROSS JOIN generate_series(1, 2) n
 CROSS JOIN LATERAL (SELECT s.enrolled + 6 + n * 14 + s.g % 7 AS day, CASE WHEN s.g % 4 = 0 THEN 4 + n % 2 END AS stars) d
 CROSS JOIN LATERAL (SELECT d.stars) r
  JOIN (SELECT ap.*, pr.product_category_id, row_number() OVER (ORDER BY pr.code) - 1 AS n0, count(*) OVER () AS total
          FROM ally_products ap JOIN products pr ON pr.products_id = ap.product_id
         WHERE pr.code LIKE 'DEMOQ-%' AND ap.is_published) o ON o.n0 = (s.g / 2 + n) % o.total
 WHERE s.bucket = 'ACTIVE' AND s.g % 2 = 0 AND d.day <= q.today;

-- ---------- 8. totals ----------
UPDATE memberships ms
   SET last_paid_through = x.paid_through,
       next_due_date = CASE WHEN x.paid_through IS NULL THEN s.enrolled ELSE x.paid_through + s.bill_day END,
       status = s.bucket,
       is_active = s.bucket <> 'CANCELED',
       last_status_change_at = CASE WHEN s.bucket <> 'ACTIVE' THEN
           LEAST((x.paid_through + s.bill_day + s.grace_period_days + CASE s.bucket WHEN 'EXPIRED' THEN 25 ELSE 1 END)::timestamptz, now()) END,
       last_status_change_reason = CASE s.bucket WHEN 'SUSPENDED' THEN 'Falta de pago'
                                                 WHEN 'EXPIRED' THEN 'Vencida por falta de pago'
                                                 WHEN 'CANCELED' THEN 'Cancelada a pedido del afiliado' END
  FROM tmp_ms s
  LEFT JOIN LATERAL (SELECT (max(p.applied_period) + interval '1 month' - interval '1 day')::date AS paid_through
                       FROM payments p WHERE p.membership_id = s.memberships_id AND p.status = 'APPROVED') x ON TRUE
 WHERE ms.memberships_id = s.memberships_id;

UPDATE promoters p
   SET total_referrals = (SELECT count(*) FROM members m WHERE m.promoter_id = p.promoters_id),
       total_commission_paid = COALESCE((SELECT sum(c.amount) FROM commissions c
                                          WHERE c.promoter_id = p.promoters_id AND c.status = 'PAID'), 0)
 WHERE p.referral_code LIKE 'DEMOQ-%';

-- ---------- summary ----------
\echo '== Demo quarter loaded =='
SELECT m3 AS "from", today AS "to" FROM q;
SELECT what, status, n FROM (
    SELECT 1 AS o, 'advisors' AS what, 'total' AS status, count(*) AS n FROM promoters WHERE referral_code LIKE 'DEMOQ-%'
    UNION ALL SELECT 2, 'allies', 'total', count(*) FROM allies WHERE email LIKE '%@demoq.optibienestar.test'
    UNION ALL SELECT 3, 'memberships', ms.status, count(*) FROM memberships ms JOIN tmp_ms USING (memberships_id) GROUP BY ms.status
    UNION ALL SELECT 4, 'payments', p.status, count(*) FROM payments p JOIN tmp_ms s ON s.memberships_id = p.membership_id GROUP BY p.status
    UNION ALL SELECT 5, 'charges', c.status, count(*) FROM membership_charges c JOIN tmp_ms s ON s.memberships_id = c.membership_id GROUP BY c.status
    UNION ALL SELECT 6, 'commissions', c.status, count(*) FROM commissions c JOIN tmp_ms s ON s.members_id = c.member_id GROUP BY c.status
    UNION ALL SELECT 7, 'overrides', o.status, count(*) FROM promoter_hierarchy_overrides o JOIN promoters p ON p.promoters_id = o.promoter_id
               WHERE p.referral_code LIKE 'DEMOQ-%' GROUP BY o.status
    UNION ALL SELECT 8, 'benefit usages', b.status, count(*) FROM benefit_usages b JOIN tmp_ms s ON s.memberships_id = b.membership_id GROUP BY b.status
) t ORDER BY o, status;

\if :{?commit}
  \if :{?demo_db}
    SELECT :'demo_db' = current_database() AS db_matches \gset
  \else
    \set db_matches false
  \endif
  \if :db_matches
COMMIT;
\echo '== COMMITTED =='
  \else
ROLLBACK;
\echo '== NOT COMMITTED: -v demo_db must be the name of this database =='
  \endif
\else
ROLLBACK;
\echo '== DRY RUN: rolled back. Run again with -v commit=1 -v demo_db=<db> to apply. =='
\endif
