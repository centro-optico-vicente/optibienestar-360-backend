package com.fenixcore.optibienestar360.modules.advisorrequest.dto;

import com.fenixcore.optibienestar360.core.validation.VenezuelanDocumentNumber;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.UUID;

/**
 * Public "Quiero ser asesor" form ({@code POST /v1/public/advisor-requests},
 * V266). Identity, mobile and email are required; {@code password} is optional
 * (without one the person signs in with an access link). The executive-profile
 * fields are optional and land on the advisor's dossier. {@code homepage} is a
 * honeypot the form renders hidden: humans leave it empty.
 */
public record AdvisorRequestCreateRequest(
        @NotBlank @Size(max = 50) @Pattern(regexp = PERSON_NAME, message = "{validation.person_name.letters}") String firstName,
        @NotBlank @Size(max = 50) @Pattern(regexp = PERSON_NAME, message = "{validation.person_name.letters}") String lastName,
        @NotBlank @Pattern(regexp = "^[VE]$", message = "{validation.document_type.format}") String documentType,
        @NotBlank @Size(max = 20) @VenezuelanDocumentNumber String documentNumber,
        @NotBlank @Size(max = 15) @Pattern(regexp = "^\\d{10,15}$", message = "{validation.mobile.digits}") String mobile,
        @NotBlank @Email @Size(max = 255) String email,
        @Size(min = 8, max = 128) String password,
        UUID cityUuid,

        // Executive profile (optional)
        @Size(max = 120) String assignedZone,
        @Pattern(regexp = "^(PRIMARY|SECONDARY|TECHNICAL|UNIVERSITY|POSTGRADUATE)$",
                 message = "{validation.education_level.allowed}")
        String educationLevel,
        @Size(max = 120) String profession,
        @PositiveOrZero @Max(80) Short yearsOfExperience,
        @Size(max = 150) String lastCompany,
        @Size(max = 100) String lastPosition,
        @Size(max = 120) String vehicle,

        @Size(max = 1000) String note,
        Boolean acceptedPortalTerms,
        @Size(max = 200) String homepage
) {

    /** Letters only (any alphabet, accents, ñ), words joined by a single space, apostrophe or hyphen. */
    public static final String PERSON_NAME = "^\\p{L}+([ '\\-]\\p{L}+)*$";
}
