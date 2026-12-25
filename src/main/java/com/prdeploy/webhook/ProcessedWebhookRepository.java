package com.prdeploy.webhook;

import org.springframework.data.jpa.repository.JpaRepository;

interface ProcessedWebhookRepository extends JpaRepository<ProcessedWebhookEntity, String> {
}
