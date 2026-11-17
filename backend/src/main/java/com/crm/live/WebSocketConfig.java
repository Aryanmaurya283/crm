package com.crm.live;

import com.crm.identity.security.AccessTokenAuthenticator;
import com.crm.identity.security.AuthProperties;
import com.crm.identity.security.CurrentUser;
import com.crm.identity.security.UserStatusCache;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;

/**
 * The live feed: STOMP over a WebSocket at {@code /ws}.
 *
 * <p>Browsers cannot put an {@code Authorization} header on a WebSocket handshake, so the access
 * token is sent in the STOMP {@code CONNECT} frame and checked exactly like an API request. Clients
 * may only subscribe to their own queue ({@code /user/queue/feed}); the server decides per user
 * what goes into it, so nobody can listen in on another team's activity. Clients cannot send.
 *
 * <p>Heartbeats every 25 s keep idle connections alive through proxies and detect dead ones. With
 * one instance the in-memory broker is enough; with several, it is replaced by a broker relay
 * (RabbitMQ) without changing this API (ADR 0006).
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private final AuthProperties props;
    private final AccessTokenAuthenticator authenticator;
    private final UserStatusCache statuses;

    public WebSocketConfig(AuthProperties props, AccessTokenAuthenticator authenticator, UserStatusCache statuses) {
        this.props = props;
        this.authenticator = authenticator;
        this.statuses = statuses;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws").setAllowedOrigins(props.allowedOrigins().toArray(String[]::new));
        // Rejections reach the client as a plain reason ("Invalid or expired access token"), never
        // as Spring's internal channel names
        registry.setErrorHandler(new StompSubProtocolErrorHandler() {
            @Override
            public Message<byte[]> handleClientMessageProcessingError(Message<byte[]> clientMessage, Throwable ex) {
                Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                String reason = cause instanceof AccessDeniedException ? cause.getMessage() : "The request could not be processed";
                return super.handleClientMessageProcessingError(clientMessage, new IllegalStateException(reason));
            }
        });
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // Not a bean: a TaskScheduler bean would also take over Spring's @Scheduled jobs
        ThreadPoolTaskScheduler heartbeats = new ThreadPoolTaskScheduler();
        heartbeats.setPoolSize(1);
        heartbeats.setThreadNamePrefix("ws-heartbeat-");
        heartbeats.initialize();
        registry.enableSimpleBroker("/queue").setHeartbeatValue(new long[] {25_000, 25_000}).setTaskScheduler(heartbeats);
        registry.setUserDestinationPrefix("/user");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new ChannelInterceptor() {
            @Override
            public Message<?> preSend(Message<?> message, MessageChannel channel) {
                StompHeaderAccessor stomp = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
                if (stomp == null || stomp.getCommand() == null) {
                    return message;
                }
                if (stomp.getCommand() == StompCommand.CONNECT) {
                    CurrentUser user = authenticator.authenticate(stomp.getFirstNativeHeader("Authorization"))
                            .map(auth -> (CurrentUser) auth.getPrincipal())
                            .orElseThrow(() -> new AccessDeniedException("Invalid or expired access token"));
                    int tokenVersion = statuses.get(user.id()).map(UserStatusCache.UserStatus::tokenVersion).orElse(-1);
                    stomp.setUser(new LivePrincipal(user, tokenVersion));
                } else if (stomp.getCommand() == StompCommand.SUBSCRIBE) {
                    String destination = stomp.getDestination();
                    if (destination == null || !destination.startsWith("/user/queue/")) {
                        throw new AccessDeniedException("Only your own queues can be subscribed to");
                    }
                } else if (stomp.getCommand() == StompCommand.SEND) {
                    throw new AccessDeniedException("The live feed is read-only");
                }
                return message;
            }
        });
    }
}
