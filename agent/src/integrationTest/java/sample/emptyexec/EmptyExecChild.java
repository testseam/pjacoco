package sample.emptyexec;

import io.pjacoco.agent.api.CoverageControl;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.EnumSet;
import java.util.HashMap;
import javax.servlet.DispatcherType;
import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.servlet.ServletHandler;
import sample.emptyexec.app.AppAuthFilter;
import sample.emptyexec.app.Handlers;

/**
 * Child JVM for {@code EmptyExecForkedE2E}: a servlet application under the real {@code -javaagent},
 * driven the way a black-box suite drives it (control endpoint + {@code baggage: test.id} header).
 * Only {@code sample.emptyexec.app.*} is instrumented; the servlets and {@link LibraryFilter} here
 * stand for framework code. One test per way a request can end without recording a probe:
 *
 * <ul>
 *   <li>{@code EmptyIT#firstLineThrows} — the handler throws on its first line (HTTP 500);</li>
 *   <li>{@code EmptyIT#laterLineThrows} — the handler throws on its second line (HTTP 500);</li>
 *   <li>{@code EmptyIT#rejectedByLibraryFilter} — a filter that is not application code answers 401;</li>
 *   <li>{@code EmptyIT#rejectedByAppFilter} — a filter that is application code answers 401;</li>
 *   <li>{@code EmptyIT#noRequest} — the test sends nothing;</li>
 *   <li>{@code EmptyIT#binaryStop} — sends nothing and stops with {@code format=binary&persist=true};</li>
 *   <li>{@code EmptyIT#inProcess} — the in-JVM API ({@code CoverageControl}) with no code run;</li>
 *   <li>{@code EmptyIT#inProcessFilter} — the in-JVM API around a unit test of a filter: the filter is
 *       called with a hand-made {@code FilterChain} and no servlet, then application code runs;</li>
 *   <li>{@code EmptyIT#ok} — an ordinary request (HTTP 200).</li>
 * </ul>
 *
 * {@code EmptyIT#bystander} stays started for the whole run, as another test of a parallel suite
 * would: with two tests active, a probe that fires outside any request is not counted against either.
 * With the argument {@code solo} there is no bystander, as in a serial suite: such a probe is then
 * counted in the {@code droppedProbes} of the one test that is running. With the argument
 * {@code header} the requests name their test in the {@code X-Test-Id} header (agent option
 * {@code testKeyHeader=X-Test-Id}) instead of {@code baggage}.
 */
public final class EmptyExecChild {
    private EmptyExecChild() {}

    /** Stands for a framework filter (Spring Security): not instrumented, answers 401 itself. */
    public static final class LibraryFilter implements Filter {
        @Override public void init(FilterConfig filterConfig) { }
        @Override public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            if (((HttpServletRequest) request).getHeader("X-Auth") == null) {
                ((HttpServletResponse) response).setStatus(401);
                return;
            }
            chain.doFilter(request, response);
        }
        @Override public void destroy() { }
    }

    public static final class FirstLineThrowServlet extends HttpServlet {
        @Override protected void doGet(HttpServletRequest req, HttpServletResponse resp) {
            Handlers.firstLineThrows(new HashMap<String, Object>());
        }
    }

    public static final class LaterLineThrowServlet extends HttpServlet {
        @Override protected void doGet(HttpServletRequest req, HttpServletResponse resp) {
            Handlers.laterLineThrows(new HashMap<String, Object>());
        }
    }

    public static final class OkServlet extends HttpServlet {
        @Override protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
            resp.getWriter().write(Handlers.ok());
        }
    }

    /** A hand-made chain as a unit test of a filter uses one (Spring's MockFilterChain is such a class). */
    public static final class StubChain implements FilterChain {
        @Override public void doFilter(ServletRequest request, ServletResponse response) { }
    }

    /** An HttpServletRequest whose only content is an {@code X-Auth} header. */
    private static HttpServletRequest stubRequest() {
        return (HttpServletRequest) java.lang.reflect.Proxy.newProxyInstance(
                EmptyExecChild.class.getClassLoader(), new Class<?>[] {HttpServletRequest.class},
                new java.lang.reflect.InvocationHandler() {
                    @Override public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) {
                        if ("getHeader".equals(method.getName()) && "X-Auth".equals(args[0])) return "t";
                        return defaultValue(method.getReturnType());
                    }
                });
    }

    private static HttpServletResponse stubResponse() {
        return (HttpServletResponse) java.lang.reflect.Proxy.newProxyInstance(
                EmptyExecChild.class.getClassLoader(), new Class<?>[] {HttpServletResponse.class},
                new java.lang.reflect.InvocationHandler() {
                    @Override public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) {
                        return defaultValue(method.getReturnType());
                    }
                });
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return Boolean.FALSE;
        if (type == int.class) return Integer.valueOf(0);
        if (type == long.class) return Long.valueOf(0L);
        return null;
    }

    private static String controlBase;
    private static String appBase;
    private static boolean testKeyHeader;

    public static void main(String[] args) throws Exception {
        controlBase = "http://127.0.0.1:" + System.getProperty("pjacoco.control-port");
        Server server = new Server(0);
        ServletHandler handler = new ServletHandler();
        handler.addServletWithMapping(FirstLineThrowServlet.class, "/first-line-throw");
        handler.addServletWithMapping(LaterLineThrowServlet.class, "/later-line-throw");
        handler.addServletWithMapping(OkServlet.class, "/ok");
        handler.addServletWithMapping(OkServlet.class, "/secured/ok");
        handler.addServletWithMapping(OkServlet.class, "/app-secured/ok");
        handler.addFilterWithMapping(LibraryFilter.class, "/secured/*", EnumSet.of(DispatcherType.REQUEST));
        handler.addFilterWithMapping(AppAuthFilter.class, "/app-secured/*", EnumSet.of(DispatcherType.REQUEST));
        server.setHandler(handler);
        server.start();
        try {
            appBase = "http://127.0.0.1:" + server.getURI().getPort();
            java.util.List<String> modes = java.util.Arrays.asList(args);
            boolean solo = modes.contains("solo");
            testKeyHeader = modes.contains("header");
            if (!solo) control("start", "EmptyIT#bystander", "");

            request("EmptyIT#firstLineThrows", "/first-line-throw");
            request("EmptyIT#laterLineThrows", "/later-line-throw");
            request("EmptyIT#rejectedByLibraryFilter", "/secured/ok");
            request("EmptyIT#rejectedByAppFilter", "/app-secured/ok");
            request("EmptyIT#ok", "/ok");

            control("start", "EmptyIT#noRequest", "");
            control("stop", "EmptyIT#noRequest", "&result=passed");

            control("start", "EmptyIT#binaryStop", "");
            int binary = control("stop", "EmptyIT#binaryStop", "&result=passed&format=binary&persist=true");
            System.out.println("STATUS EmptyIT#binaryStop " + binary);

            Thread inProcess = new Thread(new Runnable() {
                @Override public void run() {
                    CoverageControl.activate("EmptyIT#inProcess", null);
                    CoverageControl.deactivate("EmptyIT#inProcess", "passed");
                }
            });
            inProcess.start();
            inProcess.join();

            Thread filterUnitTest = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        CoverageControl.activate("EmptyIT#inProcessFilter", null);
                        new AppAuthFilter().doFilter(stubRequest(), stubResponse(), new StubChain());
                        Handlers.ok();              // the rest of the "test method", after the chain returned
                        CoverageControl.deactivate("EmptyIT#inProcessFilter", "passed");
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }
            });
            filterUnitTest.start();
            filterUnitTest.join();

            if (!solo) control("stop", "EmptyIT#bystander", "&result=passed");
        } finally {
            server.stop();
        }
        System.out.println("CHILD_DONE");
    }

    /** One test: start, one GET that names the test, stop. Prints {@code STATUS <testId> <http status>}. */
    private static void request(String testId, String path) throws Exception {
        control("start", testId, "");
        HttpURLConnection conn = (HttpURLConnection) new URL(appBase + path).openConnection();
        if (testKeyHeader) {
            conn.setRequestProperty("X-Test-Id", testId);
        } else {
            conn.setRequestProperty("baggage", "test.id=" + testId);
        }
        int status = conn.getResponseCode();
        drain(conn);
        System.out.println("STATUS " + testId + " " + status);
        control("stop", testId, "&result=passed");
    }

    private static int control(String op, String testId, String more) throws Exception {
        URL url = new URL(controlBase + "/__coverage__/test/" + op + "?testId="
                + URLEncoder.encode(testId, "UTF-8") + more);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        OutputStream os = conn.getOutputStream();
        os.close();
        int status = conn.getResponseCode();
        drain(conn);
        if (status != 200 && status != 204) {
            throw new IllegalStateException(op + " " + testId + " answered " + status);
        }
        return status;
    }

    private static void drain(HttpURLConnection conn) {
        try {
            InputStream in = conn.getResponseCode() >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) return;
            byte[] buf = new byte[1024];
            while (in.read(buf) > 0) { /* discard */ }
            in.close();
        } catch (IOException ignored) {
            // a body that cannot be read does not matter to the test
        }
    }
}
