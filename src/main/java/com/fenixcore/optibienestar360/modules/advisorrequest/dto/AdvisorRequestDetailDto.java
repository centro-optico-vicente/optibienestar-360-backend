package com.fenixcore.optibienestar360.modules.advisorrequest.dto;

import com.fenixcore.optibienestar360.core.display.Display;
import com.fenixcore.optibienestar360.core.display.DisplayRef;
import com.fenixcore.optibienestar360.modules.promoter.entity.Promoter;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Detail of a self-registered advisor for the operator who verifies it
 * ({@code GET /v1/admin/advisor-requests/{uuid}}). {@code referralCode} is
 * null until it is APPROVED: the placeholder of a pending advisor is never
 * disclosed.
 */
public record AdvisorRequestDetailDto(
        UUID uuid,
        String displayName,
        String firstName,
        String lastName,
        String documentType,
        String documentNumber,
        String email,
        String phone,
        @Display DisplayRef city,
        String assignedZone,
        @Display(Display.Kind.ENUM) String educationLevel,
        String profession,
        Short yearsOfExperience,
        String lastCompany,
        String lastPosition,
        String vehicle,
        @Display(value = Display.Kind.ENUM, enumScope = "promoter.registration_status")
        Promoter.RegistrationStatus registrationStatus,
        String registrationNote,
        String referralCode,
        @Display(Display.Kind.DATETIME) Instant createdAt,
        @Display(Display.Kind.DATETIME) Instant approvedAt,
        @Display DisplayRef approvedBy,
        @Display(Display.Kind.DATETIME) Instant rejectedAt,
        @Display DisplayRef rejectedBy,
        String rejectionReason,
        PortalUser user
) {

    /** The applicant's login: email, status and its active roles. */
    public record PortalUser(UUID uuid, String email, String status, List<String> roles) {}
}
