package io.pjacoco.agent.output;

import io.pjacoco.agent.mapping.TestIdNormalizer;
import io.pjacoco.agent.schedule.ScheduledRunRecorder;
import io.pjacoco.agent.store.TestKeys;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jacoco.core.data.ExecutionData;
import org.jacoco.core.data.ExecutionDataWriter;
import org.jacoco.core.data.SessionInfo;
import org.jacoco.core.data.SessionInfoStore;
import org.jacoco.core.tools.ExecFileLoader;

/**
 * Report-time attribution of scheduled runs (BSA-REQ-030): for each test window, the shape execs of
 * the scheduled-run intervals that overlap it are OR-merged into that test's exec.
 *
 * <p>Input per service is what the agent's {@code ScheduledRunRecorder} wrote under
 * {@code <serviceDir>/_scheduled/}: the index segments ({@code runs-*.tsv}, one
 * {@code start<TAB>end<TAB>exec} line per interval) and the shape execs. Test windows come from the
 * test runner as {@code start<TAB>end<TAB>testId} lines. This is the path for runs where the agent
 * does not see test boundaries (tracer mode, several services); with the control plane the agent
 * merges at test stop and this step is not needed.
 *
 * <p>Both the testId and the exec name in an index line become file names, so both must be plain
 * file names ({@link TestKeys#isSafeExternalKey}); anything else is skipped and counted (BSA-REQ-031).
 */
public final class ScheduledWindowMerger {

    /** A test's time window, in epoch milliseconds. */
    public static final class Window {
        final String testId;
        final long start;
        final long end;

        public Window(String testId, long start, long end) {
            this.testId = testId;
            this.start = start;
            this.end = end;
        }

        public String testId() { return testId; }
    }

    /** What happened, for the caller's log line and for tests. */
    public static final class Result {
        /** Test execs written (created or extended) with scheduled coverage. */
        public int testsMerged;
        /** Window or index lines that could not be parsed. */
        public int malformedLines;
        /** testIds or exec names that are not plain file names. */
        public int unsafeNames;
        /** Shape execs named by the index that are missing or unreadable. */
        public int unreadableExecs;
        /** Index segments that could not be read: the runs they list are missing from the result. */
        public int unreadableIndexes;
        /** Test execs that could not be written. */
        public int writeFailures;
        /** Windows that reach behind what an index still covers ({@code #dropped-before}). */
        public int truncatedWindows;
    }

    private static final class Span {
        final long start;
        final long end;
        final String stem;

        Span(long start, long end, String stem) {
            this.start = start;
            this.end = end;
            this.stem = stem;
        }
    }

    /**
     * Reads test windows from a file, or from every {@code *.tsv} of a directory (the testkit writes
     * one file per test JVM). Blank lines and lines starting with {@code #} are ignored.
     *
     * @throws IOException if {@code fileOrDir} does not exist or cannot be read
     */
    public static List<Window> readWindows(Path fileOrDir, Result result) throws IOException {
        List<Path> files = new ArrayList<Path>();
        if (Files.isDirectory(fileOrDir)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(fileOrDir, "*.tsv")) {
                for (Path p : ds) {
                    if (Files.isRegularFile(p)) files.add(p);
                }
            }
        } else if (Files.isRegularFile(fileOrDir)) {
            files.add(fileOrDir);
        } else {
            throw new IOException("no such test-windows file or directory: " + fileOrDir);
        }
        List<Window> windows = new ArrayList<Window>();
        for (Path file : files) {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.trim().isEmpty() || line.startsWith("#")) continue;
                String[] parts = line.split("\t", 3);
                long start = parts.length == 3 ? parseMillis(parts[0]) : -1L;
                long end = parts.length == 3 ? parseMillis(parts[1]) : -1L;
                String testId = parts.length == 3 ? TestIdNormalizer.normalize(parts[2]) : null;
                if (start < 0L || end < start || testId == null) {
                    result.malformedLines++;
                    continue;
                }
                if (!TestKeys.isSafeExternalKey(testId)) {
                    result.unsafeNames++;
                    continue;
                }
                windows.add(new Window(testId, start, end));
            }
        }
        return windows;
    }

    /**
     * Merges, for each window, the scheduled-run shapes of {@code serviceDir} that overlap it into
     * {@code reportServiceDir/<testId>.exec} (created if absent). A window overlaps an interval when
     * the interval starts at or before the window's end and ends at or after its start, both widened
     * by {@code slackMillis} (clock difference between the test runner and the service).
     * No-op when the service has no {@code _scheduled/} directory.
     */
    public void merge(Path serviceDir, List<Window> windows, long slackMillis, Path reportServiceDir,
                      Result result) throws IOException {
        Path scheduled = serviceDir.resolve(ScheduledRunRecorder.DIR);
        if (!Files.isDirectory(scheduled) || windows.isEmpty()) return;

        List<Span> spans = new ArrayList<Span>();
        long droppedBefore = 0L;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(scheduled,
                ScheduledRunRecorder.INDEX_PREFIX + "*" + ScheduledRunRecorder.INDEX_SUFFIX)) {
            for (Path index : ds) {
                if (!Files.isRegularFile(index)) continue;
                List<String> lines;
                try {
                    lines = Files.readAllLines(index, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    // One segment (deleted by a running service in the meantime, damaged, no permission)
                    // must not cost the service its other segments. Counted, so the caller can tell.
                    System.err.println("[pjacoco][WARN] skipping unreadable index " + index + ": " + e);
                    result.unreadableIndexes++;
                    continue;
                }
                for (String line : lines) {
                    if (line.isEmpty()) continue;
                    String[] parts = line.split("\t", 3);
                    if (line.startsWith("#")) {
                        if (parts.length >= 2 && ScheduledRunRecorder.DROPPED_BEFORE.equals(parts[0])) {
                            droppedBefore = Math.max(droppedBefore, parseMillis(parts[1]));
                        }
                        continue;
                    }
                    long start = parts.length == 3 ? parseMillis(parts[0]) : -1L;
                    long end = parts.length == 3 ? parseMillis(parts[1]) : -1L;
                    if (start < 0L || end < start) {
                        result.malformedLines++;
                        continue;
                    }
                    if (!TestKeys.isSafeExternalKey(parts[2])) {
                        result.unsafeNames++;
                        continue;
                    }
                    spans.add(new Span(start, end, parts[2]));
                }
            }
        }

        // Sorted by start, with the largest end seen so far at each position. For a window only the
        // spans that start at or before its end can overlap (binary search), and walking back from
        // there can stop as soon as nothing earlier ends late enough. An index holds up to a million
        // rows, so every window must not look at every row.
        Collections.sort(spans, new Comparator<Span>() {
            public int compare(Span a, Span b) {
                return a.start < b.start ? -1 : (a.start > b.start ? 1 : 0);
            }
        });
        long[] maxEndUpTo = new long[spans.size()];
        long maxEnd = Long.MIN_VALUE;
        for (int i = 0; i < maxEndUpTo.length; i++) {
            maxEnd = Math.max(maxEnd, spans.get(i).end);
            maxEndUpTo[i] = maxEnd;
        }

        // testId -> exec names of the shapes that ran in any of its windows
        Map<String, Set<String>> byTest = new LinkedHashMap<String, Set<String>>();
        Map<String, SessionSpan> spanOfTest = new LinkedHashMap<String, SessionSpan>();
        for (Window window : windows) {
            SessionSpan sessionSpan = spanOfTest.get(window.testId);
            if (sessionSpan == null) {
                sessionSpan = new SessionSpan();
                spanOfTest.put(window.testId, sessionSpan);
            }
            sessionSpan.add(window.start, window.end);
            long from = minus(window.start, slackMillis);
            long to = plus(window.end, slackMillis);
            if (droppedBefore > 0L && from <= droppedBefore) result.truncatedWindows++;
            for (int i = lastStartingAtOrBefore(spans, to); i >= 0 && maxEndUpTo[i] >= from; i--) {
                Span span = spans.get(i);
                if (span.end >= from) {
                    Set<String> stems = byTest.get(window.testId);
                    if (stems == null) {
                        stems = new LinkedHashSet<String>();
                        byTest.put(window.testId, stems);
                    }
                    stems.add(span.stem);
                }
            }
        }

        for (Map.Entry<String, Set<String>> e : byTest.entrySet()) {
            String testId = e.getKey();
            Path target = ExecWriter.target(reportServiceDir, testId, ".exec");
            ExecFileLoader merged = new ExecFileLoader();
            if (Files.isRegularFile(target) && !load(merged, target)) {
                merged = new ExecFileLoader();          // an unreadable report exec is replaced
                result.unreadableExecs++;
            }
            boolean added = false;
            for (String stem : e.getValue()) {
                Path shape = scheduled.resolve(stem + ".exec");
                if (Files.isRegularFile(shape) && addWhole(merged, shape)) {
                    added = true;
                } else {
                    result.unreadableExecs++;
                }
            }
            if (!added) continue;
            try {
                write(target, merged,
                        spanOfTest.get(testId).addAll(merged.getSessionInfoStore().getInfos()).named(testId));
            } catch (IOException notWritten) {
                System.err.println("[pjacoco] could not write " + target + ": " + notWritten);
                result.writeFailures++;
                continue;
            }
            result.testsMerged++;
        }
    }

    /** Loads {@code exec} into {@code into} (OR-merging same-class probes); false if it cannot be read
     *  or does not fit what is already loaded (same class id with another probe count). */
    private static boolean load(ExecFileLoader into, Path exec) {
        try {
            into.load(exec.toFile());
            return true;
        } catch (IOException | RuntimeException e) {
            System.err.println("[pjacoco][WARN] skipping unreadable exec " + exec + ": " + e);
            return false;
        }
    }

    /**
     * Adds the coverage of the shape exec to {@code into}, all of it or none. The file is read on its
     * own first: a file that turns out to be corrupt after some records, or that does not fit what is
     * already there (a class id with another name or probe count), must not leave its first records
     * behind in a test's exec.
     */
    private static boolean addWhole(ExecFileLoader into, Path exec) {
        ExecFileLoader alone = new ExecFileLoader();
        if (!load(alone, exec)) return false;
        try {
            for (ExecutionData data : alone.getExecutionDataStore().getContents()) {
                ExecutionData existing = into.getExecutionDataStore().get(data.getId());
                if (existing != null) {
                    existing.assertCompatibility(data.getId(), data.getName(), data.getProbes().length);
                }
            }
            for (ExecutionData data : alone.getExecutionDataStore().getContents()) {
                into.getExecutionDataStore().put(data);
            }
            return true;
        } catch (RuntimeException e) {
            System.err.println("[pjacoco][WARN] skipping exec that does not fit the test's exec " + exec + ": " + e);
            return false;
        }
    }

    /** Index of the last span that starts at or before {@code time}; -1 if none. Spans are sorted by start. */
    private static int lastStartingAtOrBefore(List<Span> spans, long time) {
        int low = 0;
        int high = spans.size() - 1;
        int found = -1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (spans.get(mid).start <= time) {
                found = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return found;
    }

    /** {@code a + b} for a time and a non-negative width, stopping at the largest value instead of wrapping. */
    private static long plus(long a, long b) {
        long sum = a + b;
        return (a >= 0L && b >= 0L && sum < 0L) ? Long.MAX_VALUE : sum;
    }

    /** {@code a - b} for a time and a non-negative width, stopping at the smallest value instead of wrapping. */
    private static long minus(long a, long b) {
        long difference = a - b;
        return (a < 0L && b > 0L && difference > 0L) ? Long.MIN_VALUE : difference;
    }

    private static void write(Path target, ExecFileLoader merged, SessionInfo session) throws IOException {
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling("." + Long.toHexString(System.nanoTime()) + ".sched.tmp");
        try {
            try (OutputStream os = new BufferedOutputStream(Files.newOutputStream(tmp))) {
                ExecutionDataWriter w = new ExecutionDataWriter(os);
                SessionInfoStore sessions = new SessionInfoStore();
                sessions.visitSessionInfo(session);
                sessions.accept(w);
                merged.getExecutionDataStore().accept(w);
            }
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** @return the value, or -1 if {@code text} is not a non-negative number */
    private static long parseMillis(String text) {
        try {
            long v = Long.parseLong(text.trim());
            return v < 0L ? -1L : v;
        } catch (NumberFormatException e) {
            return -1L;
        }
    }
}
