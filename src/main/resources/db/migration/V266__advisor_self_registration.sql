SET search_path TO app, public;

-- ────────────────────────────────────────────────────────────────────────────
-- V266: advisor self-registration ("Quiero ser asesor").
--
-- Same shape as the ally self-registration (V230): the public form creates
-- the advisor's login (role ASESOR_PENDIENTE) and its promoters row, but the
-- row stays PENDING until an operator verifies it. While it is not APPROVED:
--   * the row is inactive (CHECK below), so every "active promoter" lookup
--     (QR, dashboard, referral resolution, assignment) ignores it;
--   * its referral code is an undisclosed placeholder, replaced by the real
--     one on approval, so nothing can be attributed to it by code;
--   * a trigger refuses commissions, bonuses, awards, overrides and members
--     pointing at it — no QR and no commissions until verified.
--
--   1. promoters gains the registration lifecycle:
--        registration_status  PENDING | APPROVED | REJECTED
--        registration_channel ADMIN | SELF_SERVICE
--      Every existing promoter (incl. INSTITUCION) is APPROVED / ADMIN.
--   2. Role ASESOR_PENDIENTE: only sees its own request.
--   3. Permissions of the new ADVISOR_REQUESTS domain; OPERADOR reviews them
--      by default (the operator is who verifies the advisor).
-- ────────────────────────────────────────────────────────────────────────────

-- ─── 1. promoters registration lifecycle ────────────────────────────────────

ALTER TABLE promoters
    ADD COLUMN registration_status  VARCHAR(10) NOT NULL DEFAULT 'APPROVED',
    ADD COLUMN registration_channel VARCHAR(12) NOT NULL DEFAULT 'ADMIN',
    ADD COLUMN registration_note    TEXT,
    ADD COLUMN approved_at          TIMESTAMPTZ,
    ADD COLUMN approved_by          UUID,
    ADD COLUMN rejected_at          TIMESTAMPTZ,
    ADD COLUMN rejected_by          UUID,
    ADD COLUMN rejection_reason     TEXT;

-- Defaults only served the backfill: from now on the code always states them.
ALTER TABLE promoters
    ALTER COLUMN registration_status DROP DEFAULT,
    ALTER COLUMN registration_channel DROP DEFAULT;

ALTER TABLE promoters
    ADD CONSTRAINT chk_promoters_registration_status
        CHECK (registration_status IN ('PENDING', 'APPROVED', 'REJECTED')),
    ADD CONSTRAINT chk_promoters_registration_channel
        CHECK (registration_channel IN ('ADMIN', 'SELF_SERVICE')),
    ADD CONSTRAINT chk_promoters_active_requires_approval
        CHECK (NOT is_active OR registration_status = 'APPROVED'),
    ADD CONSTRAINT chk_promoters_rejection_reason
        CHECK (registration_status <> 'REJECTED' OR rejection_reason IS NOT NULL);

CREATE INDEX idx_promoters_registration_pending
    ON promoters (created_at DESC)
    WHERE registration_status = 'PENDING';

COMMENT ON COLUMN promoters.registration_status IS
    'Verificación del asesor: PENDING hasta que un operador lo verifica; solo APPROVED puede estar activo, tener QR y generar comisiones';
COMMENT ON COLUMN promoters.registration_channel IS
    'Origen del asesor: ADMIN (alta desde el panel) o SELF_SERVICE (auto-registro público)';
COMMENT ON COLUMN promoters.registration_note IS
    'Nota que el asesor escribe al registrarse (texto libre para el operador)';

-- ─── Guard: nothing is attributed to an advisor that is not verified ────────

CREATE OR REPLACE FUNCTION fn_require_approved_promoter() RETURNS trigger AS $$
BEGIN
    IF NEW.promoter_id IS NOT NULL AND EXISTS (
        SELECT 1 FROM promoters p
        WHERE p.promoters_id = NEW.promoter_id AND p.registration_status <> 'APPROVED') THEN
        RAISE EXCEPTION 'promoter % is not verified (registration_status <> APPROVED)', NEW.promoter_id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql
SET search_path = app, public;

CREATE TRIGGER trg_commissions_require_approved_promoter
    BEFORE INSERT ON commissions
    FOR EACH ROW EXECUTE FUNCTION fn_require_approved_promoter();

CREATE TRIGGER trg_promoter_bonus_awards_require_approved_promoter
    BEFORE INSERT ON promoter_bonus_awards
    FOR EACH ROW EXECUTE FUNCTION fn_require_approved_promoter();

CREATE TRIGGER trg_competitive_awards_require_approved_promoter
    BEFORE INSERT ON competitive_commission_awards
    FOR EACH ROW EXECUTE FUNCTION fn_require_approved_promoter();

CREATE TRIGGER trg_hierarchy_overrides_require_approved_promoter
    BEFORE INSERT ON promoter_hierarchy_overrides
    FOR EACH ROW EXECUTE FUNCTION fn_require_approved_promoter();

CREATE TRIGGER trg_members_require_approved_promoter
    BEFORE INSERT OR UPDATE OF promoter_id ON members
    FOR EACH ROW EXECUTE FUNCTION fn_require_approved_promoter();

-- ─── 2. Role ASESOR_PENDIENTE ───────────────────────────────────────────────

INSERT INTO roles (name, description)
VALUES ('ASESOR_PENDIENTE', 'Asesor auto-registrado pendiente de verificación — solo ve el estado de su solicitud')
ON CONFLICT (name) DO NOTHING;

-- ─── 3. Permissions ─────────────────────────────────────────────────────────

INSERT INTO permission_domains (code, name, icon, description, display_order)
VALUES ('ADVISOR_REQUESTS', 'Solicitudes de asesores', 'i-lucide-user-check',
        'Verificación de los asesores que se registran por su cuenta', 27)
ON CONFLICT (code) DO NOTHING;

-- SYSTEM receives every permission through the V30 trigger.
INSERT INTO permissions (name, domain_id, description)
SELECT v.name, pd.permission_domains_id, v.description
FROM (VALUES
    ('ADVISOR_REGISTRATION_VIEW_OWN', 'ADVISOR_REQUESTS', 'Ver el estado de la solicitud de asesor propia'),
    ('ADVISOR_REGISTRATION_VIEW_ALL', 'ADVISOR_REQUESTS', 'Ver las solicitudes de asesores'),
    ('ADVISOR_REGISTRATION_APPROVE',  'ADVISOR_REQUESTS', 'Verificar (aprobar) a un asesor auto-registrado'),
    ('ADVISOR_REGISTRATION_REJECT',   'ADVISOR_REQUESTS', 'Rechazar o reabrir la solicitud de un asesor')
) AS v(name, domain_code, description)
JOIN permission_domains pd ON pd.code = v.domain_code
ON CONFLICT (name) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.roles_id, p.permissions_id
FROM roles r
CROSS JOIN permissions p
WHERE r.name IN ('SYSTEM', 'ADMINISTRADOR', 'OPERADOR')
  AND p.name IN ('ADVISOR_REGISTRATION_VIEW_ALL', 'ADVISOR_REGISTRATION_APPROVE', 'ADVISOR_REGISTRATION_REJECT')
ON CONFLICT (role_id, permission_id) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.roles_id, p.permissions_id
FROM roles r
CROSS JOIN permissions p
WHERE r.name = 'ASESOR_PENDIENTE'
  AND p.name = 'ADVISOR_REGISTRATION_VIEW_OWN'
ON CONFLICT (role_id, permission_id) DO NOTHING;

-- ─── Fail loudly rather than migrate into a half-applied state ──────────────

DO $$
BEGIN
    IF (SELECT COUNT(*) FROM permissions
        WHERE name IN ('ADVISOR_REGISTRATION_VIEW_OWN', 'ADVISOR_REGISTRATION_VIEW_ALL',
                       'ADVISOR_REGISTRATION_APPROVE', 'ADVISOR_REGISTRATION_REJECT')) <> 4 THEN
        RAISE EXCEPTION 'V266: advisor self-registration permissions were not created';
    END IF;
    IF (SELECT COUNT(*) FROM role_permissions rp
        JOIN roles r ON r.roles_id = rp.role_id AND r.name = 'ASESOR_PENDIENTE') <> 1 THEN
        RAISE EXCEPTION 'V266: ASESOR_PENDIENTE must hold exactly ADVISOR_REGISTRATION_VIEW_OWN';
    END IF;
    IF EXISTS (SELECT 1 FROM promoters WHERE registration_status <> 'APPROVED') THEN
        RAISE EXCEPTION 'V266: existing promoters must be backfilled as APPROVED';
    END IF;
END $$;
