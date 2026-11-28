package com.fenixcore.optibienestar360.core.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-IP throttle for the anonymous write endpoints — the public
 * self-affiliation form ({@code POST /v1/public/affiliation-requests}), which
 * creates rows and, with a proof attached, uploads a file to storage without
 * any login, and the ally request form ({@code POST /v1/public/ally-requests},
 * hub ADR 0036), which creates an ally and a login. Both share one hourly
 * budget per IP. Sliding one-hour window kept in memory: per replica, reset on
 * restart, which is enough to stop a script from flooding the review queue
 * and the bucket. The access-link request ({@code POST /v1/auth/magic-link},
 * hub ADR 0037 §4) is throttled the same way but with its own window and
 * budget, so retrying a login link never eats into the submission budget. The landing's contact
 * form ({@code POST /v1/public/contact-messages}), which emails the staff inbox, also has its own
 * window and budget, so a spam script cannot flood the inbox and a visitor who writes to us keeps
 * the submission budget for the affiliation form. The client IP is the container-resolved one
 * ({@code server.forward-headers-strategy=NATIVE}), as in
 * {@link ClientRequestMetadata}.
 */
@Slf4j
@Component
public class PublicSubmissionRateLimitFilter extends OncePerRequestFilter {

    private static final String AFFILIATION_PATH = "/v1/public/affiliation-requests";
    private static final String ALLY_REQUEST_PATH = "/v1/public/ally-requests";
    private static final String ADVISOR_REQUEST_PATH = "/v1/public/advisor-requests";
    /** Live email / cédula check of the advisor form: called on blur, so it has a larger budget of its own. */
    private static final String ADVISOR_AVAILABILITY_PATH = "/v1/public/advisor-requests/availability";
    private static final String MAGIC_LINK_PATH = "/v1/auth/magic-link";
    private static final String CONTACT_PATH = "/v1/public/contact-messages";
    private static final long WINDOW_MILLIS = Duration.ofHours(1).toMillis();
    /** Ceiling for the JSON variant of the form (multipart has its own servlet limits). */
    private static final long MAX_JSON_BYTES = 64 * 1024;
    /** Above this many tracked IPs, stale windows are swept before adding more. */
    private static final int SWEEP_THRESHOLD = 10_000;

    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> magicLinkHits = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> contactHits = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> availabilityHits = new ConcurrentHashMap<>();
    private final MessageSource messageSource;
    private final int maxPerHour;

    @Value("${app.public-rate-limit.availability-checks-per-hour:60}")
    private int availabilityChecksPerHour = 60;

    @Value("${app.public-rate-limit.magic-links-per-hour:10}")
    private int magicLinksPerHour = 10;

    /** Fallback when the contact budget is unset, zero or negative. */
    static final int DEFAULT_CONTACT_MESSAGES_PER_HOUR = 10;

    @Value("${app.public-rate-limit.contact-messages-per-hour:" + DEFAULT_CONTACT_MESSAGES_PER_HOUR + "}")
    private int contactMessagesPerHour = DEFAULT_CONTACT_MESSAGES_PER_HOUR;

    public PublicSubmissionRateLimitFilter(MessageSource messageSource,
                                           @Value("${app.public-rate-limit.affiliation-requests-per-hour:10}") int maxPerHour) {
        this.messageSource = messageSource;
        this.maxPerHour = maxPerHour;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return !("POST".equalsIgnoreCase(request.getMethod())
                && (AFFILIATION_PATH.equals(uri) || ALLY_REQUEST_PATH.equals(uri) || ADVISOR_REQUEST_PATH.equals(uri)
                        || ADVISOR_AVAILABILITY_PATH.equals(uri)
                        || MAGIC_LINK_PATH.equals(uri) || CONTACT_PATH.equals(uri)));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // The JSON form is a few hundred bytes; multipart bodies are already capped
        // by spring.servlet.multipart.*. Without this, an anonymous client could make
        // the server parse megabytes of JSON on every request.
        String contentType = request.getContentType();
        boolean json = contentType != null && contentType.toLowerCase().startsWith(MediaType.APPLICATION_JSON_VALUE);
        if (json && request.getContentLengthLong() > MAX_JSON_BYTES) {
            response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
            return;
        }
        String ip = ClientRequestMetadata.from(request).ipAddress();
        String uri = request.getRequestURI();
        long now = System.currentTimeMillis();
        boolean allowed = ip == null || switch (uri) {
            case MAGIC_LINK_PATH -> tryAcquire(magicLinkHits, ip, now, magicLinksPerHour);
            case CONTACT_PATH -> tryAcquire(contactHits, ip, now, contactBudget());
            case ADVISOR_AVAILABILITY_PATH -> tryAcquire(availabilityHits, ip, now,
                    availabilityChecksPerHour > 0 ? availabilityChecksPerHour : 60);
            default -> tryAcquire(ip, now);
        };
        if (!allowed) {
            log.warn("Public submissions throttled for {} ({})", ip, request.getRequestURI());
            reject(response);
            return;
        }
        chain.doFilter(request, response);
    }

    /** Records the hit if the IP is under its hourly budget; false when over it. */
    /** A zero or negative configured budget means "use the default", never "block everything". */
    int contactBudget() {
        return contactMessagesPerHour > 0 ? contactMessagesPerHour : DEFAULT_CONTACT_MESSAGES_PER_HOUR;
    }

    boolean tryAcquire(String ip, long now) {
        return tryAcquire(hits, ip, now, maxPerHour);
    }

    boolean tryAcquire(Map<String, Deque<Long>> hits, String ip, long now, int maxPerHour) {
        if (hits.size() > SWEEP_THRESHOLD) {
            hits.entrySet().removeIf(e -> {
                synchronized (e.getValue()) {
                    Long last = e.getValue().peekLast();
                    return last == null || now - last >= WINDOW_MILLIS;
                }
            });
        }
        Deque<Long> window = hits.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && now - window.peekFirst() >= WINDOW_MILLIS) {
                window.pollFirst();
            }
            if (window.size() >= maxPerHour) {
                return false;
            }
            window.addLast(now);
            return true;
        }
    }

    private void reject(HttpServletResponse response) throws IOException {
        String detail = messageSource.getMessage("public.rate_limit.exceeded", null,
                "Too many requests", LocaleContextHolder.getLocale());
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", String.valueOf(Duration.ofHours(1).toSeconds()));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"title\":\"Too Many Requests\",\"status\":429,\"detail\":\""
                + detail.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}");
    }
}
