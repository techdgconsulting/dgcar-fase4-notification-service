package br.com.dgcar.notification;

import static org.junit.jupiter.api.Assertions.*;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ConsultaContatoLocalTest {
    @Test void consultaProtegidaDistingueContatoAusenteEIndisponibilidade() throws Exception {
        String segredo = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFG";
        var resposta = new AtomicReference<>("{\"clienteId\":7,\"nome\":\"Maria\",\"email\":\"pessoa@exemplo.com\"}");
        var status = new java.util.concurrent.atomic.AtomicInteger(200);
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/interno/v1/clientes/7/contato", e -> {
            assertEquals(segredo, e.getRequestHeaders().getFirst("X-DGCar-Service-Token"));
            byte[] bytes = resposta.get().getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(status.get(), bytes.length); try (var corpo = e.getResponseBody()) { corpo.write(bytes); }
        });
        server.start();
        try {
            var cliente = new ConsultaContatoLocal("http://localhost:"+server.getAddress().getPort(), segredo, Duration.ofSeconds(3));
            assertEquals(new NotificacaoRepository.Contato("Maria","pessoa@exemplo.com"), cliente.consultar(7).orElseThrow());
            resposta.set("{\"clienteId\":7,\"nome\":\"Maria\",\"email\":null}"); assertThrows(IOException.class, () -> cliente.consultar(7));
            for (String invalida : java.util.List.of("{}", "{\"clienteId\":8,\"nome\":null,\"email\":null}", "{\"clienteId\":7,\"nome\":\"Maria\",\"email\":\"\"}", "{\"clienteId\":7,\"email\":null}", "{\"clienteId\":7,\"nome\":\"\",\"email\":null}", "{\"clienteId\":7,\"nome\":null,\"email\":null,\"x\":1}", " ".repeat(8193))) {
                resposta.set(invalida); assertThrows(IOException.class, () -> cliente.consultar(7));
            }
            status.set(503); assertThrows(IOException.class, () -> cliente.consultar(7));
            assertThrows(IllegalArgumentException.class, () -> cliente.consultar(0));
        } finally { server.stop(0); }
        assertThrows(IllegalArgumentException.class, () -> new ConsultaContatoLocal(0, segredo, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new ConsultaContatoLocal(8083, "curto", Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> new ConsultaContatoLocal(8083, segredo, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new ConsultaContatoLocal("http://user@customer/path", segredo, Duration.ofSeconds(1)));
    }
}
