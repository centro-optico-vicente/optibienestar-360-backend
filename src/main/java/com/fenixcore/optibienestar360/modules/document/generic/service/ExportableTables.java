package com.fenixcore.optibienestar360.modules.document.generic.service;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * Closed list of the tables the generic document endpoints can export, each with the permissions
 * that allow it. A table that is not listed here cannot be exported: add it together with its
 * permission when a screen needs it.
 *
 * <p>The list mirrors {@code ReportPrintButton.vue} in the frontend.</p>
 */
public final class ExportableTables {

	private static final String ALL_REPORTS = "REPORT_REPORT_GENERATE";

	private record ExportableTable(String table, Set<String> permissions) {}

	/** Requested name without separators (table or singular) to its table. */
	private static final Map<String, ExportableTable> BY_NAME = new HashMap<>();

	static {
		register("allies", "ally", "ALLY_REPORT_GENERATE", ALL_REPORTS);
		register("ally_types", "ally_type", "ALLY_REPORT_GENERATE", ALL_REPORTS);
		register("members", "member", "MEMBER_REPORT_GENERATE", ALL_REPORTS);
		register("users", "user", "USER_REPORT_GENERATE", ALL_REPORTS);
		register("roles", "role", "USER_REPORT_GENERATE", ALL_REPORTS);
		register("plans", "plan", "PLAN_REPORT_GENERATE", ALL_REPORTS);
		register("memberships", "membership", "MEMBERSHIP_REPORT_GENERATE", ALL_REPORTS);
		register("payments", "payment", "PAYMENT_REPORT_GENERATE", ALL_REPORTS);
		register("promoters", "promoter", "PROMOTER_REPORT_GENERATE", ALL_REPORTS);
		register("promoter_types", "promoter_type", "PROMOTER_REPORT_GENERATE", ALL_REPORTS);
		register("commissions", "commission", "COMMISSION_REPORT_GENERATE", ALL_REPORTS);
		register("referrals", "referral", "REFERRAL_REPORT_GENERATE", ALL_REPORTS);
		// Campaigns need their own permission: the reports panel one is not enough.
		register("campaigns", "campaign", "CAMPAIGN_REPORT_GENERATE");

		// Catalogs and system screens without a report permission of their own.
		register("scheduled_jobs", "scheduled_job", ALL_REPORTS);
		register("promoter_ranks", "promoter_rank", ALL_REPORTS);
		register("countries", "country", ALL_REPORTS);
		register("states", "state", ALL_REPORTS);
		register("cities", "city", ALL_REPORTS);
		register("genders", "gender", ALL_REPORTS);
		register("document_types", "document_type", ALL_REPORTS);
		register("marital_statuses", "marital_status", ALL_REPORTS);
		register("occupations", "occupation", ALL_REPORTS);
		register("professions", "profession", ALL_REPORTS);
		register("licensing_bodies", "licensing_body", ALL_REPORTS);
		register("product_categories", "product_category", ALL_REPORTS);
		register("currencies", "currency", ALL_REPORTS);
		register("banks", "bank", ALL_REPORTS);
		register("payment_categories", "payment_category", ALL_REPORTS);
		register("payment_methods", "payment_method", ALL_REPORTS);
	}

	private ExportableTables() {
	}

	/**
	 * Resolves the requested table or entity name and checks that the current user may export it.
	 *
	 * @return the database table name, the only value that should reach the record resolver
	 * @throws NoSuchElementException if the table is not exportable
	 * @throws AccessDeniedException if the user lacks the permission for that table
	 */
	public static String requireExportable(String requestedName) {
		ExportableTable exportable = requestedName == null ? null : BY_NAME.get(normalize(requestedName));
		if (exportable == null) {
			throw new NoSuchElementException("report.error.table_not_exportable");
		}
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		boolean allowed = auth != null && auth.isAuthenticated() && auth.getAuthorities().stream()
			.anyMatch(authority -> exportable.permissions().contains(authority.getAuthority()));
		if (!allowed) {
			throw new AccessDeniedException("error.detail.access_denied");
		}
		return exportable.table();
	}

	/** Names of every exportable table. */
	public static List<String> tables() {
		return BY_NAME.values().stream().map(ExportableTable::table).distinct().sorted().toList();
	}

	private static void register(String table, String singular, String... permissions) {
		ExportableTable exportable = new ExportableTable(table, Set.of(permissions));
		BY_NAME.put(normalize(table), exportable);
		BY_NAME.put(normalize(singular), exportable);
	}

	private static String normalize(String name) {
		return name.trim().toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
	}

}
