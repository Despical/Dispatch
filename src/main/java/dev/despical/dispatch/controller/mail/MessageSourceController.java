/*
 * Dispatch - A private webmail application.
 * Copyright (C) 2026 Berke Akçen
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package dev.despical.dispatch.controller.mail;

import dev.despical.dispatch.exception.ApiException;
import dev.despical.dispatch.security.DispatchPrincipal;
import dev.despical.dispatch.security.RateLimitService;
import dev.despical.dispatch.service.mail.MessageSourceService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * @author Despical
 * <p>
 * Created at 08.12.2026
 */
@RestController
@RequiredArgsConstructor
public class MessageSourceController {

    private final MessageSourceService sources;
    private final RateLimitService rateLimits;

    @GetMapping("/api/mail/messages/{id}/source")
    ResponseEntity<byte[]> source(
        @PathVariable Long id, @AuthenticationPrincipal DispatchPrincipal principal) {
        if (!rateLimits.allow("message-source:" + principal.adminId(), 30, 60)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Download rate limit reached.");
        }

        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_TYPE, "message/rfc822")
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"message-" + id + ".eml\"")
            .header("X-Content-Type-Options", "nosniff")
            .body(sources.source(principal.adminId(), id));
    }
}
