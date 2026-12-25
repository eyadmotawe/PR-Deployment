package com.prdeploy.webhook;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "processed_webhooks")
class ProcessedWebhookEntity {

    @Id
    @Column(name = "delivery_id", nullable = false, columnDefinition = "TEXT")
    private String deliveryId;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    protected ProcessedWebhookEntity() {
    }

    public ProcessedWebhookEntity(String deliveryId, Instant receivedAt) {
        this.deliveryId = deliveryId;
        this.receivedAt = receivedAt;
    }

    public String getDeliveryId() {
        return deliveryId;
    }

    public Instant getReceivedAt() {
        return receivedAt;
    }
}
