package com.prdeploy;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class DatabaseCleaner {

    private final JdbcTemplate jdbcTemplate;

    DatabaseCleaner(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    void clear() {
        jdbcTemplate.execute(
                "TRUNCATE TABLE processed_webhooks, deployments, projects, organization_members, organizations, users CASCADE"
        );
    }
}
