package com.xh.whanalysis.auth;

import cn.dev33.satoken.stp.StpUtil;
import com.xh.whanalysis.auth.dto.LoginRequest;
import com.xh.whanalysis.auth.dto.LoginResponse;
import com.xh.whanalysis.auth.dto.UserInfo;
import com.xh.whanalysis.common.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService service;

    public AuthController(AuthService service) {
        this.service = service;
    }

    @PostMapping("/login")
    public ApiResponse<LoginResponse> login(@RequestBody @Valid LoginRequest request) {
        return ApiResponse.ok(service.login(request));
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout() {
        StpUtil.logout();
        return ApiResponse.ok(null);
    }

    @GetMapping("/me")
    public ApiResponse<UserInfo> me() {
        return ApiResponse.ok(service.currentUser());
    }

    @GetMapping("/notify-permission")
    public ApiResponse<Boolean> notifyPermission() {
        return ApiResponse.ok(service.canNotify());
    }
}
