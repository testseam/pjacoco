package sample.emptyexec.app;

import java.util.Map;

/**
 * Application code of {@code EmptyExecChild} (the only instrumented package of that child, together
 * with {@link AppAuthFilter}). The two throwing methods differ only in the order of their first two
 * lines, which decides whether any probe has fired when the exception leaves the method.
 */
public final class Handlers {
    private Handlers() {}

    /**
     * Throws on its first line, like a controller that starts with
     * {@code ((Number) body.get("orderId")).longValue()}. JaCoCo has no probe before the first line of
     * a method, so nothing of this method is recorded: to the coverage data the call never happened.
     */
    public static long firstLineThrows(Map<String, Object> body) {
        long orderId = ((Number) body.get("orderId")).longValue();
        String userId = String.valueOf(body.get("userId"));
        return orderId + userId.length();
    }

    /**
     * Throws on its second line. The first line completed, so the probe JaCoCo puts in front of the
     * second line (a line with a method call) has fired and the class is recorded.
     */
    public static long laterLineThrows(Map<String, Object> body) {
        String userId = String.valueOf(body.get("userId"));
        long orderId = ((Number) body.get("orderId")).longValue();
        return orderId + userId.length();
    }

    public static String ok() {
        return "ok";
    }
}
