package com.crm.domain;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "events")
public class Event {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "actor_id")
    private User actor;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_id")
    private Client client;
    private String clientName;
    @Enumerated(EnumType.STRING)
    private EventType type;
    private String message;
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public User getActor() { return actor; }
    public void setActor(User actor) { this.actor = actor; }
    public Client getClient() { return client; }
    public void setClient(Client client) { this.client = client; }
    public String getClientName() { return clientName; }
    public void setClientName(String clientName) { this.clientName = clientName; }
    public EventType getType() { return type; }
    public void setType(EventType type) { this.type = type; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
