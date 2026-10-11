package com.dyx.market.domain.auth.service;

import com.dyx.market.types.util.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/** No positive cache: disable/re-enable and permission changes invalidate existing tokens immediately. */
@Component
public class RemoteAuthSessionPolicy implements AuthSessionPolicy, InitializingBean {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    @Value("${app.auth.session-check-enabled:true}") private boolean enabled;
    @Value("${app.auth.service-url:http://127.0.0.1:8081}") private String baseUrl;
    @Value("${app.config.api-version:v1}") private String apiVersion;
    @Value("${app.auth.internal-service-token:${app.internal-rpc.token:}}") private String internalToken;

    @Override public void afterPropertiesSet() {
        if (!enabled) return;
        if (internalToken == null || internalToken.isBlank()) throw new IllegalStateException("Auth session internal token is required");
        URI uri = URI.create(baseUrl);
        if ((!"http".equals(uri.getScheme()) && !"https".equals(uri.getScheme())) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null
                || (uri.getPath() != null && !uri.getPath().isEmpty() && !"/".equals(uri.getPath()))
                || !apiVersion.matches("[A-Za-z0-9_-]+")) throw new IllegalStateException("Invalid Auth session service URL");
    }
    @Override public Optional<AuthSession> find(String userId) {
        if (!enabled || userId == null || userId.isBlank()) return Optional.empty();
        try {
            URI uri = URI.create(baseUrl.replaceAll("/$", "") + "/api/" + apiVersion
                    + "/auth/internal/session?userId=" + URLEncoder.encode(userId, StandardCharsets.UTF_8));
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(3))
                    .header("X-Auth-Internal-Token", internalToken).GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200 || response.body().length() > 16384) return Optional.empty();
            JsonNode envelope = JsonUtils.parseTree(response.body());
            if (envelope == null || !"0000".equals(JsonUtils.text(envelope, "code"))) return Optional.empty();
            JsonNode data = envelope.path("data");
            if (!data.isObject() || !userId.equals(JsonUtils.text(data, "userId"))
                    || JsonUtils.longValue(data, "sessionVersion") == null) return Optional.empty();
            List<String> roles = JsonUtils.stringList(data, "roles");
            return Optional.of(new AuthSession(JsonUtils.text(data, "userId"), JsonUtils.text(data, "loginName"),
                    JsonUtils.text(data, "status"), roles.isEmpty() ? java.util.Set.of() : new HashSet<>(roles),
                    JsonUtils.longOrZero(data, "sessionVersion"), Boolean.TRUE.equals(JsonUtils.boolValue(data, "initialized"))));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); return Optional.empty();
        } catch (Exception e) { return Optional.empty(); }
    }
}
