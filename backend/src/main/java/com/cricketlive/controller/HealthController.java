package com.cricketlive.controller;

import com.cricketlive.realtime.MatchWebSocketHandler;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api")
public class HealthController {

    private final MatchWebSocketHandler wsHandler;
    private final String instanceId;
    private final boolean redisEnabled;

    public HealthController(
            MatchWebSocketHandler wsHandler,
            @Value("${app.instance-id:node-1}") String instanceId,
            @Value("${app.redis.enabled:false}") boolean redisEnabled) {
        this.wsHandler = wsHandler;
        this.instanceId = instanceId;
        this.redisEnabled = redisEnabled;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of(
            "status", "ok",
            "instanceId", instanceId,
            "redisEnabled", redisEnabled,
            "activeWsConnections", wsHandler.getTotalActiveConnections()
        );
    }
}
