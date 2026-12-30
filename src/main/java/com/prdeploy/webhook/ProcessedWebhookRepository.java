package com.prdeploy.webhook;

import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ProcessedWebhookRepository extends JpaRepository<ProcessedWebhookEntity, String> {

    @Modifying
    @Query(
            value = "INSERT INTO processed_webhooks (delivery_id, received_at) "
                    + "VALUES (:deliveryId, :receivedAt) ON CONFLICT (delivery_id) DO NOTHING",
            nativeQuery = true
    )
    int insertIfAbsent(@Param("deliveryId") String deliveryId, @Param("receivedAt") Instant receivedAt);
}
