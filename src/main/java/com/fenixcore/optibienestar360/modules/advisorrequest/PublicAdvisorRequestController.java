package com.fenixcore.optibienestar360.modules.advisorrequest;

import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestAvailabilityDto;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestAvailabilityRequest;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestCreateRequest;
import com.fenixcore.optibienestar360.modules.advisorrequest.dto.AdvisorRequestCreatedDto;
import com.fenixcore.optibienestar360.modules.advisorrequest.service.AdvisorRequestService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public "Quiero ser asesor" form ({@code POST /v1/public/advisor-requests},
 * V266): creates the advisor PENDING verification and its login (role
 * {@code ASESOR_PENDIENTE}). No QR and no commissions until an operator
 * verifies it ({@code /v1/admin/advisor-requests}). Under
 * {@code /v1/public/**}, already {@code permitAll()}; throttled per IP by
 * {@code PublicSubmissionRateLimitFilter}.
 */
@RestController
@RequestMapping("/v1/public")
@RequiredArgsConstructor
public class PublicAdvisorRequestController {

    private final AdvisorRequestService service;

    @PostMapping("/advisor-requests")
    @ResponseStatus(HttpStatus.CREATED)
    public AdvisorRequestCreatedDto create(@Valid @RequestBody AdvisorRequestCreateRequest request,
                                           HttpServletRequest httpRequest) {
        return service.create(request, httpRequest);
    }

    /**
     * Live check while the form is filled: {@code {emailTaken, documentTaken}}. Throttled per IP with its
     * own budget by {@code PublicSubmissionRateLimitFilter}.
     */
    @PostMapping("/advisor-requests/availability")
    public AdvisorRequestAvailabilityDto availability(@Valid @RequestBody AdvisorRequestAvailabilityRequest request) {
        return service.availability(request);
    }
}
