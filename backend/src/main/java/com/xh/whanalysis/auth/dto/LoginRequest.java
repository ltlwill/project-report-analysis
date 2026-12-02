package com.xh.whanalysis.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
    @NotBlank(message = "请输入工号") String empNo,
    @NotBlank(message = "请输入密码") String password
) {
}
