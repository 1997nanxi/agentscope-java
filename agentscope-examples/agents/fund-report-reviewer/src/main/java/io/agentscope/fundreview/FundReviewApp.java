package io.agentscope.fundreview;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * Fund Report Reviewer — AgentScope Java POC.
 *
 * <p>Starts a Spring Boot WebFlux server that exposes:
 * <ul>
 *   <li>{@code POST /api/audit/review} — triggers the audit agent</li>
 * </ul>
 *
 * <p>The agent connects to existing Python audit tools via MCP stdio protocol.
 * No Python tools are rewritten — all 4 tools (check_format, lookup_index,
 * lookup_industry, lookup_stock) are bridged from {@code scripts/mcp_server.py}.
 */
@SpringBootApplication
@EnableConfigurationProperties
public class FundReviewApp {
    public static void main(String[] args) {
        SpringApplication.run(FundReviewApp.class, args);
    }
}
