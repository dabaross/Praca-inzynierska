package dev.damian.wifi_ai_analyzer.mqtt;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ConnectionStatus {
    private final MeasurementMqttSubscriber subscriber;
    public ConnectionStatus(MeasurementMqttSubscriber subscriber) { this.subscriber = subscriber; }
    public record Status(boolean mqttConnected) {}

    @GetMapping("/api/status")
    public Status status() { return new Status(subscriber.connected()); }
}
