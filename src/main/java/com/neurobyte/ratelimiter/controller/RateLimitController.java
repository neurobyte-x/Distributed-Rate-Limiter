package com.neurobyte.ratelimiter.controller;

import java.time.Clock;
import java.time.Instant;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

import com.neurobyte.ratelimiter.dto.request.RateLimitCheckRequest;
import com.neurobyte.ratelimiter.dto.response.RateLimitCheckResponse;
import com.neurobyte.ratelimiter.model.RateLimitCheckResult;
import com.neurobyte.ratelimiter.service.RateLimitService;
import com.neurobyte.ratelimiter.util.ClientIpResolver;
import com.neurobyte.ratelimiter.util.DtoMapper;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/rate-limit")
@Validated
public class RateLimitController {

    private final RateLimitService rateLimitService;
    private final ClientIpResolver clientIpResolver;
    private final Clock clock;

    public RateLimitController(RateLimitService rateLimitService, ClientIpResolver clientIpResolver, Clock clock) {
        this.rateLimitService = rateLimitService;
        this.clientIpResolver = clientIpResolver;
        this.clock = clock;
    }

    @PostMapping("/check")
    public ResponseEntity<RateLimitCheckResponse> checkRateLimit(@Valid @RequestBody RateLimitCheckRequest request,
            Authentication authentication, HttpServletRequest servletRequest) {
        String userId = authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken ? null : authentication.getName();
        if (userId != null && userId.isBlank()) userId = null;
        RateLimitCheckResult result = rateLimitService.check(DtoMapper.toContext(
                request, userId, clientIpResolver.resolve(servletRequest), Instant.now(clock)));
        HttpStatus status = result.isAllowed() ? HttpStatus.OK : HttpStatus.TOO_MANY_REQUESTS;
        return ResponseEntity.status(status).body(DtoMapper.toCheckResponse(result));
    }
}
