package dev.damian.wifi_ai_analyzer.sessions;

import dev.damian.wifi_ai_analyzer.frames.FrameWindow.Stream;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.time.OffsetDateTime;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class SessionExport {
    private final JdbcTemplate db;
    public SessionExport(JdbcTemplate db) { this.db = db; }

    @GetMapping("/api/sessions/{id}/csv")
    @Transactional(readOnly = true)
    public void export(@ModelAttribute Stream stream, @PathVariable long id, HttpServletResponse response) throws IOException {
        boolean exists = db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM measurement_session WHERE id=? AND sensor_id=? AND bssid=? AND channel=? AND ended_at IS NOT NULL)
            """, Boolean.class,id,stream.sensorId(),stream.bssid(),stream.channel());
        if (!exists) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition","attachment; filename=session-"+id+".csv");
        var out = response.getWriter();
        out.write("sessionId,name,purpose,scenario,sensorId,bssid,channel,windowId,receivedAt,durationMs,beacon,deauth,disassoc,retry,deauthPer5s,disassocPer5s,modelId,k,deauthScale,disassocScale,scoreThreshold,score,mlAlert,state,trainingSession,variant\r\n");
        db.query(connection -> {
            var ps = connection.prepareStatement("""
                SELECT s.id,s.name,s.purpose,s.scenario,w.sensor_id,w.bssid,w.channel,w.window_id,w.received_at,w.duration_ms,
                       w.beacon,w.deauth,w.disassoc,w.retry,w.deauth*5000.0::float8/w.duration_ms,w.disassoc*5000.0::float8/w.duration_ms,
                       m.id,m.k,m.deauth_scale,m.disassoc_scale,m.threshold,w.score,w.ml_alert,w.evaluation,m.training_session,m.variant
                FROM frame_window w JOIN measurement_session s ON s.id=w.session_id
                LEFT JOIN detection_model m ON m.id=w.model_id WHERE w.session_id=? ORDER BY w.id
                """);
            ps.setLong(1,id);
            ps.setFetchSize(256);
            return ps;
        },(RowCallbackHandler) rs -> {
            try {
                for (int i=1;i<=rs.getMetaData().getColumnCount();i++) {
                    if (i>1) out.write(',');
                    Object value = i==9 ? rs.getObject(i,OffsetDateTime.class).toInstant() : rs.getObject(i);
                    if (value!=null) writeField(out,value.toString());
                }
                out.write("\r\n");
            } catch (IOException e) { throw new UncheckedIOException(e); }
        });
    }

    private static void writeField(Writer out,String text) throws IOException {
        out.write('"');
        out.write(text.replace("\"","\"\""));
        out.write('"');
    }
}
