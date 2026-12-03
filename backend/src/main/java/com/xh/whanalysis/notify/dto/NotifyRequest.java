package com.xh.whanalysis.notify.dto;

import jakarta.validation.constraints.NotEmpty;
import java.util.List;

public record NotifyRequest(
    @NotEmpty(message = "发送内容不能为空") List<NotifyMessage> messages
) {
    public record NotifyMessage(String empNo, String msg) {
    }
}
