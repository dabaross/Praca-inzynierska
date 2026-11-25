package dev.damian.wifi_ai_analyzer.frames;

import dev.damian.wifi_ai_analyzer.detection.DisconnectDetector;
import dev.damian.wifi_ai_analyzer.detection.DisconnectDetector.Counts;
import dev.damian.wifi_ai_analyzer.frames.FrameWindow;
import dev.damian.wifi_ai_analyzer.frames.FrameWindow.Stream;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import dev.damian.wifi_ai_analyzer.sessions.SessionService;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class FrameWindowService {
    private final JdbcTemplate db;
    private final SessionService sessions;

    public FrameWindowService(JdbcTemplate db, SessionService sessions) {
        this.db = db;
        this.sessions = sessions;
    }

    @Transactional
    public void ingest(FrameWindow window) {
        Stream stream = window.stream();
        sessions.lock(stream);
        var session = sessions.active(stream);
        Long model = session == null ? sessions.previewModel(stream) : session.modelId();
        int inserted = db.update("""
                INSERT INTO frame_window
                (window_id,received_at,sensor_id,bssid,channel,duration_ms,beacon,deauth,disassoc,retry,session_id,model_id)
                VALUES (?,clock_timestamp(),?,?,?,?,?,?,?,?,?,?) ON CONFLICT(window_id) DO NOTHING
                """,window.windowId(),stream.sensorId(),stream.bssid(),stream.channel(),window.durationMs(),
                window.beacon(),window.deauth(),window.disassoc(),window.retry(),session==null ? null : session.id(),model);
        if (inserted==0) return;
        String state;
        Double score = null;
        Boolean alert = null;
        if (window.beacon()==0) {
            state = "no_beacon";
        } else if (session!=null && session.purpose().equals("training")) {
            state = "training";
        } else if (model==null) {
            state = "no_model";
        } else {
            var samples = db.query("""
                    SELECT deauth,disassoc,duration_ms FROM detection_model m
                    JOIN frame_window w ON w.id=ANY(m.window_ids) WHERE m.id=? ORDER BY w.id
                    """,(r,i)->Counts.perFiveSeconds(r.getInt(1),r.getInt(2),r.getInt(3)),model);
            var detector = new DisconnectDetector(samples);
            score = detector.score(Counts.perFiveSeconds(window.deauth(),window.disassoc(),window.durationMs()));
            double threshold = db.queryForObject("SELECT threshold FROM detection_model WHERE id=?",Double.class,model);
            alert = score >= threshold;
            state = "evaluated";
        }
        db.update("UPDATE frame_window SET evaluation=?,score=?,ml_alert=? WHERE window_id=?",
                state,score,alert,window.windowId());
    }

    public List<Stream> streams(String sensorId, String bssid, Integer channel) {
        StringBuilder sql = new StringBuilder("SELECT DISTINCT sensor_id, bssid, channel FROM frame_window WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (sensorId != null) {
            sql.append(" AND sensor_id = ?");
            args.add(sensorId);
        }
        if (bssid != null) {
            sql.append(" AND bssid = ?");
            args.add(bssid);
        }
        if (channel != null) {
            sql.append(" AND channel = ?");
            args.add(channel);
        }
        sql.append(" ORDER BY sensor_id, bssid, channel");
        return db.query(sql.toString(), (rs, row) -> new Stream(rs.getString(1), rs.getString(2), rs.getInt(3)),
                args.toArray());
    }

    public Results results(Stream stream, int limit, Long sessionId) {
        List<Object> args = new ArrayList<>(List.of(stream.sensorId(),stream.bssid(),stream.channel()));
        String filter = "";
        if (sessionId!=null) {
            filter = " AND session_id=?";
            args.add(sessionId);
        }
        args.add(limit);
        List<Result> results = db.query("SELECT * FROM frame_window WHERE sensor_id=? AND bssid=? AND channel=?"
                +filter+" ORDER BY id DESC LIMIT ?",(r,i)-> new Result(measurement(r),r.getObject("score",Double.class),
                r.getObject("ml_alert",Boolean.class),r.getString("evaluation"),r.getObject("model_id",Long.class),null),
                args.toArray());

        List<Result> withGaps = new ArrayList<>(results);
        for (int i = 0; i + 1 < results.size(); i++) {
            Result newer = results.get(i);
            Result older = results.get(i + 1);
            long intervalMs = newer.window().receivedAt().toEpochMilli()
                    - older.window().receivedAt().toEpochMilli();
            if (intervalMs > Math.max(8000, newer.window().durationMs() * 2L)) {
                withGaps.set(i, new Result(newer.window(), newer.score(), newer.mlAlert(),
                        newer.state(), newer.modelId(), intervalMs));
            }
        }
        return new Results(withGaps);
    }

    private static Measurement measurement(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Measurement(rs.getLong("id"), rs.getString("window_id"),
                rs.getObject("received_at", OffsetDateTime.class).toInstant(),
                rs.getInt("duration_ms"), rs.getInt("beacon"), rs.getInt("deauth"),
                rs.getInt("disassoc"), rs.getInt("retry"));
    }

    public record Measurement(long id, String windowId, Instant receivedAt, int durationMs,
                              int beacon, int deauth, int disassoc, int retry) {
        Counts counts() {
            return Counts.perFiveSeconds(deauth, disassoc, durationMs);
        }
    }

    public record Result(Measurement window, Double score, Boolean mlAlert, String state, Long modelId, Long gapBeforeMs) {}
    public record Results(List<Result> windows) {}
}
