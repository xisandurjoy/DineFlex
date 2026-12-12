package com.dineflex.dineflex.config;

import com.dineflex.dineflex.service.Queues;
import com.dineflex.dineflex.service.Tenants;
import com.dineflex.dineflex.websocket.LiveUpdates;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private final LiveUpdates updates;
    private final Tenants tenants;
    private final Queues queues;

    public WebSocketConfig(LiveUpdates updates, Tenants tenants, Queues queues) {
        this.updates = updates;
        this.tenants = tenants;
        this.queues = queues;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(updates, "/live").addInterceptors(new HandshakeInterceptor() {
            @Override
            public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                           WebSocketHandler handler, Map<String, Object> attributes) {
                try {
                    var params = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams();
                    var view = params.getFirst("view");
                    var slug = params.getFirst("slug");
                    var key = params.getFirst("key");
                    var tenant = switch (view == null ? "" : view) {
                        case "staff" -> tenants.queueStaff(Queues.OPERATORS);
                        case "queue" -> {
                            requireToken(key);
                            queues.queueTracking(slug, key);
                            yield tenants.publicRestaurant(slug);
                        }
                        case "tv" -> tenants.publicRestaurant(slug);
                        default -> throw com.dineflex.dineflex.exception.Problem.denied();
                    };
                    attributes.put("tenantId", tenant.id());
                    attributes.put("view", view);
                    return true;
                } catch (RuntimeException failure) {
                    response.setStatusCode(HttpStatus.FORBIDDEN);
                    return false;
                }
            }

            @Override
            public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                       WebSocketHandler handler, Exception exception) {}

            private void requireToken(String token) {
                if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) {
                    throw com.dineflex.dineflex.exception.Problem.denied();
                }
            }
        });
    }
}
