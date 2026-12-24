package com.ndrrescue.console;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Two logins for the console, using the browser's own password prompt. "ops" (CONSOLE_PASSWORD) sees
 * everything. "demo" has a published password, so it sees masked text and can act only on web demo chats.
 * A login whose password is blank is switched off.
 */
@Component
class ConsoleAuth extends OncePerRequestFilter {

    private final byte[] expected;

    private final byte[] demo;

    ConsoleAuth(@Value("${app.console.password}") String password,
                @Value("${app.console.demo-password}") String demoPassword) {
        this.expected = header("ops", password);
        this.demo = header("demo", demoPassword);
    }

    private static byte[] header(String user, String password) {
        return password.isBlank() ? null
                : ("Basic " + Base64.getEncoder().encodeToString((user + ":" + password)
                        .getBytes(StandardCharsets.UTF_8))).getBytes(StandardCharsets.UTF_8);
    }

    private static boolean matches(byte[] wanted, String given) {
        return wanted != null && given != null && MessageDigest.isEqual(wanted, given.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // The servlet path is decoded, so "/%63onsole" cannot slip past.
        return !request.getServletPath().startsWith("/console");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String given = request.getHeader("Authorization");
        boolean isDemo = matches(demo, given);
        if (!isDemo && !matches(expected, given)) {
            response.setHeader("WWW-Authenticate", "Basic realm=\"NDR Rescue ops\", charset=\"UTF-8\"");
            response.setStatus(401);
            return;
        }
        // The browser sends the password by itself, so a form on another site must not be able to post here.
        if (request.getMethod().equals("POST") && "cross-site".equals(request.getHeader("Sec-Fetch-Site"))) {
            response.setStatus(403);
            return;
        }
        request.setAttribute("demo", isDemo);
        response.setHeader("Cache-Control", "no-store");
        chain.doFilter(request, response);
    }
}
