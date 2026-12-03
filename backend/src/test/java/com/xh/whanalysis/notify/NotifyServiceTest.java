package com.xh.whanalysis.notify;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sun.net.httpserver.HttpServer;
import com.xh.whanalysis.auth.AuthService;
import com.xh.whanalysis.common.BizException;
import com.xh.whanalysis.notify.dto.NotifyRequest;
import com.xh.whanalysis.notify.dto.NotifyRequest.NotifyMessage;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class NotifyServiceTest {

    @Test
    void forwardsMessagesWithAuthorization() throws Exception {
        AtomicReference<String> receivedBody = new AtomicReference<>();
        AtomicReference<String> receivedAuth = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/send", exchange -> {
            receivedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            receivedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            AuthService auth = mock(AuthService.class);
            when(auth.canNotify()).thenReturn(true);
            NotifyService service = new NotifyService(auth,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/send", "Bearer test-token");
            String msg = "工时填报异常通知：\n周辉，您2026-08月工时填报存在异常情况，请及时检查处理!"
                + "<a href=\"https://499323j1m5.vicp.fun/project-mgr/#/timesheet\">去处理</a>"
                + "\n缺填2天：2026-08-18,2026-08-19";

            int count = service.send(new NotifyRequest(List.of(new NotifyMessage("XH1", msg))));

            assertEquals(1, count);
            assertEquals("Bearer test-token", receivedAuth.get());
            assertTrue(receivedBody.get().contains("\"empNo\":\"XH1\""));
            assertTrue(receivedBody.get().contains("缺填2天：2026-08-18,2026-08-19"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsWhenEndpointNotConfigured() {
        AuthService auth = mock(AuthService.class);
        when(auth.canNotify()).thenReturn(true);
        NotifyService service = new NotifyService(auth, "", "Bearer test-token");

        BizException error = assertThrows(BizException.class, () -> service.send(
            new NotifyRequest(List.of(new NotifyMessage("XH1", "msg")))));

        assertEquals("未配置通知接口地址，请联系管理员", error.getMessage());
    }

    @Test
    void rejectsWhenNotPermitted() {
        AuthService auth = mock(AuthService.class);
        when(auth.canNotify()).thenReturn(false);
        NotifyService service = new NotifyService(auth, "http://127.0.0.1:1/send", "Bearer test-token");

        BizException error = assertThrows(BizException.class, () -> service.send(
            new NotifyRequest(List.of(new NotifyMessage("XH1", "msg")))));

        assertEquals("无发送通知权限", error.getMessage());
    }
}
