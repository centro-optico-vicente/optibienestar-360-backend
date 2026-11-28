package com.fenixcore.optibienestar360.modules.advisorrequest;

import com.fenixcore.optibienestar360.core.util.AppliedSortPage;
import com.fenixcore.optibienestar360.core.util.SortOrder;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestDetailDto;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestListItemDto;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestRejectRequest;
import com.fenixcore.optibienestar360.modules.advisorrequest.service.AdvisorRequestService;
import com.fenixcore.optibienestar360.security.CustomUserDetails;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Operator verification of the self-registered advisors (V266). One granular
 * permission per action: {@code ADVISOR_REGISTRATION_VIEW_ALL} (list, count,
 * detail), {@code _APPROVE} (verify: real referral code, QR and commissions
 * from then on) and {@code _REJECT} (reject and reopen). Granted to SYSTEM,
 * ADMINISTRADOR and OPERADOR.
 */
@RestController
@RequestMapping("/v1/admin/advisor-requests")
@RequiredArgsConstructor
public class AdminAdvisorRequestController {

    private final AdvisorRequestService service;

    /** {@code ?status=PENDING|APPROVED|REJECTED}, {@code ?q=}; newest first by default. */
    @GetMapping
    @PreAuthorize("hasAuthority('ADVISOR_REGISTRATION_VIEW_ALL')")
    public ResponseEntity<AppliedSortPage<AdvisorRequestListItemDto>> list(
            @PageableDefault(size = 20) Pageable pageable,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q) {
        Page<AdvisorRequestListItemDto> page = service.list(pageable, status, q);
        List<SortOrder> sort = page.getSort().stream()
                .map(o -> new SortOrder(o.getProperty(), o.getDirection().name()))
                .toList();
        return ResponseEntity.ok(new AppliedSortPage<>(page, sort));
    }

    /** Badge of the menu entry: {@code {"count": n}}. */
    @GetMapping("/count")
    @PreAuthorize("hasAuthority('ADVISOR_REGISTRATION_VIEW_ALL')")
    public ResponseEntity<Map<String, Long>> count(@RequestParam(required = false) String status) {
        return ResponseEntity.ok(Map.of("count", service.count(status)));
    }

    @GetMapping("/{uuid}")
    @PreAuthorize("hasAuthority('ADVISOR_REGISTRATION_VIEW_ALL')")
    public ResponseEntity<AdvisorRequestDetailDto> get(@PathVariable UUID uuid) {
        return ResponseEntity.ok(service.get(uuid));
    }

    @PostMapping("/{uuid}/approve")
    @PreAuthorize("hasAuthority('ADVISOR_REGISTRATION_APPROVE')")
    public ResponseEntity<AdvisorRequestDetailDto> approve(@PathVariable UUID uuid,
                                                           @AuthenticationPrincipal CustomUserDetails actor) {
        return ResponseEntity.ok(service.approve(uuid, actor.getUuid()));
    }

    @PostMapping("/{uuid}/reject")
    @PreAuthorize("hasAuthority('ADVISOR_REGISTRATION_REJECT')")
    public ResponseEntity<AdvisorRequestDetailDto> reject(@PathVariable UUID uuid,
                                                          @Valid @RequestBody AdvisorRequestRejectRequest request,
                                                          @AuthenticationPrincipal CustomUserDetails actor) {
        return ResponseEntity.ok(service.reject(uuid, request.reason(), actor.getUuid()));
    }

    @PostMapping("/{uuid}/reopen")
    @PreAuthorize("hasAuthority('ADVISOR_REGISTRATION_REJECT')")
    public ResponseEntity<AdvisorRequestDetailDto> reopen(@PathVariable UUID uuid,
                                                          @AuthenticationPrincipal CustomUserDetails actor) {
        return ResponseEntity.ok(service.reopen(uuid, actor.getUuid()));
    }
}
