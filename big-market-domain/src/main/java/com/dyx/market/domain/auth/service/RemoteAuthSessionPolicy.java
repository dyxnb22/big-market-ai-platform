package com.dyx.market.domain.auth.service;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONObject;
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
            JSONObject envelope = JSON.parseObject(response.body());
            if (!"0000".equals(envelope.getString("code"))) return Optional.empty();
            JSONObject data = envelope.getJSONObject("data");
            if (data == null || !userId.equals(data.getString("userId")) || data.getLong("sessionVersion") == null) return Optional.empty();
            var roles = data.getJSONArray("roles");
            return Optional.of(new AuthSession(data.getString("userId"), data.getString("loginName"),
                    data.getString("status"), roles == null ? java.util.Set.of() : new HashSet<>(roles.toJavaList(String.class)),
                    data.getLongValue("sessionVersion"), Boolean.TRUE.equals(data.getBoolean("initialized"))));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); return Optional.empty();
        } catch (Exception e) { return Optional.empty(); }
    }
}
