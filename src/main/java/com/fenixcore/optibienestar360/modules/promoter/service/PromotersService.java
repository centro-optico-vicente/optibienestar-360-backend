package com.fenixcore.optibienestar360.modules.promoter.service;

import com.fenixcore.optibienestar360.core.audit.AuditAction;
import com.fenixcore.optibienestar360.core.audit.Auditable;
import com.fenixcore.optibienestar360.core.util.DefaultSortResolver;
import com.fenixcore.optibienestar360.core.util.RsqlFieldValidator;
import com.fenixcore.optibienestar360.core.dto.OptionDto;
import com.fenixcore.optibienestar360.core.util.OptionsSupport;
import com.fenixcore.optibienestar360.core.util.SearchSpecifications;
import com.fenixcore.optibienestar360.core.util.SortFieldValidator;
import com.fenixcore.optibienestar360.core.util.SortOrder;
import com.fenixcore.optibienestar360.modules.auth.entity.User;
import com.fenixcore.optibienestar360.modules.auth.repository.UserRepository;
import com.fenixcore.optibienestar360.modules.catalog.dto.UsageDto;
import com.fenixcore.optibienestar360.modules.catalog.entity.PromoterType;
import com.fenixcore.optibienestar360.modules.catalog.repository.CityRepository;
import com.fenixcore.optibienestar360.modules.catalog.repository.MaritalStatusRepository;
import com.fenixcore.optibienestar360.modules.catalog.repository.PromoterTypeRepository;
import com.fenixcore.optibienestar360.modules.member.repository.MemberPromoterAssignmentRepository;
import com.fenixcore.optibienestar360.modules.member.repository.MemberRepository;
import com.fenixcore.optibienestar360.modules.promoter.entity.AdvisorRankCodes;
import com.fenixcore.optibienestar360.modules.promoter.repository.CommissionRepository;
import com.fenixcore.optibienestar360.modules.promoter.repository.CompetitiveCommissionAwardRepository;
import com.fenixcore.optibienestar360.modules.promoter.repository.PromoterBonusAwardRepository;
import com.fenixcore.optibienestar360.modules.promoter.repository.PromoterMemberContactRepository;
import com.fenixcore.optibienestar360.modules.person.entity.Person;
import com.fenixcore.optibienestar360.modules.person.repository.PersonRepository;
import com.fenixcore.optibienestar360.modules.promoter.dto.PromoterCreateRequest;
import com.fenixcore.optibienestar360.modules.promoter.dto.PromoterDto;
import com.fenixcore.optibienestar360.modules.promoter.dto.PromoterUpdateRequest;
import com.fenixcore.optibienestar360.modules.promoter.entity.Promoter;
import com.fenixcore.optibienestar360.modules.promoter.entity.Promoter.PromoterStatus;
import com.fenixcore.optibienestar360.modules.promoter.entity.PromoterRank;
import com.fenixcore.optibienestar360.modules.promoter.mapper.PromoterMapper;
import com.fenixcore.optibienestar360.modules.promoter.repository.PromoterRankRepository;
import com.fenixcore.optibienestar360.modules.promoter.repository.PromoterRepository;
import io.github.perplexhub.rsql.RSQLJPASupport;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

/**
 * Admin CRUD over {@link Promoter}. Plural-name convention matches
 * {@code PlansService}, {@code MembersService}, {@code PaymentsService}.
 *
 * <p><b>System-row guard:</b> the INSTITUCION row ({@code is_system=true})
 * is seeded in V25 and cannot be created, edited, or deleted via the API.
 * Mutations targeting it surface as 422 {@code promoter.system.not_editable}
 * / {@code .not_deletable}. The V25 partial UNIQUE on
 * {@code WHERE is_system=TRUE} guarantees at most one platform-wide at the
 * DB level as a backstop.</p>
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PromotersService {

    private static final Set<String> ALLOWED_FILTER_FIELDS = Set.of(
            "displayName", "referralCode", "system",
            "totalReferrals", "totalCommissionPaid",
            "createdAt", "updatedAt", "active", "status"
    );

    private static final String[] SEARCHABLE_FIELDS = {
            "displayName", "description", "referralCode", "email", "phone"
    };

    /** {@code user_Display} → login email, {@code person_Display} → full name, {@code promoterType_Display} → catalog name (ADR 0014 defaults, see DisplayRefs). */
    private static final Map<String, SortFieldValidator.SortableField> SORTABLE_FIELDS =
            SortFieldValidator.sortableFieldsOf(Promoter.class, Map.of(
                    "user_Display", "user.email",
                    "person_Display", "person.fullName",
                    "promoterType_Display", "promoterType.name",
                    "rank_Display", "rank.name"
            ));

    /** Length of an auto-generated promoter code — short per PDF #4 ("ej. 6 chars"). */
    private static final int GENERATED_CODE_LENGTH = 6;

    /** Retry cap when an auto-generated candidate collides — a safety net, not a budget. */
    private static final int GENERATION_RETRIES = 10;

    /** Business timezone (ADR 0010) — default {@code joinedAt} is "today" there, not in UTC. */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("America/Caracas");

    private final PromoterRepository repository;
    private final UserRepository userRepository;
    private final MemberRepository memberRepository;
    private final PromoterTypeRepository promoterTypeRepository;
    private final PromoterRankRepository promoterRankRepository;
    private final PromoterMapper mapper;
    private final CommissionRepository commissionRepository;
    private final PromoterBonusAwardRepository promoterBonusAwardRepository;
    private final CompetitiveCommissionAwardRepository competitiveCommissionAwardRepository;
    private final MemberPromoterAssignmentRepository memberPromoterAssignmentRepository;
    private final PromoterMemberContactRepository promoterMemberContactRepository;
    private final DefaultSortResolver defaultSortResolver;
    private final PersonRepository personRepository;
    private final MaritalStatusRepository maritalStatusRepository;
    private final CityRepository cityRepository;
    private final SecureRandom random = new SecureRandom();

    // ─── Read ───────────────────────────────────────────────────────────────

    /** Detail — the only shape that carries the linked person's {@code identity} block. */
    public PromoterDto get(UUID uuid) {
        return mapper.toDetailDto(findManaged(uuid));
    }

    public Page<PromoterDto> list(Pageable pageable, String filter, String q, boolean includeInactive) {
        Pageable defaultedPageable = defaultSortResolver.withDefaultSortIfUnsorted(
                "promoter", pageable);
        Pageable resolvedPageable = SortFieldValidator.resolve(defaultedPageable, SORTABLE_FIELDS, "promoter");
        Specification<Promoter> spec = (includeInactive ? (root, query, cb) -> cb.conjunction() : activeOnly());
        spec = spec.and(approvedOnly());
        if (filter != null && !filter.isBlank()) {
            RsqlFieldValidator.validate(filter, ALLOWED_FILTER_FIELDS,
                    "promoter.filter.field_not_allowed");
            spec = spec.and(RSQLJPASupport.toSpecification(filter));
        }
        if (q != null && !q.isBlank()) {
            spec = spec.and(SearchSpecifications.acrossFields(q, SEARCHABLE_FIELDS));
        }
        return repository.findAll(spec, resolvedPageable).map(mapper::toDto);
    }

    /**
     * Lightweight advisor options for selects/typeaheads: label = display name,
     * code = referral code. {@code q} is accent- and case-insensitive over both;
     * {@code currentValues} are always included so a selected advisor keeps its label.
     *
     * <p>The INSTITUCION system row is left out unless {@code includeSystem}: it is
     * not a person, so it makes no sense as the advisor to assign (an ally's advisor,
     * a member reassignment target). Filters over attributed records (payments,
     * commissions, members) pass {@code includeSystem=true}, since filtering by it
     * finds what nobody brought in. A system row in {@code currentValues} still shows.</p>
     */
    public List<OptionDto> listOptions(String q, int limit, List<UUID> currentValues, boolean includeSystem) {
        return listOptions(q, limit, currentValues, includeSystem, false);
    }

    /**
     * Same as {@link #listOptions(String, int, List, boolean)}; {@code includeInactive} also lists the
     * advisors that were deactivated (with {@code active:false}) — the portfolio-distribution screen
     * picks a departed advisor as the source of the members to move (ADR LOC-0016).
     */
    public List<OptionDto> listOptions(String q, int limit, List<UUID> currentValues, boolean includeSystem,
                                       boolean includeInactive) {
        Specification<Promoter> base = includeInactive ? (root, query, cb) -> cb.conjunction() : activeOnly();
        Specification<Promoter> spec = base.and(approvedOnly())
                .and(SearchSpecifications.acrossFields(q, "displayName", "referralCode"));
        if (!includeSystem) {
            spec = spec.and((root, query, cb) -> cb.isFalse(root.get("system")));
        }
        return OptionsSupport.build(repository, repository::findByUuid, spec, currentValues, limit,
                Promoter::getUuid, Promoter::getReferralCode, Promoter::getDisplayName, Promoter::isActive);
    }

    /** The sort {@link #list} actually applies — see {@link DefaultSortResolver#effectiveSort}. */
    public List<SortOrder> effectiveSort(Pageable pageable) {
        return defaultSortResolver.effectiveSort("promoter", pageable);
    }

    // ─── Create ─────────────────────────────────────────────────────────────

    @Transactional
    @Auditable(entity = "promoter", action = AuditAction.CREATE)
    public PromoterDto create(PromoterCreateRequest req) {
        return mapper.toDetailDto(repository.save(buildNew(req)));
    }

    /**
     * Self-registered advisor (V266): same row as {@link #create} but PENDING
     * operator verification — inactive, {@code INACTIVE} status and an
     * undisclosed placeholder referral code, so it has no QR, cannot be
     * resolved by code and receives no commissions until
     * {@link #activateVerified} runs.
     */
    @Transactional
    public Promoter createPendingSelfRegistered(PromoterCreateRequest req, String note) {
        Promoter promoter = buildNew(req);
        promoter.setReferralCode(generatePlaceholderReferralCode());
        promoter.setActive(false);
        promoter.setStatus(PromoterStatus.INACTIVE.name());
        promoter.setRegistrationStatus(Promoter.RegistrationStatus.PENDING);
        promoter.setRegistrationChannel(Promoter.RegistrationChannel.SELF_SERVICE);
        promoter.setRegistrationNote(note);
        return repository.save(promoter);
    }

    /**
     * Operator verification of a self-registered advisor: gives it its real
     * referral code (the one the QR carries), activates it and stamps who
     * approved it. From here on it can be attributed members and commissions.
     */
    @Transactional
    public void activateVerified(Promoter promoter, UUID actorUuid) {
        promoter.setRegistrationStatus(Promoter.RegistrationStatus.APPROVED);
        promoter.setApprovedAt(java.time.Instant.now());
        promoter.setApprovedBy(actorUuid);
        promoter.setRejectedAt(null);
        promoter.setRejectedBy(null);
        promoter.setRejectionReason(null);
        promoter.setReferralCode(generateUniqueReferralCode());
        promoter.setJoinedAt(LocalDate.now(BUSINESS_ZONE));
        promoter.setActive(true);
        promoter.setStatus(PromoterStatus.ACTIVE.name());
    }

    private Promoter buildNew(PromoterCreateRequest req) {
        User user = userRepository.findByUuid(req.userUuid())
                .orElseThrow(() -> new NoSuchElementException("user.not_found"));
        Person person = user.getPerson();

        // Reject if the user is already a promoter — keeps the partial
        // UNIQUE (user_id WHERE is_active) free for a clean re-create flow.
        if (repository.existsByUserId(user.getId())) {
            throw new IllegalArgumentException("promoter.user.already_assigned");
        }

        // Optional code (PDF #4): blank → auto-generate a short unique tag;
        // supplied → validate cross-table uniqueness. Either way the promoter
        // ends up with a unique referral_code used to track its affiliates.
        String referralCode = resolveReferralCode(req.referralCode());

        Promoter promoter = new Promoter();
        promoter.setDisplayName(req.displayName());
        promoter.setDescription(req.description());
        promoter.setReferralCode(referralCode);
        promoter.setSystem(false);  // API never creates system rows
        promoter.setUser(user);
        promoter.setPerson(person);
        promoter.setEmail(req.email());
        promoter.setPhone(req.phone());
        promoter.setPromoterType(resolvePromoterType(req.promoterTypeUuid()));
        promoter.setRank(resolveBaseRank());
        promoter.setStatus(PromoterStatus.ACTIVE.name());

        applyDossier(promoter, req.joinedAt(), req.assignedZone(), req.educationLevel(), req.profession(),
                req.yearsOfExperience(), req.lastCompany(), req.lastPosition(), req.vehicle());
        if (promoter.getJoinedAt() == null) {
            promoter.setJoinedAt(LocalDate.now(BUSINESS_ZONE));
        }
        applyIdentity(person, req.firstName(), req.lastName(), req.documentType(), req.documentNumber(),
                req.birthDate(), req.maritalStatusUuid(), req.landlinePhone(), req.address(), req.cityUuid());
        return promoter;
    }

    // ─── Update ─────────────────────────────────────────────────────────────

    @Transactional
    @Auditable(entity = "promoter", action = AuditAction.UPDATE, uuidArgIndex = 0)
    public PromoterDto update(UUID uuid, PromoterUpdateRequest req) {
        Promoter promoter = findManaged(uuid);
        ensureNotSystemRow(promoter);

        if (req.displayName() != null) promoter.setDisplayName(req.displayName());
        if (req.description() != null) promoter.setDescription(req.description());
        if (req.email() != null)       promoter.setEmail(req.email());
        if (req.phone() != null)       promoter.setPhone(req.phone());
        if (req.promoterTypeUuid() != null) promoter.setPromoterType(resolvePromoterType(req.promoterTypeUuid()));
        if (!promoter.isApproved() && (Boolean.TRUE.equals(req.active())
                || PromoterStatus.ACTIVE.name().equals(req.status()))) {
            // An unverified self-registered advisor is activated only through its verification.
            throw new IllegalArgumentException("promoter.not_verified");
        }
        if (req.active() != null)      promoter.setActive(req.active());
        if (req.status() != null)      promoter.setStatus(req.status());

        applyDossier(promoter, req.joinedAt(), req.assignedZone(), req.educationLevel(), req.profession(),
                req.yearsOfExperience(), req.lastCompany(), req.lastPosition(), req.vehicle());
        applyIdentity(promoter.getPerson(), req.firstName(), req.lastName(), req.documentType(),
                req.documentNumber(), req.birthDate(), req.maritalStatusUuid(), req.landlinePhone(),
                req.address(), req.cityUuid());

        return mapper.toDetailDto(promoter);  // dirty-check flushes on commit
    }

    // ─── Delete (soft) ──────────────────────────────────────────────────────

    /**
     * Counts real FK references to this promoter across every table that
     * carries one: {@code members.promoter_id} (permanent attribution),
     * {@code commissions.promoter_id}, {@code promoter_bonus_awards},
     * {@code competitive_commission_awards} (leaderboard's successor, Fase 3),
     * {@code member_promoter_assignments} (both as {@code from_promoter_id}
     * and {@code to_promoter_id}), and {@code promoter_member_contacts}
     * (insert-only outreach log — its rows are still real FK rows that would
     * violate a hard delete).
     */
    public long countUsages(UUID uuid) {
        Promoter promoter = findManaged(uuid);
        Long id = promoter.getId();
        long members = memberRepository.countByPromoterId(id);
        long commissions = commissionRepository.countByPromoterId(id);
        long bonusAwards = promoterBonusAwardRepository.countByPromoterId(id);
        long competitiveAwards = competitiveCommissionAwardRepository.countByPromoter_Id(id);
        long assignmentsFrom = memberPromoterAssignmentRepository.countByFromPromoterId(id);
        long assignmentsTo = memberPromoterAssignmentRepository.countByToPromoterId(id);
        long contacts = promoterMemberContactRepository.countByPromoterId(id);
        return members + commissions + bonusAwards + competitiveAwards
                + assignmentsFrom + assignmentsTo + contacts;
    }

    public UsageDto getUsage(UUID uuid) {
        long count = countUsages(uuid);
        return new UsageDto(count > 0, count);
    }

    /**
     * Smart delete: hard-deletes only when {@code physical=true} AND the
     * promoter is genuinely unreferenced (re-checked here, not trusted from
     * the caller, to avoid a race between the usage check and the delete).
     * Otherwise falls back to the existing soft-delete. Omitting
     * {@code physical} (default {@code false}) reproduces the prior
     * behavior exactly. The SYSTEM (INSTITUCION) row stays undeletable
     * either way.
     */
    @Transactional
    @Auditable(entity = "promoter", action = AuditAction.DELETE, uuidArgIndex = 0)
    public void delete(UUID uuid, boolean physical) {
        Promoter promoter = findManaged(uuid);
        ensureNotSystemRow(promoter);
        long usages = countUsages(uuid);
        if (physical && usages == 0) {
            repository.delete(promoter);
            return;
        }
        promoter.setActive(false);
        promoter.setStatus(PromoterStatus.INACTIVE.name());
    }

    // ─── Helpers ────────────────────────────────────────────────────────────

    /**
     * PATCH-style: non-null values are applied, nulls keep the current value;
     * a blank string clears an optional text field (stored as {@code NULL}).
     */
    private static void applyDossier(Promoter promoter, LocalDate joinedAt, String assignedZone,
                                     String educationLevel, String profession, Short yearsOfExperience,
                                     String lastCompany, String lastPosition, String vehicle) {
        if (joinedAt != null)          promoter.setJoinedAt(joinedAt);
        if (assignedZone != null)      promoter.setAssignedZone(blankToNull(assignedZone));
        if (educationLevel != null)    promoter.setEducationLevel(educationLevel);
        if (profession != null)        promoter.setProfession(blankToNull(profession));
        if (yearsOfExperience != null) promoter.setYearsOfExperience(yearsOfExperience);
        if (lastCompany != null)       promoter.setLastCompany(blankToNull(lastCompany));
        if (lastPosition != null)      promoter.setLastPosition(blankToNull(lastPosition));
        if (vehicle != null)           promoter.setVehicle(blankToNull(vehicle));
    }

    /**
     * Writes the dossier identity fields onto the linked {@code persons} row
     * (PATCH-style, same delegation as {@code MembersService.update}). A
     * cédula change is pre-checked against the {@code persons} UNIQUE
     * (document_type, document_number) for a clean 422 instead of a 409 from
     * the constraint. A promoter without a person (only the system row, which
     * is rejected earlier) silently has nothing to update.
     */
    private void applyIdentity(Person person, String firstName, String lastName, String documentType,
                               String documentNumber, LocalDate birthDate, UUID maritalStatusUuid,
                               String landlinePhone, String address, UUID cityUuid) {
        if (person == null) return;
        if (documentType != null || documentNumber != null) {
            String newType = documentType != null ? documentType : person.getDocumentType();
            String newNumber = documentNumber != null ? documentNumber : person.getDocumentNumber();
            personRepository.findByDocumentTypeAndDocumentNumber(newType, newNumber)
                    .filter(other -> !other.getId().equals(person.getId()))
                    .ifPresent(other -> {
                        throw new IllegalArgumentException("promoter.person.document_duplicate");
                    });
            person.setDocumentType(newType);
            person.setDocumentNumber(newNumber);
        }
        // first/last name are NOT NULL on persons — a blank value is ignored, never cleared.
        if (firstName != null && !firstName.isBlank()) person.setFirstName(firstName.trim());
        if (lastName != null && !lastName.isBlank())   person.setLastName(lastName.trim());
        if (birthDate != null)         person.setBirthDate(birthDate);
        if (maritalStatusUuid != null) person.setMaritalStatus(maritalStatusRepository.findByUuid(maritalStatusUuid)
                .orElseThrow(() -> new NoSuchElementException("marital_status.not_found")));
        if (landlinePhone != null)     person.setLandlinePhone(blankToNull(landlinePhone));
        if (address != null)           person.setAddress(blankToNull(address));
        if (cityUuid != null)          person.setCity(cityRepository.findByUuid(cityUuid)
                .orElseThrow(() -> new NoSuchElementException("city.not_found")));
    }

    private Promoter findManaged(UUID uuid) {
        return repository.findByUuid(uuid)
                .orElseThrow(() -> new NoSuchElementException("promoter.not_found"));
    }

    private PromoterType resolvePromoterType(UUID uuid) {
        if (uuid == null) return null;
        return promoterTypeRepository.findByUuid(uuid)
                .orElseThrow(() -> new NoSuchElementException("promoter_type.not_found"));
    }

    /**
     * Every promoter created via this endpoint starts at the base rank
     * (V101) — rank changes go through {@code
     * PromoterHierarchyService.assignSupervisor}'s validation path via a
     * dedicated promotion flow, never a bare field on this create request.
     */
    private PromoterRank resolveBaseRank() {
        return promoterRankRepository.findByCode(AdvisorRankCodes.ADVISOR)
                .orElseThrow(() -> new IllegalStateException("promoter_rank.base_rank_missing"));
    }

    private static void ensureNotSystemRow(Promoter promoter) {
        if (promoter.isSystem()) {
            throw new IllegalArgumentException("promoter.system.not_editable");
        }
    }

    /**
     * Resolves the code for a new promoter: blank input → auto-generate a short
     * unique tag; supplied input → normalize + cross-table uniqueness pre-check
     * (promoters and members share one referral-code namespace, V27 design), for
     * a clean 422 before the V25 UNIQUE fires.
     */
    private String resolveReferralCode(String requested) {
        String code = normalize(requested);
        if (code == null) {
            return generateUniqueReferralCode();
        }
        if (repository.existsByReferralCode(code)) {
            throw new IllegalArgumentException("promoter.referral_code.duplicate");
        }
        if (memberRepository.findByReferralCode(code).isPresent()) {
            throw new IllegalArgumentException("promoter.referral_code.duplicate.member");
        }
        return code;
    }

    private String generateUniqueReferralCode() {
        for (int attempt = 0; attempt < GENERATION_RETRIES; attempt++) {
            String candidate = randomCode();
            if (!repository.existsByReferralCode(candidate)
                    && memberRepository.findByReferralCode(candidate).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("promoter.referral_code.generation_exhausted");
    }

    /**
     * Code of a promoter awaiting verification: {@code PEND-} + 15 random chars (fits the V25 format
     * {@code ^[A-Z0-9-]{4,20}$}). Never shown to anyone and replaced on approval, so nobody can use it.
     */
    private String generatePlaceholderReferralCode() {
        for (int attempt = 0; attempt < GENERATION_RETRIES; attempt++) {
            StringBuilder sb = new StringBuilder("PEND-");
            for (int i = 0; i < 15; i++) {
                sb.append(ReferralCodeService.ALPHABET.charAt(random.nextInt(ReferralCodeService.ALPHABET.length())));
            }
            String candidate = sb.toString();
            if (!repository.existsByReferralCode(candidate)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("promoter.referral_code.generation_exhausted");
    }

    /** Uses {@link ReferralCodeService#ALPHABET} (0/O/1/I/L omitted) for print-safe codes. */
    private String randomCode() {
        StringBuilder sb = new StringBuilder(GENERATED_CODE_LENGTH);
        for (int i = 0; i < GENERATED_CODE_LENGTH; i++) {
            sb.append(ReferralCodeService.ALPHABET.charAt(random.nextInt(ReferralCodeService.ALPHABET.length())));
        }
        return sb.toString();
    }

    private static String blankToNull(String value) {
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String normalize(String code) {
        if (code == null) return null;
        String trimmed = code.trim();
        return trimmed.isEmpty() ? null : trimmed.toUpperCase();
    }

    private static Specification<Promoter> activeOnly() {
        return (root, query, cb) -> cb.isTrue(root.get("active"));
    }

    /** Self-registered advisors awaiting verification live in the advisor-requests inbox, not in the advisor lists. */
    private static Specification<Promoter> approvedOnly() {
        return (root, query, cb) -> cb.equal(root.get("registrationStatus"), Promoter.RegistrationStatus.APPROVED);
    }
}
