package br.com.dgcar.notification;

import static org.junit.jupiter.api.Assertions.*;
import static br.com.dgcar.notification.NotificacaoRepository.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class ConsultaInternaNotificacaoTest {
    private static final String TOKEN = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFG";
    private static final String PREFIXO = "/interno/v1/notificacoes/";
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    private NotificacaoRepository repo;

    @BeforeEach void preparar() throws Exception {
        var banco = new PGSimpleDataSource();
        banco.setURL(POSTGRES.getJdbcUrl()); banco.setUser(POSTGRES.getUsername()); banco.setPassword(POSTGRES.getPassword());
        Flyway.configure().dataSource(banco).load().migrate();
        try (var c = banco.getConnection(); var p = c.createStatement()) {
            p.execute("TRUNCATE notification_solicitacoes_cliente,notification_inbox,notification_tentativas,notification_notificacoes");
        }
        repo = new NotificacaoRepository(banco, 3);
    }

    @Test void protegeConsultaEExpõeSomenteEstadoDaEntrega() throws Exception {
        UUID mensagem = UUID.randomUUID(); UUID notificacao = UUID.randomUUID(); UUID os = UUID.randomUUID();
        repo.registrarSolicitacaoCliente(new SolicitacaoCliente(mensagem, notificacao, "a".repeat(64), os, 7,
            Tipo.STATUS_OS, "Status", "Em diagnóstico"), Instant.parse("2026-01-01T12:00:00Z"));

        try (var server = ConsultaInternaNotificacao.iniciar(repo, "127.0.0.1", 0, TOKEN)) {
            assertEquals(401, request(server.porta(), mensagem.toString()).statusCode());
            assertEquals(401, request(server.porta(), mensagem.toString(), "incorreto").statusCode());
            var duplicado = HttpRequest.newBuilder(uri(server.porta(), mensagem.toString()))
                .header("X-DGCar-Service-Token", TOKEN).header("X-DGCar-Service-Token", TOKEN).GET().build();
            assertEquals(401, HttpClient.newHttpClient().send(duplicado, HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(405, request(server.porta(), mensagem.toString(), TOKEN, "POST").statusCode());
            assertEquals(400, request(server.porta(), "invalido", TOKEN).statusCode());
            assertEquals(400, request(server.porta(), mensagem + "?detalhe=1", TOKEN).statusCode());
            assertEquals(404, request(server.porta(), UUID.randomUUID().toString(), TOKEN).statusCode());

            var pendente = request(server.porta(), mensagem.toString(), TOKEN);
            assertEquals(200, pendente.statusCode());
            assertTrue(pendente.body().contains("\"statusSolicitacao\":\"PENDENTE\""));
            assertTrue(pendente.body().contains("\"statusEntrega\":null"));
            assertTrue(pendente.body().contains("\"enviadaEm\":null"));

            var item = new Notificacao(notificacao, os, Tipo.STATUS_OS, "cliente@example.com", "Status", "Em diagnóstico");
            repo.registrar(item, Instant.parse("2026-01-01T12:00:00Z"));
            assertEquals(Resultado.ENVIADA, repo.processarUm(n -> {}, Instant.parse("2026-01-01T12:01:00Z")));
            var enviada = request(server.porta(), mensagem.toString(), TOKEN);
            assertEquals(200, enviada.statusCode());
            assertTrue(enviada.body().contains("\"statusEntrega\":\"ENVIADA\""));
            assertTrue(enviada.body().contains("\"enviadaEm\":\"2026-01-01T12:01:00Z\""));
        }
    }

    @Test void retornaIndisponibilidadeQuandoRepositorioFalhaEValidaConfiguracao() throws Exception {
        var indisponivel = new PGSimpleDataSource() {
            @Override public Connection getConnection() throws SQLException { throw new SQLException("indisponível"); }
        };
        try (var server = ConsultaInternaNotificacao.iniciar(new NotificacaoRepository(indisponivel, 3), "0.0.0.0", 0, TOKEN)) {
            assertEquals(503, request(server.porta(), UUID.randomUUID().toString(), TOKEN).statusCode());
        }
        assertThrows(NullPointerException.class, () -> ConsultaInternaNotificacao.iniciar(null, "127.0.0.1", 0, TOKEN));
        assertThrows(IllegalArgumentException.class, () -> ConsultaInternaNotificacao.iniciar(repo, "localhost", 0, TOKEN));
        assertThrows(IllegalArgumentException.class, () -> ConsultaInternaNotificacao.iniciar(repo, "127.0.0.1", -1, TOKEN));
        assertThrows(IllegalArgumentException.class, () -> ConsultaInternaNotificacao.iniciar(repo, "127.0.0.1", 65536, TOKEN));
        assertThrows(IllegalArgumentException.class, () -> ConsultaInternaNotificacao.iniciar(repo, "127.0.0.1", 0, "curto"));
        assertThrows(IllegalArgumentException.class, () -> ConsultaInternaNotificacao.iniciar(repo, "127.0.0.1", 0, null));
    }

    private static HttpResponse<String> request(int port, String caminho, String token) throws Exception {
        return request(port, caminho, token, "GET");
    }
    private static HttpResponse<String> request(int port, String caminho, String token, String method) throws Exception {
        var builder = HttpRequest.newBuilder(uri(port, caminho)).header("X-DGCar-Service-Token", token);
        var request = "GET".equals(method) ? builder.GET().build() : builder.method(method, HttpRequest.BodyPublishers.noBody()).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
    private static HttpResponse<String> request(int port, String caminho) throws Exception {
        return HttpClient.newHttpClient().send(HttpRequest.newBuilder(uri(port, caminho)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
    private static URI uri(int port, String caminho) { return URI.create("http://127.0.0.1:" + port + PREFIXO + caminho); }
}
