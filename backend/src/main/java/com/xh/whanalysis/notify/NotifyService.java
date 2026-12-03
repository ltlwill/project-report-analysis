package com.xh.whanalysis.notify;

import cn.hutool.core.util.StrUtil;
import com.xh.whanalysis.auth.AuthService;
import com.xh.whanalysis.common.BizException;
import com.xh.whanalysis.notify.dto.NotifyRequest;
import com.xh.whanalysis.notify.dto.NotifyRequest.NotifyMessage;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Service
public class NotifyService {

    private static final Logger log = LoggerFactory.getLogger(NotifyService.class);
    private static final long DEFAULT_TIME_OUT_SECONDS = 15;

    private final AuthService authService;
    private final RestClient restClient;
    private final String endpoint;
    private final String authorization;

    public NotifyService(
        AuthService authService,
        @Value("${notify.endpoint:}") String endpoint,
        @Value("${notify.authorization:}") String authorization
    ) {
        this.authService = authService;
        this.endpoint = StrUtil.trim(endpoint);
        this.authorization = StrUtil.trim(authorization);
        HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(DEFAULT_TIME_OUT_SECONDS))
            .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(DEFAULT_TIME_OUT_SECONDS));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public int send(NotifyRequest request) {
        if (!authService.canNotify()) {
            throw new BizException("无发送通知权限");
        }
        if (StrUtil.isBlank(endpoint)) {
            throw new BizException("未配置通知接口地址，请联系管理员");
        }
        if (StrUtil.isBlank(authorization)) {
            throw new BizException("未配置通知接口认证信息，请联系管理员");
        }

        List<NotifyMessage> messages = request.messages().stream()
            .map(item -> new NotifyMessage(StrUtil.trim(item.empNo()), item.msg()))
            .filter(item -> StrUtil.isNotBlank(item.empNo()) && StrUtil.isNotBlank(item.msg()))
            .toList();
        if (messages.isEmpty()) {
            throw new BizException("没有可发送的通知");
        }

        post(messages);
        return messages.size();
    }

    private void post(List<NotifyMessage> messages) {
        try {
            restClient.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.AUTHORIZATION, authorization)
                .body(messages)
                .retrieve()
                .toBodilessEntity();
        } catch (RestClientResponseException e) {
            log.warn("通知接口返回异常，status={}，body={}",
                e.getStatusCode(), e.getResponseBodyAsString());
            throw new BizException("通知发送失败，请稍后重试");
        } catch (RestClientException e) {
            log.warn("通知接口调用失败：{}", e.getMessage());
            throw new BizException("通知发送失败，请稍后重试");
        }
    }
}
