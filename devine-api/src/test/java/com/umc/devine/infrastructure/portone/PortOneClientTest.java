package com.umc.devine.infrastructure.portone;

import com.sun.net.httpserver.HttpServer;
import com.umc.devine.domain.payment.exception.PaymentException;
import com.umc.devine.domain.payment.exception.code.PaymentErrorReason;
import io.portone.sdk.server.errors.PaymentNotFoundError;
import io.portone.sdk.server.errors.PaymentNotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class PortOneClientTest {

    @Test
    @DisplayName("PortOne에 없는 결제번호는 조회 장애와 구분한다")
    void getPayment_notFound() throws Exception {
        assertThat(reasonOfGetPayment(404, "{\"type\":\"PAYMENT_NOT_FOUND\"}"))
                .isEqualTo(PaymentErrorReason.PORTONE_PAYMENT_NOT_FOUND);
    }

    @Test
    @DisplayName("PortOne 인증 실패는 조회 장애로 본다")
    void getPayment_unauthorized() throws Exception {
        assertThat(reasonOfGetPayment(401, "{\"type\":\"UNAUTHORIZED\"}"))
                .isEqualTo(PaymentErrorReason.PORTONE_API_ERROR);
    }

    private static Object reasonOfGetPayment(int status, String body) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        try {
            PortOneClient client = new PortOneClient("store", "secret",
                    "http://127.0.0.1:" + server.getAddress().getPort());
            return catchThrowableOfType(PaymentException.class, () -> client.getPayment("no_such")).getReason();
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("메시지가 없는 PortOne 예외는 예외 이름을 실패 사유로 남긴다")
    void describeFailure_withoutMessage_returnsExceptionName() {
        PaymentNotFoundException exception = new PaymentNotFoundException(new PaymentNotFoundError());

        assertThat(PortOneClient.describeFailure(exception)).isEqualTo("PaymentNotFoundException");
    }

    @Test
    @DisplayName("메시지가 있으면 예외 이름과 메시지를 함께 남긴다")
    void describeFailure_withMessage_returnsNameAndMessage() {
        PaymentNotFoundException exception = new PaymentNotFoundException(new PaymentNotFoundError("결제 건이 존재하지 않습니다."));

        assertThat(PortOneClient.describeFailure(exception))
                .isEqualTo("PaymentNotFoundException: 결제 건이 존재하지 않습니다.");
    }
}
