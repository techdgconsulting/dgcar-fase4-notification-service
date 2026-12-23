package br.com.dgcar.notification;

import static org.junit.jupiter.api.Assertions.*;
import static br.com.dgcar.notification.NotificacaoRepository.*;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class NotificacaoRepositoryTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    private static final Instant AGORA = Instant.parse("2026-01-01T12:00:00Z");
    private PGSimpleDataSource banco;
    private NotificacaoRepository repo;

    @BeforeEach void preparar() throws Exception {
        banco = new PGSimpleDataSource(); banco.setURL(postgres.getJdbcUrl()); banco.setUser(postgres.getUsername()); banco.setPassword(postgres.getPassword());
        Flyway.configure().dataSource(banco).load().migrate();
        try (var c = banco.getConnection(); var p = c.createStatement()) { p.execute("TRUNCATE notification_inbox,notification_tentativas,notification_notificacoes"); }
        repo = new NotificacaoRepository(banco, 3);
    }
    private Notificacao nova() { return new Notificacao(UUID.randomUUID(), UUID.randomUUID(), Tipo.STATUS_OS, "cliente@example.com", "Status", "Sua OS foi atualizada"); }

    @Test void registroIdempotenteRejeitaConteudoDivergente() throws Exception {
        var n = nova(); assertTrue(repo.registrar(n, AGORA)); assertFalse(repo.registrar(n, AGORA.plusSeconds(1)));
        assertThrows(Conflito.class, () -> repo.registrar(new Notificacao(n.id(), n.osId(), n.tipo(), n.destinatario(), n.assunto(), "outro corpo"), AGORA));
        try (var c = banco.getConnection(); var p = c.createStatement(); var r = p.executeQuery("SELECT count(*) FROM notification_notificacoes")) { assertTrue(r.next()); assertEquals(1, r.getInt(1)); }
    }

    @Test void reagendaFalhaRegistraHistoricoEEntregaNaSegundaTentativa() throws Exception {
        var n = nova(); repo.registrar(n, AGORA);
        assertEquals(Resultado.REAGENDADA, repo.processarUm(x -> { throw new IOException("segredo que não deve ser persistido"); }, AGORA));
        assertEquals(Resultado.VAZIA, repo.processarUm(x -> fail("tentativa antecipada"), AGORA.plusSeconds(29)));
        assertEquals(Resultado.ENVIADA, repo.processarUm(x -> assertEquals(n, x), AGORA.plusSeconds(30)));
        assertEquals(Resultado.VAZIA, repo.processarUm(x -> fail("duplicada"), AGORA.plusSeconds(100)));
        try (var c = banco.getConnection(); var p = c.prepareStatement("SELECT status,tentativas,enviada_em,(SELECT string_agg(resultado,',' ORDER BY numero) FROM notification_tentativas WHERE notificacao_id=?) FROM notification_notificacoes WHERE id=?")) {
            p.setObject(1, n.id()); p.setObject(2, n.id()); try (var r = p.executeQuery()) { assertTrue(r.next()); assertEquals("ENVIADA", r.getString(1)); assertEquals(2, r.getInt(2)); assertNotNull(r.getTimestamp(3)); assertEquals("FALHA,ENVIO", r.getString(4)); }
        }
    }

    @Test void interrompeNovasTentativasAoAtingirLimite() throws Exception {
        var n = nova(); repo.registrar(n, AGORA); Entregador falha = x -> { throw new IOException(); };
        assertEquals(Resultado.REAGENDADA, repo.processarUm(falha, AGORA));
        assertEquals(Resultado.REAGENDADA, repo.processarUm(falha, AGORA.plusSeconds(30)));
        assertEquals(Resultado.FALHOU, repo.processarUm(falha, AGORA.plusSeconds(90)));
        assertEquals(Resultado.VAZIA, repo.processarUm(falha, AGORA.plusSeconds(9999)));
        try (var c = banco.getConnection(); var p = c.createStatement(); var r = p.executeQuery("SELECT status,tentativas FROM notification_notificacoes")) { assertTrue(r.next()); assertEquals("FALHOU", r.getString(1)); assertEquals(3, r.getInt(2)); }
    }

    @Test void processamentoConcorrenteNaoEnviaAMesmaNotificacaoSimultaneamente() throws Exception {
        repo.registrar(nova(), AGORA); var inicio = new CountDownLatch(1); var liberar = new CountDownLatch(1); var pool = Executors.newSingleThreadExecutor();
        try {
            var primeiro = pool.submit(() -> repo.processarUm(n -> { inicio.countDown(); if (!liberar.await(10, TimeUnit.SECONDS)) throw new IOException("timeout"); }, AGORA));
            assertTrue(inicio.await(10, TimeUnit.SECONDS));
            assertEquals(Resultado.VAZIA, repo.processarUm(n -> fail("entrega concorrente"), AGORA));
            liberar.countDown(); assertEquals(Resultado.ENVIADA, primeiro.get(10, TimeUnit.SECONDS));
        } finally { liberar.countDown(); pool.shutdownNow(); }
    }

    @Test void interromperEnvioFazRollbackEPreservaInterrupcao() throws Exception {
        repo.registrar(nova(), AGORA);
        try {
            assertThrows(java.sql.SQLException.class, () -> repo.processarUm(n -> { throw new InterruptedException(); }, AGORA));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally { Thread.interrupted(); }
        assertEquals(Resultado.ENVIADA, repo.processarUm(n -> {}, AGORA));
    }

    @Test void validaConfiguracaoEConteudo() {
        assertThrows(IllegalArgumentException.class, () -> new NotificacaoRepository(banco, 0));
        assertThrows(IllegalArgumentException.class, () -> new NotificacaoRepository(banco, 101));
        var n = nova();
        assertThrows(IllegalArgumentException.class, () -> new Notificacao(n.id(), n.osId(), n.tipo(), "endereço inválido", "a", "b"));
        assertThrows(IllegalArgumentException.class, () -> new Notificacao(n.id(), n.osId(), n.tipo(), "a@example.com", "assunto\ninjetado", "b"));
        assertThrows(IllegalArgumentException.class, () -> new Notificacao(n.id(), n.osId(), n.tipo(), "a@example.com", "a", " "));
    }
}
