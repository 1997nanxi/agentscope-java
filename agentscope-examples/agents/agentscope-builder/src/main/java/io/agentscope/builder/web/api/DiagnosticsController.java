/*
 * Copyright 2024-2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.agentscope.builder.web.api;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Diagnostic endpoints for verifying model API connectivity.
 *
 * <p>{@code GET /api/diag/model} — sends a minimal chat completion request
 * to the configured OpenAI-compatible endpoint and returns the HTTP status,
 * masked API key, and response body (or error). Useful for debugging 401/403
 * issues when the API key or base URL may be misconfigured.
 */
@RestController
@RequestMapping("/api/diag")
public class DiagnosticsController {

    private static final Logger log = LoggerFactory.getLogger(DiagnosticsController.class);

    @Value("${builder.openai.api-key:}")
    private String apiKey;

    @Value("${builder.openai.base-url:https://api.openai.com/v1}")
    private String baseUrl;

    @Value("${builder.openai.model-name:gpt-4o}")
    private String modelName;

    @Value("${builder.openai.endpoint-path:}")
    private String endpointPath;

    /**
     * Sends a minimal non-streaming chat completion request to verify API key validity.
     * Returns status, masked key, and raw response body for debugging.
     */
    @GetMapping("/model")
    public Mono<Map<String, Object>> diagnoseModel() {
        return Mono.fromCallable(
                () -> {
                    Map<String, Object> result = new LinkedHashMap<>();

                    String maskedKey =
                            apiKey != null && apiKey.length() > 8
                                    ? apiKey.substring(0, 6)
                                            + "***"
                                            + apiKey.substring(apiKey.length() - 4)
                                    : "[EMPTY/SHORT]";
                    result.put("apiKeyMasked", maskedKey);
                    result.put("apiKeyLength", apiKey != null ? apiKey.length() : 0);
                    result.put("baseUrl", baseUrl);
                    result.put("modelName", modelName);

                    String path =
                            (endpointPath != null && !endpointPath.isBlank())
                                    ? endpointPath
                                    : "/chat/completions";
                    String url =
                            baseUrl.endsWith("/")
                                    ? baseUrl.substring(0, baseUrl.length() - 1) + path
                                    : baseUrl + path;
                    result.put("requestUrl", url);

                    // Build minimal request body
                    String body =
                            """
                            {"model":"%s","messages":[{"role":"user","content":"hi"}],"max_tokens":5,"stream":false}
                            """
                                    .formatted(modelName);

                    try {
                        HttpClient client =
                                HttpClient.newBuilder()
                                        .connectTimeout(Duration.ofSeconds(15))
                                        .build();

                        HttpRequest request =
                                HttpRequest.newBuilder()
                                        .uri(URI.create(url))
                                        .timeout(Duration.ofSeconds(30))
                                        .header("Authorization", "Bearer " + apiKey)
                                        .header("Content-Type", "application/json")
                                        .POST(HttpRequest.BodyPublishers.ofString(body))
                                        .build();

                        log.info("[diag] Sending test request to {}", url);
                        HttpResponse<String> response =
                                client.send(request, HttpResponse.BodyHandlers.ofString());

                        result.put("httpStatus", response.statusCode());
                        String responseBody = response.body();
                        // Truncate long responses
                        result.put(
                                "responseBody",
                                responseBody != null && responseBody.length() > 500
                                        ? responseBody.substring(0, 500) + "..."
                                        : responseBody);
                        result.put("success", response.statusCode() == 200);

                        log.info("[diag] Response: status={}", response.statusCode());
                    } catch (Exception e) {
                        result.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
                        result.put("success", false);
                        log.warn("[diag] Request failed", e);
                    }

                    return result;
                });
    }
}
