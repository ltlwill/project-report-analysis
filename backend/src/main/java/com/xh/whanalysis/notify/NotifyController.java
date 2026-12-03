package com.xh.whanalysis.notify;

import com.xh.whanalysis.common.ApiResponse;
import com.xh.whanalysis.notify.dto.NotifyRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/notify")
public class NotifyController {

    private final NotifyService service;

    public NotifyController(NotifyService service) {
        this.service = service;
    }

    @PostMapping("/send")
    public ApiResponse<Integer> send(@RequestBody @Valid NotifyRequest request) {
        return ApiResponse.ok(service.send(request));
    }
}
