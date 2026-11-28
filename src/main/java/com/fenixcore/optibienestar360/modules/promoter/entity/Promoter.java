package com.fenixcore.optibienestar360.modules.promoter.entity;

import com.fenixcore.optibienestar360.core.entity.BaseEntity;
import com.fenixcore.optibienestar360.core.jpa.CitextJdbcType;
import com.fenixcore.optibienestar360.modules.auth.entity.User;
import com.fenixcore.optibienestar360.modules.catalog.entity.PromoterType;
import com.fenixcore.optibienestar360.modules.person.entity.Person;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcType;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Sales network entity (V25). Each row is either a HUMAN promoter
 * (carries {@link #user} + {@link #person}) or the SYSTEM placeholder
 * INSTITUCION ({@link #isSystem()} = true; both FKs null) that anchors
 * commissions for enrollments lacking a referral code.
 *
 * <p>{@link #referralCode} is the short shareable tag the promoter
 * distributes; it resolves to this row at member enrollment time. The
 * service-layer code-resolver gives precedence to this table over
 * {@code members.referral_code} (V27) when a code happens to be valid
 * for both — sales-team flow wins.</p>
 *
 * <p>{@link #totalReferrals} + {@link #totalCommissionPaid} are
 * <b>cached counters</b> for the leaderboard / dashboard. They are NOT
 * the source of truth (commissions table is); the V26 → promoters
 * counter-update strategy is one of the deferred decisions documented
 * in vertical-8 § Pendientes de análisis.</p>
 *
 * <p>{@code status} is inherited from {@link BaseEntity} as a {@code
 * String}; the V25 CHECK pins it to {@link PromoterStatus} values.</p>
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "promoters")
@AttributeOverride(name = "id", column = @Column(name = "promoters_id", nullable = false, updatable = false))
public class Promoter extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "person_id")
    private Person person;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "promoter_type_id")
    private PromoterType promoterType;

    // ─── Hierarchy (V101) ───────────────────────────────────────────────────

    /**
     * The "cargo" — independent of {@link #promoterType}. NOT NULL at the DB
     * level (every promoter is backfilled to ASESOR); mapped nullable here
     * only because a brand-new transient instance may not have it set yet.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rank_id")
    private PromoterRank rank;

    /**
     * Live pointer to this promoter's current supervisor; {@code null} means
     * top of the chain. History of changes lives in {@link
     * PromoterSupervisorAssignment}, never inferred from this column alone —
     * a commission cut must resolve the supervisor <i>vigente at that cut</i>,
     * not today's.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supervisor_id")
    private Promoter supervisor;

    // ─── Display ───────────────────────────────────────────────────────────

    @Column(name = "display_name", length = 120, nullable = false)
    private String displayName;

    @Column(columnDefinition = "text")
    private String description;

    // ─── Referral tracking ─────────────────────────────────────────────────

    @Column(name = "referral_code", length = 20, unique = true, nullable = false)
    private String referralCode;

    @Column(name = "is_system", nullable = false)
    private boolean system = false;

    // ─── Contact ───────────────────────────────────────────────────────────

    @Column(columnDefinition = "citext")
    @JdbcType(CitextJdbcType.class)
    private String email;

    @Column(length = 30)
    private String phone;

    // ─── Dossier: registration (V182) ──────────────────────────────────────

    /** "Fecha de ingreso" — backfilled from {@code created_at} for pre-V182 rows. */
    @Column(name = "joined_at")
    private LocalDate joinedAt;

    /** "Región/zona asignada" — free text. */
    @Column(name = "assigned_zone", length = 120)
    private String assignedZone;

    // ─── Dossier: executive profile (V182) ─────────────────────────────────

    /** One of {@link EducationLevel}; stored as a String pinned by the V182 CHECK. */
    @Column(name = "education_level", length = 20)
    private String educationLevel;

    @Column(length = 120)
    private String profession;

    @Column(name = "years_of_experience")
    private Short yearsOfExperience;

    @Column(name = "last_company", length = 150)
    private String lastCompany;

    @Column(name = "last_position", length = 100)
    private String lastPosition;

    @Column(length = 120)
    private String vehicle;

    // ─── Snapshot counters (cache only) ────────────────────────────────────

    @Column(name = "total_referrals", nullable = false)
    private int totalReferrals = 0;

    @Column(name = "total_commission_paid", precision = 12, scale = 2, nullable = false)
    private BigDecimal totalCommissionPaid = BigDecimal.ZERO;

    // ─── Registration lifecycle (V266) ─────────────────────────────────────

    /**
     * Operator verification of a self-registered advisor. Only APPROVED rows
     * may be active (DB CHECK), carry their real referral code / QR and
     * receive commissions (DB trigger). Advisors created from the panel are
     * APPROVED from the start.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "registration_status", length = 10, nullable = false)
    private RegistrationStatus registrationStatus = RegistrationStatus.APPROVED;

    @Enumerated(EnumType.STRING)
    @Column(name = "registration_channel", length = 12, nullable = false)
    private RegistrationChannel registrationChannel = RegistrationChannel.ADMIN;

    @Column(name = "registration_note", columnDefinition = "text")
    private String registrationNote;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "approved_by")
    private UUID approvedBy;

    @Column(name = "rejected_at")
    private Instant rejectedAt;

    @Column(name = "rejected_by")
    private UUID rejectedBy;

    @Column(name = "rejection_reason", columnDefinition = "text")
    private String rejectionReason;

    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isApproved() {
        return registrationStatus == RegistrationStatus.APPROVED;
    }

    /** Values for {@link #registrationStatus} pinned by the V266 CHECK. */
    public enum RegistrationStatus {
        PENDING, APPROVED, REJECTED
    }

    /** Values for {@link #registrationChannel} pinned by the V266 CHECK. */
    public enum RegistrationChannel {
        ADMIN, SELF_SERVICE
    }

    /** Values for {@link BaseEntity#getStatus()} pinned by the V25 CHECK. */
    public enum PromoterStatus {
        ACTIVE, INACTIVE, SUSPENDED
    }

    /** Values for {@link #educationLevel} pinned by the V182 CHECK. */
    public enum EducationLevel {
        PRIMARY, SECONDARY, TECHNICAL, UNIVERSITY, POSTGRADUATE
    }
}
