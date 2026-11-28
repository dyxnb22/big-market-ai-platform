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
                authUserRepository.upsertSeed(userId, passwordEncoder.encode(rawPassword)));
        if (!credentials.isEmpty()) {
            log.info("[AuthUserSeedRunner] seeded {} local account(s) with password hashes", credentials.size());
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
            if (credentials.putIfAbsent(userId, parts[1]) != null) {
                throw new IllegalStateException("app.auth.seed-users contains a duplicate userId: " + userId);
            }
        }
        return credentials;
    }
}
