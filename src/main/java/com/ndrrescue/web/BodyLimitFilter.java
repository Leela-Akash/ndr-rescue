package com.ndrrescue.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Stops huge request bodies before anything parses them, so they cannot exhaust the 200 MB heap.
 * It counts the bytes itself because a chunked request has no Content-Length.
 * A customer message may be long, so it gets more room and, beyond that, a polite 200.
 */
@Component
class BodyLimitFilter extends OncePerRequestFilter {

    static final int MAX_BYTES = 8 * 1024;
    static final int MAX_MESSAGE_BYTES = 256 * 1024;
    private static final int MAX_DRAIN_BYTES = 1024 * 1024;
    private static final String TOO_LONG =
            "{\"messages\":[{\"text\":\"That message is too long for me. Please send it in a few short lines.\"}]}";

    /**
     * Console forms are left to Tomcat (2 MB limit, password needed): reading the body here would leave the
     * form fields empty. The servlet path is decoded, so an encoded path cannot claim to be the console.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getServletPath().startsWith("/console");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean customerMessage = request.getRequestURI().endsWith("/messages");
        int limit = customerMessage ? MAX_MESSAGE_BYTES : MAX_BYTES;
        byte[] body = request.getInputStream().readNBytes(limit + 1);
        if (body.length > limit) {
            if (customerMessage) {
                request.getInputStream().readNBytes(MAX_DRAIN_BYTES); // take some of the rest, then answer
                response.setContentType("application/json");
                response.getOutputStream().write(TOO_LONG.getBytes(StandardCharsets.UTF_8));
            } else {
                response.setStatus(413);
            }
            return;
        }
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override
            public ServletInputStream getInputStream() {
                return stream(body);
            }
        }, response);
    }

    private static ServletInputStream stream(byte[] body) {
        ByteArrayInputStream bytes = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            @Override
            public int read() {
                return bytes.read();
            }

            @Override
            public int read(byte[] buffer, int offset, int length) {
                return bytes.read(buffer, offset, length);
            }

            @Override
            public boolean isFinished() {
                return bytes.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener listener) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
