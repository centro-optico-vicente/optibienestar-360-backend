package com.fenixcore.optibienestar360.modules.advisorrequest.dto;

import jakarta.validation.constraints.Size;

/** Rejection of an advisor request; {@code reason} is required (422) and shown to the applicant. */
public record AdvisorRequestRejectRequest(@Size(max = 1000) String reason) {}
