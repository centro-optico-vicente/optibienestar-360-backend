package com.fenixcore.optibienestar360.modules.advisorrequest.dto;

import com.fenixcore.optibienestar360.modules.auth.dto.LoginResponse;
import com.fenixcore.optibienestar360.modules.promoter.entity.Promoter;

import java.util.UUID;

/** Answer of the public form: the advisor is PENDING verification and its login already works. */
public record AdvisorRequestCreatedDto(
        UUID uuid,
        Promoter.RegistrationStatus registrationStatus,
        String email,
        /** Session of the login just created (same shape as {@code POST /v1/auth/login}). */
        LoginResponse session
) {}
