package com.example.hotelmanagement.modules.notification.service;

import com.example.hotelmanagement.common.exception.AppException;
import com.example.hotelmanagement.common.exception.ErrorCode;
import com.example.hotelmanagement.common.exception.UnauthorizedException;
import com.example.hotelmanagement.modules.notification.service.CustomerNotificationService.Notice;
import com.example.hotelmanagement.security.authentication.CustomUserDetails;
import com.example.hotelmanagement.security.authentication.CustomUserDetailsService;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
public class CustomerNotificationPublisher {
    private final CustomUserDetailsService users;
    private final Map<SseEmitter, Connection> clients = new ConcurrentHashMap<>();

    private record Connection(long user, long securityVersion, Instant expiresAt) {}
    public record Delivery(long user, Notice notification) {}

    public synchronized SseEmitter subscribe(CustomUserDetails user, Instant expiresAt) {
        long duration = expiresAt == null ? 120_000L
                : Math.min(120_000L, Duration.between(Instant.now(), expiresAt).toMillis());
        if (duration <= 0) throw new UnauthorizedException(ErrorCode.TOKEN_EXPIRED, "Access token expired");
        if (clients.size() >= 1_000
                || clients.values().stream().filter(c -> c.user() == user.getId()).count() >= 4)
            throw new AppException(ErrorCode.TOO_MANY_REQUESTS);

        var emitter = new SseEmitter(duration);
        emitter.onCompletion(() -> clients.remove(emitter));
        emitter.onTimeout(() -> close(emitter));
        emitter.onError(error -> clients.remove(emitter));
        clients.put(emitter, new Connection(user.getId(), user.getSecurityVersion(), expiresAt));
        send(emitter, SseEmitter.event().name("init").reconnectTime(3_000).data(Map.of()));
        return emitter;
    }

    @TransactionalEventListener
    public void publish(Delivery event) {
        for (var entry : clients.entrySet()) {
            if (event.user() != entry.getValue().user()) continue;
            if (authorized(entry.getValue())) {
                send(entry.getKey(), SseEmitter.event().name("notification")
                        .id(Long.toString(event.notification().id())).data(event.notification()));
            } else {
                close(entry.getKey());
            }
        }
    }

    @Scheduled(fixedDelay = 15_000)
    public void heartbeat() {
        clients.forEach((emitter, connection) -> {
            if (authorized(connection)) send(emitter, SseEmitter.event().name("ping").data(Map.of()));
            else close(emitter);
        });
    }

    private boolean authorized(Connection connection) {
        if (connection.expiresAt() != null && !connection.expiresAt().isAfter(Instant.now())) return false;
        try {
            var user = users.loadUserById(connection.user());
            return user.isEnabled() && user.isAccountNonLocked()
                    && user.getSecurityVersion() == connection.securityVersion()
                    && user.getAuthorities().stream().anyMatch(a -> "notification.manage".equals(a.getAuthority()));
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private void send(SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException disconnected) {
            clients.remove(emitter);
        }
    }

    private void close(SseEmitter emitter) {
        clients.remove(emitter);
        emitter.complete();
    }

    @PreDestroy
    public void shutdown() {
        clients.keySet().forEach(this::close);
    }
}
