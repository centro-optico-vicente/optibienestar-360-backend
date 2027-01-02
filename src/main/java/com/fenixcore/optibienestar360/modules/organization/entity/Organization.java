package com.fenixcore.optibienestar360.modules.organization.entity;

import com.fenixcore.optibienestar360.core.entity.BaseEntity;
import com.fenixcore.optibienestar360.core.jpa.CitextJdbcType;
import com.fenixcore.optibienestar360.modules.currency.entity.Currency;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcType;

/**
 * The organization/company master (V86, ADR 0015 §4). Single row today
 * (OptiBienestar 360 / Centro Óptico Vicente — V99), shaped to survive an
 * eventual multi-tenant future without rework.
 *
 * <p>{@link #officialCurrency} is the country's legal tender (VES) —
 * facturación/reportes fiscales; {@link #referenceCurrency} is the
 * pricing/quoting currency (USD, per ADR 0008) plans/commissions/prizes are
 * denominated in. Callers resolving "the other currency" when none is given
 * (e.g. converting a USD bonus for display) fall back to
 * {@link #officialCurrency}.</p>
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "organizations")
@AttributeOverride(name = "id", column = @Column(name = "organizations_id", nullable = false, updatable = false))
public class Organization extends BaseEntity {

    @Column(length = 150, nullable = false)
    private String name;

    @Column(name = "legal_name", length = 200)
    private String legalName;

    @Column(name = "tax_identifier", length = 20)
    private String taxIdentifier;

    // ─── Contract header values (V181) — resolved into the T&C templates ───

    /** State of the Registro Mercantil the company is registered in ({@code {{org.registryState}}}). */
    @Column(name = "registry_state", length = 80)
    private String registryState;

    /** City where contracts are signed ({@code {{org.city}}}). */
    @Column(name = "signing_city", length = 80)
    private String signingCity;

    /** Coverage area of the allies network ({@code {{org.serviceArea}}}). */
    @Column(name = "service_area", length = 150)
    private String serviceArea;

    // ─── Institutional contact (V217) — footer of the contracts ────────────

    /** Office address ({@code {{org.address}}}). */
    @Column(columnDefinition = "text")
    private String address;

    /** Contact email ({@code {{org.email}}}). */
    @Column(columnDefinition = "citext")
    @JdbcType(CitextJdbcType.class)
    private String email;

    /** Contact phones as written in the contracts, e.g. {@code "(+58)414-5738530, (+58)424-5984590"} ({@code {{org.phones}}}). */
    @Column(length = 100)
    private String phones;

    // ─── Authorized signatory (V219) — signs for the company in the contracts ───

    /** Full name of the manager who signs for the company ({@code {{org.signatoryName}}}). */
    @Column(name = "signatory_name", length = 200)
    private String signatoryName;

    /** Document type of the signatory: J, V, E, G or P. */
    @Column(name = "signatory_document_type", length = 1)
    private String signatoryDocumentType;

    /** Document number of the signatory; with the type forms {@code {{org.signatoryDocument}}}. */
    @Column(name = "signatory_document_number", length = 20)
    private String signatoryDocumentNumber;

    /** Position of the signatory ({@code {{org.signatoryPosition}}}). */
    @Column(name = "signatory_position", length = 100)
    private String signatoryPosition;

    @Column(name = "logo_key", length = 255)
    private String logoKey;

    // ─── Global social links (shown across the public site) ────────────────

    @Column(length = 30)
    private String whatsapp;

    @Column(length = 255)
    private String instagram;

    @Column(length = 255)
    private String facebook;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "official_currency_id", nullable = false)
    private Currency officialCurrency;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reference_currency_id", nullable = false)
    private Currency referenceCurrency;

    /**
     * Skips the gerencia comercial approval queue (V107) for "regular"
     * commissions — no campaign attribution — auto-approving them straight
     * to {@code APPROVED} at calculation time instead of leaving them {@code
     * PENDING} ({@code CommissionService#qualifiesForAutoApproval}, V172).
     * Defaults {@code false} — opt-in, no behavior change until an admin
     * turns it on. A campaign-linked commission, or one produced by the
     * retroactive/re-rating services, always stays manual regardless of
     * this flag.
     */
    @Column(name = "auto_approve_commissions", nullable = false)
    private boolean autoApproveCommissions;

    /**
     * When {@code true}, {@code GET /v1/public/organization} includes the
     * commercial name, legal name and RIF; otherwise they are returned empty.
     * Contact data is public either way (V261).
     */
    @Column(name = "public_identity_visible", nullable = false)
    private boolean publicIdentityVisible;

    // ─── Public login counters (V265, hub ADR 0042) ─────────────────────────

    /** Which allies the allies card counts (by segment), or {@link AlliesCounterMode#HIDDEN} to not show it. */
    @Enumerated(EnumType.STRING)
    @Column(name = "allies_counter_mode", length = 32, nullable = false)
    private AlliesCounterMode alliesCounterMode = AlliesCounterMode.COMMERCIAL_AND_PROFESSIONAL;

    /** Minimum published allies before the number is shown; below it the card shows a generic text. */
    @Column(name = "allies_counter_min", nullable = false)
    private int alliesCounterMin = 20;

    /** What the members card counts, or {@link MembersCounterMode#HIDDEN} to not show it. */
    @Enumerated(EnumType.STRING)
    @Column(name = "members_counter_mode", length = 32, nullable = false)
    private MembersCounterMode membersCounterMode = MembersCounterMode.MEMBERS_AND_BENEFICIARIES;

    /** Minimum members before the number is shown; below it the card shows a generic text. */
    @Column(name = "members_counter_min", nullable = false)
    private int membersCounterMin = 20;

    /**
     * Which fee types manual subsidies discount (V268, hub ADR 0041 §1).
     * Referral-reward subsidies ignore it. Defaults {@code DISABLED}.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "subsidy_mode", length = 30, nullable = false)
    private SubsidyMode subsidyMode = SubsidyMode.DISABLED;
}
