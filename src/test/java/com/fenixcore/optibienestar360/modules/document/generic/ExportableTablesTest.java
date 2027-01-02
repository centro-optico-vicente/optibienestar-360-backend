package com.fenixcore.optibienestar360.modules.document.generic;

import com.fenixcore.optibienestar360.core.audit.ReportAuditService;
import com.fenixcore.optibienestar360.modules.document.generic.controller.GenericDocumentController;
import com.fenixcore.optibienestar360.modules.document.generic.service.ExportableTables;
import com.fenixcore.optibienestar360.modules.document.generic.service.GenericRecordReportService;
import com.fenixcore.optibienestar360.modules.document.generic.service.GenericRecordResolverService;
import com.fenixcore.optibienestar360.modules.document.jasper.JasperReportService;
import com.fenixcore.optibienestar360.modules.membership.repository.PlanRepository;
import com.fenixcore.optibienestar360.modules.promoter.repository.PromoterRepository;
import com.fenixcore.optibienestar360.modules.system.service.SystemConfigService;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import javax.sql.DataSource;
import java.util.HashSet;
import java.util.NoSuchElementException;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExportableTablesTest {

	private static final String[] EVERY_REPORT_PERMISSION = {
		"REPORT_REPORT_GENERATE", "USER_REPORT_GENERATE", "MEMBER_REPORT_GENERATE", "ALLY_REPORT_GENERATE",
		"PLAN_REPORT_GENERATE", "MEMBERSHIP_REPORT_GENERATE", "PAYMENT_REPORT_GENERATE",
		"COLLECTION_REPORT_GENERATE", "PROMOTER_REPORT_GENERATE", "COMMISSION_REPORT_GENERATE",
		"REFERRAL_REPORT_GENERATE", "CAMPAIGN_REPORT_GENERATE"
	};

	@AfterEach
	void tearDown() {
		SecurityContextHolder.clearContext();
	}

	@ParameterizedTest
	@CsvSource({
		"allies, ALLY_REPORT_GENERATE, allies",
		"ally-types, ALLY_REPORT_GENERATE, ally_types",
		"Member, MEMBER_REPORT_GENERATE, members",
		"users, USER_REPORT_GENERATE, users",
		"roles, USER_REPORT_GENERATE, roles",
		"plans, PLAN_REPORT_GENERATE, plans",
		"memberships, MEMBERSHIP_REPORT_GENERATE, memberships",
		"payments, PAYMENT_REPORT_GENERATE, payments",
		"promoters, PROMOTER_REPORT_GENERATE, promoters",
		"promoter_types, PROMOTER_REPORT_GENERATE, promoter_types",
		"commissions, COMMISSION_REPORT_GENERATE, commissions",
		"referrals, REFERRAL_REPORT_GENERATE, referrals",
		"campaigns, CAMPAIGN_REPORT_GENERATE, campaigns",
		"scheduled_jobs, REPORT_REPORT_GENERATE, scheduled_jobs",
		"marital_statuses, REPORT_REPORT_GENERATE, marital_statuses"
	})
	void eachTableIsExportableWithItsOwnPermission(String requested, String permission, String table) {
		signInWith(permission);

		assertEquals(table, ExportableTables.requireExportable(requested));
	}

	@ParameterizedTest
	@ValueSource(strings = {"members", "users", "payments", "commissions", "countries", "scheduled_jobs"})
	void thePermissionOfAnotherTableIsNotEnough(String table) {
		signInWith("CAMPAIGN_REPORT_GENERATE", "COLLECTION_REPORT_GENERATE");

		assertThrows(AccessDeniedException.class, () -> ExportableTables.requireExportable(table));
	}

	@Test
	void theReportsPanelPermissionDoesNotCoverCampaigns() {
		signInWith("REPORT_REPORT_GENERATE");

		assertEquals("members", ExportableTables.requireExportable("members"));
		assertThrows(AccessDeniedException.class, () -> ExportableTables.requireExportable("campaigns"));
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"medical_records", "MedicalRecord", "medical-records", "payer_bank_accounts", "login_audit_log",
		"user_password_history", "system_configs", "member_documents", "unknown", ""
	})
	void unlistedTablesAreNeverExportable(String table) {
		signInWith(EVERY_REPORT_PERMISSION);

		assertThrows(NoSuchElementException.class, () -> ExportableTables.requireExportable(table));
	}

	@Test
	void anonymousCallersAreRejected() {
		assertThrows(AccessDeniedException.class, () -> ExportableTables.requireExportable("members"));
	}

	@Test
	void everyListedTableBelongsToAnEntity() {
		var scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
		Set<String> entityTables = new HashSet<>();
		scanner.findCandidateComponents("com.fenixcore.optibienestar360").forEach(candidate -> {
			try {
				Table table = Class.forName(candidate.getBeanClassName()).getAnnotation(Table.class);
				if (table != null) {
					entityTables.add(table.name());
				}
			} catch (ClassNotFoundException e) {
				throw new IllegalStateException(e);
			}
		});

		for (String table : ExportableTables.tables()) {
			assertTrue(entityTables.contains(table), table);
		}
	}

	@Test
	void theEndpointsRejectBeforeReadingAnyRecord() {
		GenericRecordResolverService resolver = mock(GenericRecordResolverService.class);
		GenericDocumentController controller = new GenericDocumentController(
			mock(GenericRecordReportService.class), resolver, mock(MessageSource.class),
			mock(ReportAuditService.class), mock(JasperReportService.class), mock(DataSource.class),
			mock(PromoterRepository.class), mock(PlanRepository.class), mock(SystemConfigService.class));
		signInWith("COLLECTION_REPORT_GENERATE");

		assertThrows(AccessDeniedException.class, () ->
			controller.generateTableDocument("members", "XLSX", null, null, 500, null, false, null));
		assertThrows(AccessDeniedException.class, () ->
			controller.generateDocumentByRecord("members", "1", "PDF", null, null, null));
		assertThrows(NoSuchElementException.class, () ->
			controller.generateTableDocument("medical_records", "XLSX", null, null, 500, null, false, null));
		assertThrows(NoSuchElementException.class, () ->
			controller.generateDocumentByRecord("medical_records", "1", "PDF", null, null, null));
		verifyNoInteractions(resolver);
	}

	private static void signInWith(String... permissions) {
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
			"user", "pass", AuthorityUtils.createAuthorityList(permissions)));
	}

}
