package com.fenixcore.optibienestar360.modules.promoter.repository;

import com.fenixcore.optibienestar360.modules.promoter.entity.Promoter;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Transactional(readOnly = true)
public interface PromoterRepository extends JpaRepository<Promoter, Long>,
        JpaSpecificationExecutor<Promoter> {

    Optional<Promoter> findByUuid(UUID uuid);

    /** Row lock for the advisor-request transitions (V266): a double click or two operators can't verify twice. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Promoter p WHERE p.uuid = :uuid")
    Optional<Promoter> findForUpdateByUuid(@Param("uuid") UUID uuid);

    /** The self-registered advisor row of a login, whatever its verification state. */
    @Query("SELECT p FROM Promoter p WHERE p.user.uuid = :userUuid AND p.registrationChannel = "
            + "com.fenixcore.optibienestar360.modules.promoter.entity.Promoter.RegistrationChannel.SELF_SERVICE "
            + "ORDER BY p.createdAt DESC")
    List<Promoter> findSelfRegisteredByUserUuid(@Param("userUuid") UUID userUuid);

    /** Current (as-of-now) direct subordinates via the live pointer — the fast path for {@code PromoterHierarchyService}. */
    List<Promoter> findBySupervisorId(Long supervisorId);

    /** Roots of the hierarchy tree — promoters with no supervisor (top of their own chain). */
    List<Promoter> findBySupervisorIsNull();

    /** Natural-key lookup — services that need "the INSTITUCION promoter" resolve by code. */
    Optional<Promoter> findByReferralCode(String referralCode);

    boolean existsByReferralCode(String referralCode);

    /** Cross-table uniqueness pre-check — see V27 referrals deferred-decision item on collisions. */
    boolean existsByUserId(Long userId);

    /** Usage check for {@code UserService.countUsages} — ALL rows (active + inactive). */
    long countByUserId(Long userId);

    /**
     * Resolve the promoter of the JWT-authenticated user for the self-service
     * dashboard {@code GET /v1/me/advisor}. Backed by the V25 partial UNIQUE
     * {@code (user_id) WHERE user_id IS NOT NULL AND is_active=TRUE}, so at most
     * one active row matches.
     */
    @Query("SELECT p FROM Promoter p WHERE p.active = true AND p.user.uuid = :userUuid")
    Optional<Promoter> findActiveByUserUuid(@Param("userUuid") UUID userUuid);

    /**
     * Candidate supervisors for a promoter targeting a given rank — every
     * active promoter whose own rank is strictly above {@code minLevel}
     * (exclusive) and, when {@code maxLevel} is given, at or below it too —
     * powering {@code GET /v1/admin/advisors/eligible-supervisors}.
     * {@code maxLevel = minLevel of the immediate next rank} scopes the
     * result to just that rank ("immediate superiors" — the default);
     * {@code maxLevel = null} widens it to every rank above ("all
     * superiors"). The caller is responsible for treating an empty result as
     * "this is the top rank, no supervisor applies" vs. "no eligible
     * candidate exists yet" — both render the same way here (empty list) but
     * mean different things to the UI. The INSTITUCION system row never
     * qualifies: it is not a person who can supervise anyone.
     */
    @Query("""
            SELECT p FROM Promoter p
            WHERE p.active = true
              AND p.system = false
              AND p.rank IS NOT NULL
              AND p.rank.hierarchyLevel > :minLevel
              AND (:maxLevel IS NULL OR p.rank.hierarchyLevel <= :maxLevel)
              AND (:q IS NULL OR :q = '' OR
                   cast(function('immutable_unaccent', lower(p.displayName)) as string) LIKE cast(function('immutable_unaccent', lower(concat('%', :q, '%'))) as string) OR
                   cast(function('immutable_unaccent', lower(p.referralCode)) as string) LIKE cast(function('immutable_unaccent', lower(concat('%', :q, '%'))) as string))
            ORDER BY p.rank.hierarchyLevel, p.displayName
            """)
    List<Promoter> findEligibleSupervisors(@Param("minLevel") int minLevel, @Param("maxLevel") Integer maxLevel,
                                           @Param("q") String q);
}
