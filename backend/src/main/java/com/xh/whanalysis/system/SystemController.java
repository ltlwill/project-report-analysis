package com.xh.whanalysis.system;

import com.xh.whanalysis.common.ApiResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/system")
public class SystemController {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbcTemplate;

    public SystemController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/ping")
    public ApiResponse<Map<String, Object>> ping() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("app", "wh-analysis");
        body.put("status", "UP");
        body.put("time", LocalDateTime.now().format(TIME_FORMAT));
        body.put("javaVersion", System.getProperty("java.version"));
        return ApiResponse.ok(body);
    }

    @GetMapping("/db-check")
    public ApiResponse<Map<String, Object>> dbCheck() {
        Map<String, Object> body = new LinkedHashMap<>();
        try {
            jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            body.put("ok", true);
            body.put("message", "数据库连接正常");
        } catch (Exception e) {
            body.put("ok", false);
            body.put("message", "数据库连接失败：" + rootMessage(e));
        }
        return ApiResponse.ok(body);
    }

    private String rootMessage(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        return message == null ? cause.getClass().getSimpleName() : message;
    }
}
