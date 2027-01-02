package com.fenixcore.optibienestar360.modules.advisorrequest.dto;

import com.fenixcore.optibienestar360.core.display.Display;
import com.fenixcore.optibienestar360.modules.promoter.entity.Promoter;

import java.time.Instant;
import java.util.UUID;

/** Row of the advisor-request inbox ({@code GET /v1/admin/advisor-requests}). */
public record AdvisorRequestListItemDto(
        UUID uuid,
        String displayName,
        String documentType,
        String documentNumber,
        String email,
        String phone,
        String assignedZone,
        @Display(value = Display.Kind.ENUM, enumScope = "promoter.registration_status")
        Promoter.RegistrationStatus registrationStatus,
        String registrationNote,
        @Display(Display.Kind.DATETIME) Instant createdAt
) {}
