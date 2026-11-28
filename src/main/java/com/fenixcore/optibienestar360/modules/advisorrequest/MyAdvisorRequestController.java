package com.fenixcore.optibienestar360.modules.advisorrequest;

import com.fenixcore.optibienestar360.modules.advisorrequest.dto.MyAdvisorRequestDto;
import com.fenixcore.optibienestar360.modules.advisorrequest.service.AdvisorRequestService;
import com.fenixcore.optibienestar360.security.CustomUserDetails;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The self-registered advisor's own request ({@code GET /v1/me/advisor-request},
 * V266): its verification status, scoped to the JWT subject. Gated by
 * {@code ADVISOR_REGISTRATION_VIEW_OWN} (role {@code ASESOR_PENDIENTE}).
 */
@RestController
@RequestMapping("/v1/me/advisor-request")
@RequiredArgsConstructor
public class MyAdvisorRequestController {

    private final AdvisorRequestService service;

    @GetMapping
    @PreAuthorize("hasAuthority('ADVISOR_REGISTRATION_VIEW_OWN')")
    public ResponseEntity<MyAdvisorRequestDto> get(@AuthenticationPrincipal CustomUserDetails actor) {
        return ResponseEntity.ok(service.getMine(actor.getUuid()));
    }
}
