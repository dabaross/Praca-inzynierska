package dev.damian.wifi_ai_analyzer.sessions;

import dev.damian.wifi_ai_analyzer.frames.FrameWindow.Stream;
import dev.damian.wifi_ai_analyzer.detection.DisconnectDetector;
import dev.damian.wifi_ai_analyzer.detection.DisconnectDetector.Counts;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class SessionService {
    private final JdbcTemplate db;
    private final double initialThreshold;
    private static final String STREAM = "sensor_id=? AND bssid=? AND channel=?";
    private static final String MODEL_STREAM = " FROM detection_model m JOIN measurement_session s ON s.id=m.training_session WHERE " + STREAM;

    public SessionService(JdbcTemplate db, @Value("${detector.score-threshold:5}") double initialThreshold) {
        this.db = db;
        validateThreshold(initialThreshold);
        this.initialThreshold = initialThreshold;
    }

    private static Object[] keys(Stream stream) {
        return new Object[]{stream.sensorId(), stream.bssid(), stream.channel()};
    }

    // Every writer takes the same transaction lock before choosing a session or model.
    public void lock(Stream stream) {
        String key = stream.sensorId() + "/" + stream.bssid() + "/" + stream.channel();
        db.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))", rs -> { }, key);
    }

    public record Active(long id, String purpose, Long modelId) {}
    public Active active(Stream stream) {
        return db.query("SELECT id,purpose,model_id FROM measurement_session WHERE ended_at IS NULL AND " + STREAM,
                (r,i) -> new Active(r.getLong(1),r.getString(2),r.getObject(3,Long.class)),keys(stream))
                .stream().findFirst().orElse(null);
    }

    public Long previewModel(Stream stream) {
        return db.queryForObject("SELECT max(m.id)" + MODEL_STREAM,Long.class,keys(stream));
    }

    public record SessionForm(String name, String purpose, String scenario, String note, Long modelId) {}
    @Transactional
    public long start(Stream stream, SessionForm form) {
        lock(stream);
        requireIdle(stream);
        String note = form.note() == null ? "" : form.note().strip();
        if (form.name()==null || form.name().isBlank() || form.name().strip().length()>120 || note.length()>500
                || form.purpose()==null || !Set.of("training","calibration","evaluation").contains(form.purpose())
                || form.scenario()==null || !Set.of("normal","disconnect","deauth","disassoc").contains(form.scenario()))
            throw new ResponseStatusException(BAD_REQUEST,"Niepoprawny opis sesji");
        if (form.purpose().equals("training")) {
            if (form.modelId()!=null || !Set.of("normal","disconnect").contains(form.scenario()))
                throw new ResponseStatusException(BAD_REQUEST,"Uczenie wymaga normalnego scenariusza bez modelu");
        } else {
            if (form.modelId()==null) throw new ResponseStatusException(BAD_REQUEST,"Wybierz model");
            requireModel(stream,form.modelId());
        }
        return db.queryForObject("""
            INSERT INTO measurement_session(sensor_id,bssid,channel,name,purpose,scenario,note,model_id)
            VALUES (?,?,?,?,?,?,?,?) RETURNING id
            """,Long.class,stream.sensorId(),stream.bssid(),stream.channel(),form.name().strip(),
            form.purpose(),form.scenario(),note,form.modelId());
    }

    @Transactional
    public void stop(Stream stream,long id) {
        lock(stream);
        if (db.update("UPDATE measurement_session SET ended_at=clock_timestamp() WHERE id=? AND ended_at IS NULL AND "+STREAM,
            id,stream.sensorId(),stream.bssid(),stream.channel())!=1)
            throw new ResponseStatusException(CONFLICT,"Sesja nie jest aktywna w tym strumieniu");
    }

    private void requireIdle(Stream stream) {
        if (active(stream)!=null) throw new ResponseStatusException(CONFLICT,"Najpierw zakończ aktywną sesję");
    }
    private void requireModel(Stream stream,long model) {
        if (!db.queryForObject("SELECT EXISTS(SELECT 1"+MODEL_STREAM+" AND m.id=?)",Boolean.class,
            stream.sensorId(),stream.bssid(),stream.channel(),model)) throw new ResponseStatusException(BAD_REQUEST,"Model innego strumienia lub nie istnieje");
    }
    private static void validateThreshold(double value) {
        if (!Double.isFinite(value) || value<=0) throw new ResponseStatusException(BAD_REQUEST,"Próg musi być dodatni i skończony");
    }
    @Transactional
    public long train(Stream stream,long session) {
        lock(stream);
        requireIdle(stream);
        if (!db.queryForObject("SELECT EXISTS(SELECT 1 FROM measurement_session WHERE id=? AND ended_at IS NOT NULL AND purpose='training' AND "+STREAM+")",
                Boolean.class,session,stream.sensorId(),stream.bssid(),stream.channel()))
            throw new ResponseStatusException(BAD_REQUEST,"Wybierz zakończoną sesję uczącą");
        var samples = db.query("SELECT deauth,disassoc,duration_ms FROM frame_window WHERE session_id=? AND beacon>0 ORDER BY id",
                (r,i)->Counts.perFiveSeconds(r.getInt(1),r.getInt(2),r.getInt(3)),session);
        if (samples.size()<30) throw new ResponseStatusException(CONFLICT,"Potrzeba co najmniej 30 okien z Beacon");
        var detector = new DisconnectDetector(samples);
        return db.queryForObject("""
            INSERT INTO detection_model(training_session,window_ids,deauth_scale,disassoc_scale,threshold)
            SELECT ?, array_agg(id ORDER BY id), ?,?,? FROM frame_window WHERE session_id=? AND beacon>0 RETURNING id
            """,Long.class,session,detector.deauthScale(),detector.disassocScale(),initialThreshold,session);
    }
    @Transactional
    public long revise(Stream stream,long model,double threshold) {
        validateThreshold(threshold);
        lock(stream);
        requireIdle(stream);
        requireModel(stream,model);
        return db.queryForObject("""
            INSERT INTO detection_model(training_session,window_ids,deauth_scale,disassoc_scale,threshold,k,variant)
            SELECT training_session,window_ids,deauth_scale,disassoc_scale,?,k,variant FROM detection_model WHERE id=? RETURNING id
            """,Long.class,threshold,model);
    }
    public List<Map<String,Object>> models(Stream stream) {
        return db.queryForList("""
            SELECT m.id,training_session,created_at,variant,k,deauth_scale,disassoc_scale,threshold,
                   cardinality(window_ids) AS accepted,
                   (SELECT count(*) FROM frame_window WHERE session_id=s.id AND beacon=0) AS skipped
            """+MODEL_STREAM+" ORDER BY m.id DESC",keys(stream));
    }
    public List<Map<String,Object>> sessions(Stream stream) {
        return db.queryForList("""
            SELECT s.*, count(w.id) AS total,count(*) FILTER(WHERE w.beacon>0) AS accepted,count(w.score) AS evaluated,
                   count(w.id)-count(w.score) AS unevaluated,count(*) FILTER(WHERE w.ml_alert) AS alarms
            FROM measurement_session s LEFT JOIN frame_window w ON w.session_id=s.id
            WHERE s.sensor_id=? AND s.bssid=? AND s.channel=? GROUP BY s.id ORDER BY s.id DESC
            """,keys(stream));
    }
}
