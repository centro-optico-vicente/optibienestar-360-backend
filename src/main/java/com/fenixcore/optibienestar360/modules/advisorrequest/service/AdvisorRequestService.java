package com.fenixcore.optibienestar360.modules.advisorrequest.service;

import com.fenixcore.optibienestar360.core.display.DisplayRef;
import com.fenixcore.optibienestar360.core.display.DisplayRefs;
import com.fenixcore.optibienestar360.core.exception.UnprocessableDetailsException;
import com.fenixcore.optibienestar360.core.util.SearchSpecifications;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestAvailabilityDto;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestAvailabilityRequest;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestCreateRequest;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestCreatedDto;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestDetailDto;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestListItemDto;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.MyAdvisorRequestDto;
import com.fenixcore.optibienestar360.modules.auth.dto.AdminCreateUserRequest;
import com.fenixcore.optibienestar360.modules.auth.dto.LoginResponse;
import com.fenixcore.optibienestar360.modules.auth.dto.UserDto;
import com.fenixcore.optibienestar360.modules.auth.entity.Role;
import com.fenixcore.optibienestar360.modules.auth.entity.User;
import com.fenixcore.optibienestar360.modules.auth.entity.UserRole;
import com.fenixcore.optibienestar360.modules.auth.repository.RoleRepository;
import com.fenixcore.optibienestar360.modules.auth.repository.UserRepository;
import com.fenixcore.optibienestar360.modules.auth.repository.UserRoleRepository;
import com.fenixcore.optibienestar360.modules.auth.service.AuthService;
import com.fenixcore.optibienestar360.modules.auth.service.UserService;
import com.fenixcore.optibienestar360.modules.notification.types.RegistrationApprovedNotification;
import com.fenixcore.optibienestar360.modules.person.entity.Person;
import com.fenixcore.optibienestar360.modules.person.service.PersonService;
import com.fenixcore.optibienestar360.modules.promoter.dto.PromoterCreateRequest;
import com.fenixcore.optibienestar360.modules.promoter.entity.Promoter;
import com.fenixcore.optibienestar360.modules.promoter.entity.Promoter.RegistrationChannel;
import com.fenixcore.optibienestar360.modules.promoter.entity.Promoter.RegistrationStatus;
import com.fenixcore.optibienestar360.modules.promoter.repository.PromoterRepository;
import com.fenixcore.optibienestar360.modules.promoter.service.PromotersService;
import com.fenixcore.optibienestar360.security.RoleNames;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

/**
 * Advisor self-registration ("Quiero ser asesor", V266) — same flow as the
 * ally request (hub ADR 0036) with one difference: an operator must verify
 * the advisor before it works.
 *
 * <p>The public form creates the advisor's login (role
 * {@code ASESOR_PENDIENTE}, which only sees its own request) and its
 * {@code promoters} row in {@code PENDING}: inactive, with an undisclosed
 * placeholder referral code. Until an operator approves it there is no QR
 * (no {@code PROMOTER_VIEW_OWN}, no active row), nothing can be attributed to
 * it by code, and the DB refuses commissions, bonuses, awards and members
 * pointing at it. Approving gives it its real code, activates it and swaps
 * the role for {@code ASESOR}; rejecting suspends the self-registered login;
 * reopening undoes the rejection.</p>
 *
 * <p>Transitions lock the promoter row, so a double click or two operators
 * can't apply one twice.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(readOnly = true)
public class AdvisorRequestService {

    private static final String USER_ACTIVE = "ACTIVE";
    private static final String USER_SUSPENDED = "SUSPENDED";
    private static final Set<String> SORTABLE = Set.of("createdAt", "displayName", "registrationStatus", "approvedAt");
    static final String SOURCE_MODULE = "advisor_request";

    private final PromoterRepository promoterRepository;
    private final PromotersService promotersService;
    private final PersonService personService;
    private final UserService userService;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final UserRoleRepository userRoleRepository;
    private final AuthService authService;
    private final PasswordEncoder passwordEncoder;
    private final RegistrationApprovedNotification registrationApproved;

    // ─── Public form ────────────────────────────────────────────────────────

    /**
     * Creates the login ({@code ASESOR_PENDIENTE}; the password is optional)
     * and the PENDING advisor, and opens the session when {@code httpRequest}
     * is given so the applicant can follow its request from the portal.
     */
    @Transactional
    public AdvisorRequestCreatedDto create(AdvisorRequestCreateRequest req, HttpServletRequest httpRequest) {
        if (req.homepage() != null && !req.homepage().isBlank()) {
            // Honeypot filled: a bot. Same generic 422 as any invalid request.
            log.warn("Advisor request rejected by honeypot");
            throw new IllegalArgumentException("advisor_request.rejected");
        }
        if (!Boolean.TRUE.equals(req.acceptedPortalTerms())) {
            throw new IllegalArgumentException("advisor_request.terms.not_accepted");
        }
        String email = req.email().trim().toLowerCase(Locale.ROOT);
        String documentNumber = req.documentNumber().trim();
        if (userRepository.existsByEmail(email)) {
            throw signInInstead("advisor_request.email.taken");
        }
        Person existing = personService.findByDocument(req.documentType(), documentNumber).orElse(null);
        if (existing != null && userRepository.existsByPersonId(existing.getId())) {
            throw signInInstead("advisor_request.document.has_account");
        }

        String firstName = req.firstName().trim();
        String lastName = req.lastName().trim();
        String mobile = req.mobile().trim();

        // No password: an unusable random one (64 hex chars, BCrypt caps at 72 bytes); the person signs in with an access link.
        String rawPassword = isBlank(req.password())
                ? UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "")
                : req.password();
        Role pendingRole = pendingRole();
        UserDto userDto = userService.createUserWithPasswordHash(new AdminCreateUserRequest(
                email, firstName, null, lastName, null, null, req.documentType(), documentNumber, null, null,
                mobile, List.of(pendingRole.getUuid()), pendingRole.getUuid()), passwordEncoder.encode(rawPassword), null);
        User user = userRepository.findByUuid(userDto.uuid())
                .orElseThrow(() -> new IllegalStateException("user just created not found"));

        Promoter promoter = promotersService.createPendingSelfRegistered(new PromoterCreateRequest(
                firstName + " " + lastName, null, null, user.getUuid(), email, mobile, null,
                null, req.assignedZone(), req.educationLevel(), req.profession(), req.yearsOfExperience(),
                req.lastCompany(), req.lastPosition(), req.vehicle(),
                null, null, null, null, null, null, null, null, req.cityUuid()),
                blankToNull(req.note()));

        log.info("Advisor request {} received (user {})", promoter.getUuid(), user.getUuid());
        LoginResponse session = httpRequest == null ? null
                : authService.openSession(withPendingRole(user, pendingRole), httpRequest);
        return new AdvisorRequestCreatedDto(promoter.getUuid(), promoter.getRegistrationStatus(), email, session);
    }

    /**
     * Live check of the form: whether the email / the cédula already belong to an account — the same two
     * rules {@link #create} enforces, so the form can say "sign in instead" before the person finishes.
     */
    public AdvisorRequestAvailabilityDto availability(AdvisorRequestAvailabilityRequest req) {
        boolean emailTaken = !isBlank(req.email())
                && userRepository.existsByEmail(req.email().trim().toLowerCase(Locale.ROOT));
        boolean documentTaken = !isBlank(req.documentType()) && !isBlank(req.documentNumber())
                && personService.findByDocument(req.documentType(), req.documentNumber().trim())
                        .map(person -> userRepository.existsByPersonId(person.getId()))
                        .orElse(false);
        return new AdvisorRequestAvailabilityDto(emailTaken, documentTaken);
    }

    // ─── Applicant ──────────────────────────────────────────────────────────

    /** The caller's own request (the newest one when it re-registered after a rejection). */
    public MyAdvisorRequestDto getMine(UUID userUuid) {
        Promoter p = promoterRepository.findSelfRegisteredByUserUuid(userUuid).stream().findFirst()
                .orElseThrow(() -> new NoSuchElementException("advisor_request.not_found"));
        return new MyAdvisorRequestDto(p.getUuid(), p.getDisplayName(), p.getEmail(), p.getRegistrationStatus(),
                p.getCreatedAt(), p.getApprovedAt(), p.getRejectionReason());
    }

    // ─── Operator review ────────────────────────────────────────────────────

    /** {@code status} = PENDING | APPROVED | REJECTED (all when blank); {@code q} over name, email and referral code. */
    public Page<AdvisorRequestListItemDto> list(Pageable pageable, String status, String q) {
        Specification<Promoter> spec = requestsSpec(status)
                .and(SearchSpecifications.acrossFields(q, "displayName", "email"));
        return promoterRepository.findAll(spec, resolveSort(pageable)).map(this::toListItem);
    }

    public long count(String status) {
        return promoterRepository.count(requestsSpec(status));
    }

    public AdvisorRequestDetailDto get(UUID uuid) {
        return toDetail(find(uuid));
    }

    /**
     * Operator verification: the advisor gets its real referral code (its QR
     * works from now on), becomes active and can receive commissions; its
     * login swaps {@code ASESOR_PENDIENTE} for {@code ASESOR}.
     */
    @Transactional
    public AdvisorRequestDetailDto approve(UUID uuid, UUID actorUuid) {
        Promoter promoter = lock(uuid);
        if (promoter.getRegistrationStatus() != RegistrationStatus.PENDING) {
            throw new IllegalArgumentException("advisor_request.approve.invalid_state");
        }
        promotersService.activateVerified(promoter, actorUuid);
        User user = promoter.getUser();
        swapRole(user, RoleNames.ADVISOR_PENDING, RoleNames.ADVISOR, actorUuid);
        registrationApproved.publishAfterCommit(RegistrationApprovedNotification.Kind.ADVISOR,
                promoter.getUuid(), promoter.getDisplayName(), Set.of(user.getId()), SOURCE_MODULE,
                user.getPerson() != null ? user.getPerson().getLocale() : null);
        log.info("Advisor request {} approved by {} (code {})", promoter.getUuid(), actorUuid,
                promoter.getReferralCode());
        return toDetail(promoter);
    }

    /** Rejects a PENDING request; the self-registered login is suspended. */
    @Transactional
    public AdvisorRequestDetailDto reject(UUID uuid, String reason, UUID actorUuid) {
        String finalReason = blankToNull(reason);
        if (finalReason == null) {
            throw new IllegalArgumentException("advisor_request.reject.reason_required");
        }
        Promoter promoter = lock(uuid);
        if (promoter.getRegistrationStatus() != RegistrationStatus.PENDING) {
            throw new IllegalArgumentException("advisor_request.reject.invalid_state");
        }
        promoter.setRegistrationStatus(RegistrationStatus.REJECTED);
        promoter.setRejectedAt(Instant.now());
        promoter.setRejectedBy(actorUuid);
        promoter.setRejectionReason(finalReason);
        User user = promoter.getUser();
        if (user != null && onlyPendingRole(user)) {
            user.setStatus(USER_SUSPENDED);
        }
        log.info("Advisor request {} rejected by {}", promoter.getUuid(), actorUuid);
        return toDetail(promoter);
    }

    /** Undoes a rejection: back to PENDING and the suspended pending login works again. */
    @Transactional
    public AdvisorRequestDetailDto reopen(UUID uuid, UUID actorUuid) {
        Promoter promoter = lock(uuid);
        if (promoter.getRegistrationStatus() != RegistrationStatus.REJECTED) {
            throw new IllegalArgumentException("advisor_request.reopen.invalid_state");
        }
        promoter.setRegistrationStatus(RegistrationStatus.PENDING);
        promoter.setRejectedAt(null);
        promoter.setRejectedBy(null);
        promoter.setRejectionReason(null);
        User user = promoter.getUser();
        if (user != null && USER_SUSPENDED.equals(user.getStatus()) && onlyPendingRole(user)) {
            user.setStatus(USER_ACTIVE);
        }
        log.info("Advisor request {} reopened by {}", promoter.getUuid(), actorUuid);
        return toDetail(promoter);
    }

    // ─── Internals ──────────────────────────────────────────────────────────

    private Role pendingRole() {
        return roleRepository.findByName(RoleNames.ADVISOR_PENDING)
                .orElseThrow(() -> new IllegalStateException("role " + RoleNames.ADVISOR_PENDING + " missing"));
    }

    /** Makes sure the freshly created login's role pivot is visible to the session issuer. */
    private User withPendingRole(User user, Role role) {
        boolean held = user.getUserRoles().stream().anyMatch(ur -> ur.getRole().getId().equals(role.getId()));
        if (!held) {
            userRoleRepository.findByUserIdAndRoleId(user.getId(), role.getId())
                    .ifPresent(ur -> user.getUserRoles().add(ur));
        }
        return user;
    }

    /**
     * Deactivates {@code from} and makes {@code to} an effective role — the default one too, unless the
     * login already had another default. A login that did not hold {@code from} keeps its roles.
     */
    private void swapRole(User user, String from, String to, UUID actorUuid) {
        if (user == null) {
            return;
        }
        Role fromRole = roleRepository.findByName(from).orElse(null);
        Role toRole = roleRepository.findByName(to)
                .orElseThrow(() -> new IllegalStateException("role " + to + " missing"));
        if (fromRole == null) {
            return;
        }
        UserRole current = userRoleRepository.findByUserIdAndRoleId(user.getId(), fromRole.getId()).orElse(null);
        if (current == null || !current.isActive()) {
            return;
        }
        current.setActive(false);
        userRoleRepository.save(current);
        UserRole target = userRoleRepository.findByUserIdAndRoleId(user.getId(), toRole.getId()).orElse(null);
        if (target == null) {
            target = new UserRole();
            target.setUser(user);
            target.setRole(toRole);
        } else {
            target.setActive(true);
            target.setExpiresAt(null);
        }
        target.setAssignedBy(actorUuid);
        userRoleRepository.save(target);
        if (user.getDefaultRole() == null || user.getDefaultRole().getId().equals(fromRole.getId())) {
            user.setDefaultRole(toRole);
        }
        if (USER_SUSPENDED.equals(user.getStatus())) {
            user.setStatus(USER_ACTIVE);
        }
    }

    /** The login only carries the pending role — i.e. it exists because of this request. */
    private boolean onlyPendingRole(User user) {
        List<UserRole> roles = userRoleRepository.findByUserIdAndActiveTrue(user.getId());
        return !roles.isEmpty() && roles.stream()
                .allMatch(ur -> RoleNames.ADVISOR_PENDING.equals(ur.getRole().getName()));
    }

    private static Specification<Promoter> requestsSpec(String status) {
        Specification<Promoter> spec = (root, query, cb) ->
                cb.equal(root.get("registrationChannel"), RegistrationChannel.SELF_SERVICE);
        if (!isBlank(status)) {
            RegistrationStatus parsed;
            try {
                parsed = RegistrationStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("advisor_request.status.invalid");
            }
            spec = spec.and((root, query, cb) -> cb.equal(root.get("registrationStatus"), parsed));
        }
        return spec;
    }

    private Promoter find(UUID uuid) {
        return promoterRepository.findByUuid(uuid)
                .filter(p -> p.getRegistrationChannel() == RegistrationChannel.SELF_SERVICE)
                .orElseThrow(() -> new NoSuchElementException("advisor_request.not_found"));
    }

    private Promoter lock(UUID uuid) {
        return promoterRepository.findForUpdateByUuid(uuid)
                .filter(p -> p.getRegistrationChannel() == RegistrationChannel.SELF_SERVICE)
                .orElseThrow(() -> new NoSuchElementException("advisor_request.not_found"));
    }

    private static Pageable resolveSort(Pageable pageable) {
        Sort requested = Sort.by(pageable.getSort().stream()
                .filter(o -> SORTABLE.contains(o.getProperty()))
                .map(o -> new Sort.Order(o.getDirection(), o.getProperty()))
                .toList());
        Sort sort = requested.isSorted() ? requested : Sort.by(Sort.Direction.DESC, "createdAt");
        return pageable.isUnpaged() ? Pageable.unpaged(sort)
                : PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort);
    }

    private AdvisorRequestListItemDto toListItem(Promoter p) {
        Person person = p.getPerson();
        return new AdvisorRequestListItemDto(p.getUuid(), p.getDisplayName(),
                person != null ? person.getDocumentType() : null,
                person != null ? person.getDocumentNumber() : null,
                p.getEmail(), p.getPhone(), p.getAssignedZone(), p.getRegistrationStatus(),
                p.getRegistrationNote(), p.getCreatedAt());
    }

    private AdvisorRequestDetailDto toDetail(Promoter p) {
        Person person = p.getPerson();
        User user = p.getUser();
        AdvisorRequestDetailDto.PortalUser portalUser = user == null ? null
                : new AdvisorRequestDetailDto.PortalUser(user.getUuid(), user.getEmail(), user.getStatus(),
                        userRoleRepository.findByUserIdAndActiveTrue(user.getId()).stream()
                                .map(ur -> ur.getRole().getName()).sorted().toList());
        return new AdvisorRequestDetailDto(p.getUuid(), p.getDisplayName(),
                person != null ? person.getFirstName() : null,
                person != null ? person.getLastName() : null,
                person != null ? person.getDocumentType() : null,
                person != null ? person.getDocumentNumber() : null,
                p.getEmail(), p.getPhone(),
                person != null && person.getCity() != null ? DisplayRefs.ref(person.getCity()) : null,
                p.getAssignedZone(), p.getEducationLevel(), p.getProfession(), p.getYearsOfExperience(),
                p.getLastCompany(), p.getLastPosition(), p.getVehicle(),
                p.getRegistrationStatus(), p.getRegistrationNote(),
                p.isApproved() ? p.getReferralCode() : null,
                p.getCreatedAt(), p.getApprovedAt(), userRef(p.getApprovedBy()),
                p.getRejectedAt(), userRef(p.getRejectedBy()), p.getRejectionReason(), portalUser);
    }

    private DisplayRef userRef(UUID userUuid) {
        return userUuid == null ? null : userRepository.findByUuid(userUuid).map(DisplayRefs::ref).orElse(null);
    }

    /** 422 whose {@code code} property lets the form offer "log in" next to the message. */
    private static UnprocessableDetailsException signInInstead(String code) {
        return new UnprocessableDetailsException(code, null, Map.of("code", code));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String blankToNull(String s) {
        return isBlank(s) ? null : s.trim();
    }
}
