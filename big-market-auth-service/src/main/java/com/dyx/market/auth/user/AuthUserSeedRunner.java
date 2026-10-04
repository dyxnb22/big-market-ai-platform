package com.dyx.market.auth.user;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Seeds local/acceptance accounts into MySQL as password hashes.
 *
 * <p>The configured values are bootstrap fixtures only. Login always reads the database.</p>
 */
@Slf4j
@Component
public class AuthUserSeedRunner implements ApplicationRunner {

    private final AuthUserRepository authUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final String seedUsers;
    @Value("${app.auth.seed-admin-user-ids:admin}")
    private String seedAdminUserIds;

    public AuthUserSeedRunner(AuthUserRepository authUserRepository,
                              PasswordEncoder passwordEncoder,
                              @Value("${app.auth.seed-users:}") String seedUsers) {
        this.authUserRepository = authUserRepository;
        this.passwordEncoder = passwordEncoder;
        this.seedUsers = seedUsers;
    }

    @Override
    public void run(ApplicationArguments args) {
        Map<String, String> credentials = parseSeedUsers(seedUsers);
        credentials.forEach((userId, rawPassword) ->
                authUserRepository.ensureSeed(userId, passwordEncoder.encode(rawPassword)));
        java.util.Set<String> admins = seedAdminUserIds == null ? java.util.Set.of()
                : java.util.Arrays.stream(seedAdminUserIds.split(",")).map(String::trim)
                .filter(v -> !v.isEmpty()).collect(java.util.stream.Collectors.toSet());
        authUserRepository.initializeRoles(admins);
        if (!credentials.isEmpty()) {
            log.info("[AuthUserSeedRunner] ensured {} local account seed(s) without replacing existing credentials", credentials.size());
        }
    }

    private static Map<String, String> parseSeedUsers(String configuredUsers) {
        Map<String, String> credentials = new LinkedHashMap<>();
        if (configuredUsers == null || configuredUsers.isBlank()) {
            return credentials;
        }

        for (String entry : configuredUsers.split(",", -1)) {
            String[] parts = entry.trim().split(":", 2);
            if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                throw new IllegalStateException("app.auth.seed-users entries must use userId:password format");
            }
            String userId = parts[0].trim();
            if (userId.length() > 32) {
                throw new IllegalStateException("Seed userId exceeds the current credit/quota identity length");
            }
            if (credentials.putIfAbsent(userId, parts[1]) != null) {
                throw new IllegalStateException("app.auth.seed-users contains a duplicate userId: " + userId);
            }
        }
        return credentials;
    }
}
