package com.fenixcore.optibienestar360.modules.organization.dto;

import com.fenixcore.optibienestar360.core.display.Display;
import com.fenixcore.optibienestar360.core.display.DisplayRef;
import com.fenixcore.optibienestar360.modules.organization.entity.AlliesCounterMode;
import com.fenixcore.optibienestar360.modules.organization.entity.MembersCounterMode;

import java.util.UUID;

/**
 * Admin projection for {@code /v1/admin/organizations/me} (ADR 0015 §4,
 * plan "CRUD admin de Currency + ExchangeRate y país↔moneda oficial").
 * Single row today — no {@code active}/{@code status} exposed, same as
 * {@code CurrencyDto} does not surface it for other {@code BaseEntity}
 * catalogs where the lifecycle flag is not meaningful to an admin editing it.
 */
public record OrganizationDto(
        UUID uuid,
        String name,
        String legalName,
        String taxIdentifier,
        String logoKey,
        String whatsapp,
        String instagram,
        String facebook,
        @Display DisplayRef officialCurrency,
        @Display DisplayRef referenceCurrency,
        @Display(Display.Kind.BOOLEAN) boolean autoApproveCommissions,
        String registryState,
        String signingCity,
        String serviceArea,
        String address,
        String email,
        String phones,
        String signatoryName,
        String signatoryDocumentType,
        String signatoryDocumentNumber,
        String signatoryPosition,
        @Display(Display.Kind.BOOLEAN) boolean publicIdentityVisible,
        @Display(Display.Kind.ENUM) AlliesCounterMode alliesCounterMode,
        int alliesCounterMin,
        @Display(Display.Kind.ENUM) MembersCounterMode membersCounterMode,
        int membersCounterMin,
        /** Manual-subsidy mode (hub ADR 0041 §1): DISABLED | MONTHLY | INSCRIPTION | MONTHLY_AND_INSCRIPTION. */
        @Display(value = Display.Kind.ENUM, enumScope = "organization.subsidy_mode") String subsidyMode
) {}
