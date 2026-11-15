package com.crm.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "notifications")
public class Notification {

    public enum Type { CLIENT_ASSIGNED, CLIENT_REASSIGNED_AWAY, CLIENT_CHANGED, DEAL_WON, FOLLOW_UP_OVERDUE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "user_id")
    private Long userId;
    @Enumerated(EnumType.STRING)
    private Type type;
    private String title;
    private String body;
    private String link;
    private Instant readAt;
    private Instant createdAt = Instant.now();

    protected Notification() {}

    public Notification(Long userId, Type type, String title, String body, String link) {
        this.userId = userId;
        this.type = type;
        this.title = title;
        this.body = body;
        this.link = link;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public Type getType() { return type; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public String getLink() { return link; }
    public Instant getReadAt() { return readAt; }
    public void markRead() { if (readAt == null) readAt = Instant.now(); }
    public Instant getCreatedAt() { return createdAt; }
}
