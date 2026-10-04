package com.dyx.market.auth;

import com.dyx.market.auth.user.AuthUserRepository;
import com.dyx.market.domain.auth.service.AuthSession;
import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.ApiResponses;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Set;

/** Identity HTTP contracts; userId remains an immutable accounting key. */
@RestController
@CrossOrigin("${app.config.cross-origin}")
@RequestMapping("/api/${app.config.api-version}/auth")
public class AuthIdentityController {
    public record Registration(String loginName,String password,String attribution) {
        public Registration(String loginName,String password){this(loginName,password,null);}
    }
    public record Access(String status,Set<String> roles,long expectedVersion) { }
    public record Profile(String userId,String loginName,String status,Set<String> roles,long sessionVersion) {
        static Profile from(AuthSession value) {
            return new Profile(value.userId(),value.loginName(),value.status(),value.roles(),value.sessionVersion());
        }
    }
    private final AuthUserRepository users;
    private final IAuthService auth;
    private final PasswordEncoder passwords;
    @Value("${app.auth.registration-enabled:false}") private boolean registrationEnabled;
    @Value("${app.auth.internal-service-token:${app.internal-rpc.token:}}") private String internalToken;

    public AuthIdentityController(AuthUserRepository users,IAuthService auth,PasswordEncoder passwords) {
        this.users=users; this.auth=auth; this.passwords=passwords;
    }
    @GetMapping("/registration")
    public Response<Map<String,Boolean>> registration() { return ApiResponses.execute(()->Map.of("enabled",registrationEnabled)); }
    @PostMapping("/register")
    public Response<Profile> register(@RequestBody Registration request) {
        return ApiResponses.execute(()->{
            if (!registrationEnabled) throw new AppException(ResponseCode.APP_TOKEN_ERROR.getCode(),"当前未开放注册");
            if (request==null||request.loginName()==null||!request.loginName().matches("[A-Za-z0-9][A-Za-z0-9_.-]{2,31}")
                    ||request.password()==null||request.password().isBlank()||request.password().length()<8||request.password().length()>128)
                throw invalid("登录名须为3–32位字母数字、点、下划线或横线；密码须为8–128字符");
            if(request.attribution()!=null&&(request.attribution().length()>2048||!request.attribution().strip().startsWith("{")))throw invalid("来源记录格式非法");
            return Profile.from(users.register(request.loginName(),passwords.encode(request.password()),request.attribution()));
        });
    }
    @GetMapping("/me")
    public Response<Profile> me(@RequestHeader(value="Authorization",required=false) String token) {
        return ApiResponses.execute(()->Profile.from(authenticated(token)));
    }
    @GetMapping("/users")
    public Response<Profile> user(@RequestHeader(value="Authorization",required=false) String token,@RequestParam String userId) {
        return ApiResponses.execute(()->{
            administrator(token);
            return Profile.from(users.session(userId).orElseThrow(()->invalid("账号不存在")));
        });
    }
    @PutMapping("/users/{userId}/access")
    public Response<Profile> access(@RequestHeader(value="Authorization",required=false) String token,@PathVariable String userId,@RequestBody Access request) {
        return ApiResponses.execute(()->{
            AuthSession operator=administrator(token);
            if(request==null) throw invalid("账号访问规则不能为空");
            return Profile.from(users.updateAccess(operator.userId(),userId,request.status(),request.roles(),request.expectedVersion(),operator.sessionVersion()));
        });
    }
    @GetMapping("/internal/session")
    public Response<AuthSession> internalSession(@RequestHeader(value="X-Auth-Internal-Token",required=false) String token,@RequestParam String userId) {
        return ApiResponses.execute(()->{
            if(internalToken==null||internalToken.isBlank()||token==null||!MessageDigest.isEqual(
                    internalToken.getBytes(StandardCharsets.UTF_8),token.getBytes(StandardCharsets.UTF_8)))
                throw new AppException(ResponseCode.APP_TOKEN_ERROR.getCode(),"内部认证令牌无效");
            if(userId==null||userId.isBlank()||userId.length()>64) throw invalid("用户编号非法");
            return users.session(userId).orElse(null);
        });
    }
    private AuthSession authenticated(String token) {
        AuthSession session=auth.authenticatedSession(token);
        if(session==null) throw new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(),"登录已失效，请重新登录");
        return session;
    }
    private AuthSession administrator(String token) {
        AuthSession session=authenticated(token);
        if(!session.hasRole("ADMIN")) throw new AppException(ResponseCode.APP_TOKEN_ERROR.getCode(),"需要管理员角色");
        return session;
    }
    private static AppException invalid(String message) { return new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(),message); }
}
