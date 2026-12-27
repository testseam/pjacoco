package spike;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Stand-in for a real Spring Security / JWT authentication filter on Boot 3 + Jakarta Servlet.
 *
 * <p>Ordered after {@code ServerHttpObservationFilter} ({@code HIGHEST_PRECEDENCE + 1}) so it
 * mirrors {@code FilterChainProxy} / {@code JwtAuthenticationFilter} ordering. Only guards
 * {@code /secured/**} so existing E2Es ({@code /sync}, {@code /async}, {@code /call-downstream},
 * {@code /sink}) remain untouched.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 10)
public class AuthHeaderFilter extends OncePerRequestFilter {

    /** Printed with a running count each time the code after {@code filterChain.doFilter} has run. */
    static final String POST_DONE_MARKER = "AUTH_FILTER_POST_DONE";
    private static final java.util.concurrent.atomic.AtomicInteger POST_RUNS =
            new java.util.concurrent.atomic.AtomicInteger();

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (path != null && path.startsWith("/secured/")) {
            if (!"valid-token".equals(request.getHeader("X-Auth"))) {
                int rejectedLen = markRejected(path);
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.getWriter().write("unauthorized:" + rejectedLen);
                return;
            }
            int pre = markPreFilter(path);
            filterChain.doFilter(request, response);
            int post = markPostFilter(path, pre);
            response.setHeader("X-Filter-Post", String.valueOf(post));
            // The controller's answer is already on the wire by now (the message converter commits the
            // response), so a client cannot tell from the response that this point was reached. The
            // E2E waits for this line before it stops the test or the JVM.
            System.out.println(POST_DONE_MARKER + " " + POST_RUNS.incrementAndGet());
            return;
        }
        filterChain.doFilter(request, response);
    }

    int markRejected(String path) {
        return path.length() + 401;
    }

    int markPreFilter(String path) {
        return path.length() + 100;
    }

    int markPostFilter(String path, int pre) {
        return pre + path.length() + 200;
    }
}
