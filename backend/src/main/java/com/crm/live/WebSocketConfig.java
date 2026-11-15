package com.crm.live;

import com.crm.security.CurrentUser;
import com.crm.security.TokenAuthenticator;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/**
 * STOMP over WebSocket. Clients authenticate by sending {@code Authorization: Bearer <jwt>} in the
 * CONNECT frame. Topics:
 * <ul>
 *   <li>{@code /topic/admin/events} – every event, admins only</li>
 *   <li>{@code /topic/users/{id}/events} – events touching that user's clients, that user only</li>
 *   <li>{@code /topic/users/{id}/notifications} – that user's bell notifications, that user only</li>
 * </ul>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final TokenAuthenticator authenticator;

    public WebSocketConfig(TokenAuthenticator authenticator) {
        this.authenticator = authenticator;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // Auth is a bearer token, not a cookie, so cross-origin handshakes cannot ride on a session
        registry.addEndpoint("/ws").setAllowedOriginPatterns("*");
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (accessor == null || accessor.getCommand() == null) {
                    return message;
                }
                if (accessor.getCommand() == StompCommand.CONNECT) {
                    UsernamePasswordAuthenticationToken auth = authenticator
                            .authenticate(accessor.getFirstNativeHeader(HttpHeaders.AUTHORIZATION))
                            .orElseThrow(() -> new MessageDeliveryException("Unauthorized"));
                    accessor.setUser(auth);
                } else if (accessor.getCommand() == StompCommand.SUBSCRIBE) {
                    if (!(accessor.getUser() instanceof UsernamePasswordAuthenticationToken auth)
                            || !(auth.getPrincipal() instanceof CurrentUser user)
                            || !canSubscribe(user, accessor.getDestination())) {
                        throw new MessageDeliveryException("Forbidden");
                    }
                }
                return message;
            }
        });
    }

    private static boolean canSubscribe(CurrentUser user, String destination) {
        if (destination == null) {
            return false;
        }
        if (destination.startsWith("/topic/admin/")) {
            return user.isAdmin();
        }
        String own = "/topic/users/" + user.id() + "/";
        return destination.equals(own + "events") || destination.equals(own + "notifications");
    }
}
