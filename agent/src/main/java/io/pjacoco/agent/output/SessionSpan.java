package io.pjacoco.agent.output;

import java.util.List;
import org.jacoco.core.data.SessionInfo;

/** The one session of a merged exec: named after the test, from the earliest start to the latest end. */
final class SessionSpan {
    private long start = Long.MAX_VALUE;
    private long end;

    SessionSpan add(long startMillis, long endMillis) {
        if (startMillis > 0L) start = Math.min(start, startMillis);   // 0 = the source did not know
        end = Math.max(end, endMillis);
        return this;
    }

    SessionSpan addAll(List<SessionInfo> sessions) {
        for (SessionInfo session : sessions) add(session.getStartTimeStamp(), session.getDumpTimeStamp());
        return this;
    }

    SessionInfo named(String id) {
        return new SessionInfo(id, start == Long.MAX_VALUE ? end : start, end);
    }
}
