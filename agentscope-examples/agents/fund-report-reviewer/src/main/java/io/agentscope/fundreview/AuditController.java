package io.agentscope.fundreview;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/audit")
public class AuditController {

    private static final Logger log = LoggerFactory.getLogger(AuditController.class);
    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    /**
     * Trigger a fund report review. Accepts optional path overrides.
     *
     * <pre>
     * # Use defaults from application.yml:
     * curl -X POST http://localhost:8080/api/audit/review
     *
     * # Override specific paths:
     * curl -X POST http://localhost:8080/api/audit/review \
     *   -H "Content-Type: application/json" \
     *   -d '{"docx_path":"/path/to/report.docx", "output_suffix":"v2"}'
     * </pre>
     */
    @PostMapping(value = "/review", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<AuditResult> review(@RequestBody(required = false) AuditRequest request) {
        if (request == null) request = new AuditRequest();
        log.info("Audit request: docx={}, suffix={}",
                request.getDocxPath(), request.getOutputSuffix());
        return auditService.runAudit(request)
                .doOnSuccess(r -> log.info("Audit response: status={}, issues={}",
                        r.getStatus(), r.getIssues().size()))
                .doOnError(e -> log.error("Audit failed", e));
    }

    /**
     * Natural-language review endpoint. Agent autonomously loads report data
     * via the loadReportData tool and reviews it.
     *
     * <pre>
     * curl -X POST http://localhost:8080/api/audit/review-nl \
     *   -H "Content-Type: application/json" \
     *   -d '{"question": "审核 V1 的 2024年第三季度报"}'
     * </pre>
     */
    @PostMapping(value = "/review-nl", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<AuditResult> reviewNl(@RequestBody AuditRequest request) {
        log.info("NL audit request: question={}", request.getQuestion());
        return auditService.runAudit(request)
                .doOnSuccess(r -> log.info("NL audit response: status={}, issues={}",
                        r.getStatus(), r.getIssues().size()))
                .doOnError(e -> log.error("NL audit failed", e));
    }
}
