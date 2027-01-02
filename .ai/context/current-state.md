# Estado actual del backend (snapshot)

> **Actualizado:** 2027-01-01 — cifras recalculadas contra `origin/main` (`0365e233`, release 0.1.019) y cambios recientes; el resto de la tabla sigue como en el refresh anterior.
>
> **Refresh anterior:** 2026-10-24 — reescrito contra `origin/main` (`11d75da`, PR #337). Reemplaza el snapshot de bootstrap del 2026-05-31 y la nota de refresh parcial del 2026-10-08 (cierra el hallazgo H-E-1 de la [auditoría del hub 2026-09-23](https://github.com/fenix-core/centro-optico-vicente/blob/main/.ai/notes/2026-09-23_audit.md) y el B-19 / recomendación 5 de su anexo de backend).
>
> Qué existe HOY en `optibienestar-360-backend`. Actualizar al cierre de cada sesión productiva. **No duplicar aquí el avance por vertical** — la fuente de verdad son los checkboxes de [`../checklists/`](../checklists/) y el dashboard de [`../checklist.md`](../checklist.md).

## Resumen

| Aspecto | Estado |
|---|---|
| Stack | ✅ Spring Boot 4.0.6 + Java 25 + Gradle 9.4.1, Jetty embebido ([ADR LOC-0001](../decisions/loc-0001-jetty-over-tomcat.md)) |
| Código | ✅ 1192 archivos Java en `src/main/java`; 138 clases `@RestController` |
| Paquetes raíz | ✅ `core/` (audit, config, display, dto, entity, exception, jpa, util, validation, web) · `security/` (JWT + `PermissionResolver`) · `common/` (email, storage, system-info) · `modules/` |
| Módulos de negocio (`modules/`) | ✅ 34: `advisorrequest`, `affiliation`, `ally`, `allyrequest`, `auth`, `bank`, `benefit`, `birthday`, `campaign`, `card`, `catalog`, `contact`, `corporate`, `currency`, `dashboard`, `document`, `exchangerate`, `media`, `member`, `membership`, `notification`, `onboarding`, `organization`, `patientaccess`, `payment`, `person`, `product`, `promoter`, `promotion`, `scheduling`, `subsidy`, `system`, `terms`, `validator` |
| Migraciones Flyway | ✅ 259 archivos `V*.sql`, última `V269__subsidy_exceed_discount_cap_permission.sql` (hay huecos de numeración, ver `git log` de cada migración). JPA en `validate` en todos los perfiles; nunca editar una migración aplicada |
| Persistencia | ✅ PostgreSQL 15, PK `{tabla}_id BIGINT` + `uuid` público ([ADR LOC-0005](../decisions/loc-0005-table-id-convention.md)), soft-delete ([LOC-0002](../decisions/loc-0002-soft-delete.md)), columnas de auditoría ([LOC-0003](../decisions/loc-0003-audit-columns.md)) |
| Seguridad | ✅ JWT (access + refresh en Redis, `sid`), autorización por **permiso** granular vía `@PreAuthorize(hasAuthority)` — el JWT lleva permisos, no roles ([spec 05](../specs/05-roles-permissions.md)) |
| Contrato JSON | ✅ camelCase + convención `_Display` ([hub ADR 0019](https://github.com/fenix-core/centro-optico-vicente/blob/main/.ai/decisions/0019-api-json-casing-contract.md), [hub ADR 0014](https://github.com/fenix-core/centro-optico-vicente/blob/main/.ai/decisions/0014-display-value-convention.md)) — ver [`api-conventions.md`](api-conventions.md) |
| Auditoría | ✅ `@Auditable` + 3 tablas de bitácora + `entity_config` ([spec 16](../specs/16-audit.md)) |
| i18n | ✅ Bilingüe `es`/`en` (`messages*.properties`, plantillas de correo `_es`/`_en`) — [spec 14](../specs/14-i18n.md), vertical 11 al 100 % |
| Multi-moneda | ✅ `currencies` / `exchange_rates` / `organizations` ([hub ADR 0015](https://github.com/fenix-core/centro-optico-vicente/blob/main/.ai/decisions/0015-multi-currency-exchange-rates.md)) |
| Reportes | ✅ 4 reportes JasperReports (`resources/reports/*.jrxml`, `GenericDocumentController`) + persistencia `attached_files` / `report_audit_log` ([hub ADR 0020](https://github.com/fenix-core/centro-optico-vicente/blob/main/.ai/decisions/0020-reporting-engine-reality-amendment.md)). openhtmltopdf + fastexcel también en el classpath ([spec 15](../specs/15-reporting-documents.md)) |
| Jobs programados | ✅ 22 implementaciones de `ScheduledJobRunner` sobre `scheduled_jobs`; cada disparo lo ejecuta una sola instancia (V267) (módulo `scheduling`, CRUD admin en `AdminScheduledJobController`) |
| Cache | ✅ Spring Cache: `simple` en dev, Redis en prod; Caffeine disponible |
| Storage | ✅ Spring Cloud AWS S3 → Cloudflare R2 (MinIO en dev) ([spec 08](../specs/08-storage-r2.md)) |
| Correo | ✅ `EmailService` + plantillas Thymeleaf bilingües en `resources/templates/` |
| API docs | ✅ springdoc: `/swagger-ui.html` (redirects de variantes `/swagger-ui*` → `/swagger-ui/index.html`), `/v3/api-docs`; expuestos según `SPRINGDOC_ENABLED` (default `true` en dev, `false` en prod; staging lo activa) |
| Tests | ✅ 218 clases `*Test` (unitarias, JUnit 5 + Mockito) + 74 `*IT` (integración contra PostgreSQL). **No correr en local** — CI los corre |
| CI/CD | ✅ `.github/workflows/ci.yaml` (`./gradlew build` con servicio `postgres:15-alpine`) + `publish.yaml` (imagen Docker con el JAR probado en el mismo job; requiere `target: from-prebuilt` + `build-contexts` + `no-cache` y verifica el SHA-256 antes del push) |
| Docker | ✅ `docker/alpine.Dockerfile` + `docker/debian.Dockerfile` |
| Arranque local | ✅ `start.sh` (perfil dev) — ver [playbook `local-build`](../playbooks/local-build.md) y `GUIA-DESARROLLO-LOCAL.md` |

## Dónde mirar el detalle

| Necesito | Archivo |
|---|---|
| Avance por vertical / qué falta | [`../checklist.md`](../checklist.md) + [`../checklists/`](../checklists/) |
| Esquema de BD | [`../specs/02-database.md`](../specs/02-database.md) + `src/main/resources/db/migration/` |
| Pagos unificados IN/OUT | [`../specs/11-billing-manual.md`](../specs/11-billing-manual.md) |
| Motor de comisiones | [`../specs/12-commissions.md`](../specs/12-commissions.md) |
| Crear entidad / migración / endpoint / rol | [`../playbooks/`](../playbooks/) |

## Cómo se recalculan las cifras de este snapshot

```bash
git ls-tree -r --name-only origin/main src/main/resources/db/migration | grep -c '\.sql$'   # migraciones
git ls-tree -r --name-only origin/main src/main/java | grep -c '\.java$'                   # archivos Java
git grep -l '@RestController' origin/main -- src/main/java | wc -l                          # controllers
git ls-tree -r --name-only origin/main src/test/java | grep -c 'Test\.java$'              # tests unitarios
git ls-tree -r --name-only origin/main src/test/java | grep -c 'IT\.java$'                # tests de integración
```

## Cambios recientes

- **2027-01-01** — Release 0.1.019, desplegada en test. Subsidios por organización ([hub ADR 0041](https://github.com/centro-optico-vicente/centro-optico-vicente/blob/main/.ai/decisions/0041-organization-subsidy-mode.md)): modo y origen (#477, V268; incluye #479, descuento de inscripción) y tope de descuento del asesor (#478, V269). QA manual pendiente.
- **2026-12-31** — Cada tarea programada corre una sola vez entre instancias (#488, V267); la imagen de release lleva el JAR ya probado (#489); tests en dos forks (#491); reglas de roles y permisos de reportes alineados (#485, #486).
- **2026-11-26/28** — Contadores públicos del login (#482, V265), auto-registro de asesores con verificación (#483, V266) y tarjeta de cumpleaños según el rol (#484).
- **2026-11-22** — Límite por IP del formulario de contacto (#475), retiro de los alias `/services` (#474) y validación del contenido de los archivos subidos (#473).
- **2026-11-14** — Campañas con cupos (hub ADR 0038, V254–V257 y V260): descuento fijo o porcentual (#453), cierre configurable y tope compartido (#454), ciclo de vida del cupo `PENDING`→`CONFIRMED` con el job `CAMPAIGN_LIFECYCLE` cada hora (#455), vales de beneficios de aliados (#456) y conciliación del cupo con los pagos: plazo congelado con pago en revisión, confirmar/liberar a mano, reporte de inconsistencias, avisos y sección "Pagos" de la campaña (#460).
- **2026-11-14** — Mensualidad en el carnet (V258, #458): `GET /v1/me/digital-card` devuelve `monthlyFee` + `currency_Code` para prellenar el pago del afiliado.
- **2026-11-14** — Rol de inicio elegible (#447, #450, V251): `PUT /v1/me/default-role`; `RoleUserDto.isDefault`; quitar el rol limpia `default_role`.
- **2026-11-14** — CI de release (#461): `publish.yaml` fija el `search_path` del rol de CI como `ci.yaml`; sin eso la release 0.1.011 falló 6 ITs.
- **2026-11-14** — Notificaciones en la app (V259, hub ADR 0039): tabla `user_notifications` (la bandeja, una fila por usuario) separada de la cola de correo `notifications` (V28). `UserNotificationPublisher` es la única entrada para crear avisos (destinatarios por usuario, rol o permiso resueltos al publicar; dedup por `dedupKey`; correo opcional por la cola V28). API propia del usuario, solo con sesión: `GET /v1/me/notifications`, `GET /v1/me/notifications/unread-count`, `POST /v1/me/notifications/{uuid}/read`, `POST /v1/me/notifications/read-all`. Primer tipo `REGISTRATION_APPROVED`, publicado tras el commit al aprobar una solicitud de aliado o de afiliación; los correos no cambian.
- **2026-11-13** — Una cuenta, varios segmentos (C2B afiliado, B2B/B2P aliado, B2C asesor). Una persona que ya tiene cuenta se suma a otro segmento sin crear otra: `POST /v1/me/affiliation-request` (asesor o aliado que se afilia) abre el borrador de afiliación sobre su propia cuenta, y `POST /v1/me/ally-requests` (afiliado que tiene comercio o profesión) crea el aliado pendiente con su propia persona. La cuenta gana el rol pendiente (`AFILIADO_PENDIENTE` / `ALIADO_PENDIENTE`) junto a los que tenía, y la respuesta trae una sesión ya cambiada a ese rol. Al aprobar, el rol por defecto solo cambia si era el pendiente. Si se descarta el borrador, a una cuenta con otros roles solo se le quita el rol pendiente (sin cerrar la cuenta). Los formularios públicos siguen pidiendo iniciar sesión cuando la cédula o el correo ya tienen cuenta. Contratos por segmento: PR #416.
- **2026-10-21** — Solicitudes de afiliación (V190): la autoafiliación pública deja de crear usuario/afiliado/membresía al instante. `POST /v1/public/affiliation-requests` guarda la solicitud `PENDING` con el hash BCrypt de la contraseña y la evidencia del contrato (texto con los datos de la persona + sha256 + versión + IP/User-Agent); `POST /v1/public/terms/AFILIADO/preview` arma el contrato en vivo. Revisión en `/v1/admin/affiliation-requests` (corregir, aprobar, rechazar con motivo) con bitácora `affiliation_request_logs`; al aprobar, si el texto del contrato con los datos finales es el mismo (sha256) se registra la aceptación `SELF_SERVICE`, si no se le pide al entrar. Correos recibida / aprobada (enlace al login, `app.frontend-url`) / rechazada. Permisos `AFFILIATION_REQUEST_*`. Módulo `modules/affiliation`; se retiró `PublicAffiliationService`.
- **2026-10-22** — Afiliación asistida (V194, documento del cliente F1): `POST /v1/me/advisor/affiliation-requests` (alias `/v1/advisors/me/...`, permiso `AFFILIATION_REQUEST_CREATE_ASSISTED` para ASESOR y ADMINISTRADOR) crea la solicitud con `channel = ASSISTED`, atribuida al asesor que llama y `created_by` = su usuario. Contraseña opcional (`password_hash` nullable solo en ASSISTED, CHECK): al aprobar sin contraseña el usuario recibe una clave aleatoria inutilizable y el correo de aprobación trae el enlace "activa tu cuenta / crea tu contraseña" (token de restablecimiento con TTL `app.affiliation-requests.activation-ttl-hours`, 72 h). La aceptación del contrato se registra con canal `ASSISTED`. Aviso al personal por cada solicitud nueva (pública o asistida): correo a `app.affiliation-requests.notify-to` (por defecto `mail.admin`; vacío lo apaga) con solicitante, plan, canal, asesor y enlace a `/dashboard/affiliation-requests/{uuid}` (`AffiliationRequestStaffNotifier`, after-commit, best-effort).
- **2026-05-31** — Tabla `permission_domains` (10 dominios UI con `code`/`name`/`icon`/`display_order`) consolidada en V5; nuevo permiso `ROLE_PERMISSION_EDIT` consolidado en V6 (asignado solo a SYSTEM); `permissions.domain` (texto) → `domain_id` (FK); entidad `PermissionDomain` + repo + `Permission` refactor a `@ManyToOne`; DTOs `PermissionDto`/`PermissionDomainDto`; `PermissionService.getCatalog()` + `PermissionController GET /v1/admin/permissions` con `@PreAuthorize("hasAuthority('ROLE_PERMISSION_EDIT')")`; ADR 0009 espejado al backend; convenciones de trabajo con IA agregadas a `.ai/CLAUDE.md`.
- **2026-05-28** — Connection limits + statement timeouts por rol DB (V3 hardening, deployment env vars).
- **2026-05-25** — Endpoint `/v1/system-info` con metadata de release.
- **2026-05-18 → 2026-05-24** — Bootstrap completo del módulo auth (login/refresh/logout/recover/me/admin users), módulo catalog (10 catálogos públicos+admin), módulo contact. Migraciones V1–V10. Hardening Postgres (REVOKE PUBLIC, search_path, connection limits).
- **2026-05-18 (inicial)** — Bootstrap Spring Boot 4 + Java 25 + dependencias clave + `.ai/` local.
