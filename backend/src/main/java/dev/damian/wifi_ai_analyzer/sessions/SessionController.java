package dev.damian.wifi_ai_analyzer.sessions;

import dev.damian.wifi_ai_analyzer.frames.FrameWindow.Stream;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api")
public class SessionController {
    private final SessionService service;
    public SessionController(SessionService service) { this.service = service; }

    @GetMapping("/sessions")
    public List<Map<String,Object>> sessions(@ModelAttribute Stream stream) { return service.sessions(stream); }

    @PostMapping("/sessions")
    public long start(@ModelAttribute Stream stream, @RequestBody SessionService.SessionForm form) {
        return service.start(stream,form);
    }

    @PostMapping("/sessions/{id}/stop")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void stop(@ModelAttribute Stream stream,@PathVariable long id) { service.stop(stream,id); }

    @GetMapping("/models")
    public List<Map<String,Object>> models(@ModelAttribute Stream stream) { return service.models(stream); }

    @PostMapping("/models")
    public long train(@ModelAttribute Stream stream,@RequestParam long sessionId) { return service.train(stream,sessionId); }

    @PostMapping("/models/{id}/threshold")
    public long revise(@ModelAttribute Stream stream,@PathVariable long id,@RequestParam double threshold) {
        return service.revise(stream,id,threshold);
    }
}
