package com.fenixcore.optibienestar360.modules.advisorrequest.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * What the "Quiero ser asesor" form checks while it is being filled
 * ({@code POST /v1/public/advisor-requests/availability}); every field is
 * optional, so the email and the cédula can be checked independently.
 */
public record AdvisorRequestAvailabilityRequest(
        @Size(max = 255) String email,
        @Pattern(regexp = "^[VE]?$", message = "{validation.document_type.format}") String documentType,
        @Size(max = 20) @Pattern(regexp = "^[0-9]*$", message = "{validation.tax_document_number.digits}") String documentNumber
) {}
