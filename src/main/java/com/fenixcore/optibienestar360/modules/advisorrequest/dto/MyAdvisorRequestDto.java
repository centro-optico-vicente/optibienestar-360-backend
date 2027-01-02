package com.fenixcore.optibienestar360.modules.advisorrequest.dto;

import com.fenixcore.optibienestar360.core.display.Display;
import com.fenixcore.optibienestar360.modules.promoter.entity.Promoter;

import java.time.Instant;
import java.util.UUID;

/** The applicant's own view of its advisor request ({@code GET /v1/me/advisor-request}). */
public record MyAdvisorRequestDto(
        UUID uuid,
        String displayName,
        String email,
        @Display(value = Display.Kind.ENUM, enumScope = "promoter.registration_status")
        Promoter.RegistrationStatus registrationStatus,
        @Display(Display.Kind.DATETIME) Instant createdAt,
        @Display(Display.Kind.DATETIME) Instant approvedAt,
        String rejectionReason
) {}
