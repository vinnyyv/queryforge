package io.github.vinnyyv.queryforge.web.demo;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Demo mode only: gives each browser an anonymous visitor id (HttpOnly cookie) so that Query History shows a
 * visitor only their own questions. Without it, a public URL would show everyone's questions to everyone.
 * Not authentication: it only scopes what is listed, and the trace ids it guards are not secrets worth more.
 */
@Component
@ConditionalOnProperty(name = "demo.enabled", havingValue = "true")
public class VisitorFilter extends OncePerRequestFilter {

    public static final String COOKIE = "qf_visitor";
    private static final Pattern UUID_FORMAT =
            Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = readCookie(request);
        if (id == null) {
            id = UUID.randomUUID().toString();
            response.addHeader("Set-Cookie", ResponseCookie.from(COOKIE, id)
                    .httpOnly(true).secure(request.isSecure()).sameSite("Lax").path("/")
                    .maxAge(Duration.ofDays(365)).build().toString());
        }
        request.setAttribute(Visitors.ATTRIBUTE, id);
        chain.doFilter(request, response);
    }

    private static String readCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (COOKIE.equals(c.getName()) && c.getValue() != null && UUID_FORMAT.matcher(c.getValue()).matches()) {
                return c.getValue();
            }
        }
        return null;
    }
}
