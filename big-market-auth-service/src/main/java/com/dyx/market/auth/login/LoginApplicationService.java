package com.dyx.market.auth.login;

import java.util.Optional;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.dyx.market.auth.user.AuthUser;
import com.dyx.market.auth.user.AuthUserRepository;
import com.dyx.market.domain.auth.service.IAuthService;

/**
 * 登录用例：验证 Auth 所有的账号凭证，成功后签发现有 JWT。
 *
 * <p>
 * 未知账号、禁用账号和密码不匹配统一返回空结果，避免登录接口暴露账号状态。
 * </p>
 */
@Service
public class LoginApplicationService {

    private final AuthUserRepository authUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final IAuthService authService;

    public LoginApplicationService(AuthUserRepository authUserRepository,
            PasswordEncoder passwordEncoder,
            IAuthService authService) {
        this.authUserRepository = authUserRepository;
        this.passwordEncoder = passwordEncoder;
        this.authService = authService;
    }

    public Optional<String> login(String userId, String rawPassword) {
        if (userId == null || rawPassword == null) {
            return Optional.empty();
        }

        Optional<AuthUser> user = authUserRepository.findByUserId(userId);
        if (user.isEmpty() || !user.get().isActive()
                || !passwordEncoder.matches(rawPassword, user.get().passwordHash())) {
            return Optional.empty();
        }

        return Optional.of(authService.createToken(user.get().userId()));
    }
}
