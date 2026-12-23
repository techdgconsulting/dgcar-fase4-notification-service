package br.com.dgcar.notification;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.ConnectionFactory;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class ConsumidorNotificacaoRabbitTest {
    @Container static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");
    @Container static final GenericContainer<?> rabbit = new GenericContainer<>("rabbitmq:3.13-alpine")
        .withEnv("RABBITMQ_DEFAULT_USER", "testuser").withEnv("RABBITMQ_DEFAULT_PASS", "testpass")
        .withExposedPorts(5672).waitingFor(Wait.forLogMessage(".*Server startup complete.*\\n", 1));
    private final ObjectMapper json = new ObjectMapper();
    private PGSimpleDataSource db; private ConnectionFactory factory; private ConsumidorNotificacaoRabbit consumidor;

    @BeforeEach void preparar() throws Exception {
        db = new PGSimpleDataSource(); db.setURL(postgres.getJdbcUrl()); db.setUser(postgres.getUsername()); db.setPassword(postgres.getPassword());
        Flyway.configure().dataSource(db).load().migrate();
        try (var c = db.getConnection(); var p = c.createStatement()) { p.execute("TRUNCATE notification_solicitacoes_cliente,notification_inbox,notification_tentativas,notification_notificacoes"); }
        factory = new ConnectionFactory(); factory.setHost(rabbit.getHost()); factory.setPort(rabbit.getMappedPort(5672)); factory.setUsername("testuser"); factory.setPassword("testpass");
        try (var c = factory.newConnection(); var ch = c.createChannel()) { ConsumidorNotificacaoRabbit.declarar(ch); ch.queuePurge(ConsumidorNotificacaoRabbit.FILA); ch.queuePurge(ConsumidorNotificacaoRabbit.FALHAS); }
        consumidor = new ConsumidorNotificacaoRabbit(factory, new NotificacaoRepository(db, 3), Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC), 5000);
    }
    private String comando(UUID mensagem, UUID notificacao, UUID os) throws Exception {
        var n = json.createObjectNode().put("messageId", mensagem.toString()).put("type", "SolicitarNotificacao").put("version", 1)
            .put("occurredAt", "2026-01-01T00:00:00Z").put("correlationId", "corr-1").put("osId", os.toString());
        n.putObject("payload").put("notificationId", notificacao.toString()).put("tipo", "STATUS_OS")
            .put("destinatario", "cliente@example.com").put("assunto", "Status da OS").put("corpo", "conteudo privado");
        return json.writeValueAsString(n);
    }
    private void enviar(String corpo) throws Exception {
        try (var c = factory.newConnection(); var ch = c.createChannel()) {
            ch.confirmSelect(); ch.basicPublish(ConsumidorNotificacaoRabbit.EXCHANGE, ConsumidorNotificacaoRabbit.ROTA,
                new com.rabbitmq.client.AMQP.BasicProperties.Builder().deliveryMode(2).build(), corpo.getBytes(StandardCharsets.UTF_8)); ch.waitForConfirmsOrDie(5000);
        }
    }
    private long contar(String tabela) throws Exception {
        try (var c = db.getConnection(); var p = c.createStatement(); var r = p.executeQuery("SELECT count(*) FROM " + tabela)) { assertTrue(r.next()); return r.getLong(1); }
    }
    @Test void entregaEDuplicidadeSaoIdempotentesEConflitoNaoCriaNotificacao() throws Exception {
        UUID msg = UUID.randomUUID(), id = UUID.randomUUID(), os = UUID.randomUUID(); String comando = comando(msg, id, os);
        enviar(comando); enviar(comando); assertTrue(consumidor.consumirUm()); assertTrue(consumidor.consumirUm());
        assertEquals(1, contar("notification_notificacoes")); assertEquals(1, contar("notification_inbox"));
        enviar(comando(UUID.randomUUID(), id, os)); assertTrue(consumidor.consumirUm()); assertEquals(2, contar("notification_inbox"));
        enviar(comando(msg, UUID.randomUUID(), os)); assertTrue(consumidor.consumirUm());
        assertEquals(1, contar("notification_notificacoes")); assertEquals(2, contar("notification_inbox"));
        try (var c = factory.newConnection(); var ch = c.createChannel()) {
            var falha = ch.basicGet(ConsumidorNotificacaoRabbit.FALHAS, true); assertNotNull(falha);
            var resumo = new String(falha.getBody(), StandardCharsets.UTF_8);
            assertEquals("INVALIDA_OU_CONFLITANTE", json.readTree(resumo).path("motivo").asText());
            assertFalse(resumo.contains("cliente@example.com")); assertFalse(resumo.contains("conteudo privado"));
        }
        assertFalse(consumidor.consumirUm());
    }
    @Test void falhaDeBancoDeixaMensagemDisponivelParaReentrega() throws Exception {
        enviar(comando(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));
        var ruim = new PGSimpleDataSource(); ruim.setURL("jdbc:postgresql://127.0.0.1:1/indisponivel?connectTimeout=1"); ruim.setUser("teste"); ruim.setPassword("teste");
        var comFalha = new ConsumidorNotificacaoRabbit(factory, new NotificacaoRepository(ruim, 3), Clock.systemUTC(), 5000);
        assertThrows(SQLException.class, comFalha::consumirUm); assertEquals(0, contar("notification_notificacoes"));
        assertTrue(consumidor.consumirUm()); assertEquals(1, contar("notification_notificacoes")); assertEquals(1, contar("notification_inbox"));
    }
    @Test void comandoV2PersisteResolveContatoEReagendaFalhas() throws Exception {
        UUID mensagem=UUID.randomUUID(), id=UUID.randomUUID(), os=UUID.randomUUID();
        var n=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(comando(mensagem,id,os));
        n.put("version",2);var payload=(com.fasterxml.jackson.databind.node.ObjectNode)n.get("payload");payload.remove("destinatario");payload.put("clienteId",7);
        String comando=json.writeValueAsString(n);enviar(comando);enviar(comando);
        assertTrue(consumidor.consumirUm());assertTrue(consumidor.consumirUm());assertEquals(1,contar("notification_solicitacoes_cliente"));
        var repo=new NotificacaoRepository(db,3);Instant agora=Instant.parse("2026-01-01T00:00:00Z");
        assertTrue(repo.resolverContatoUm(cliente->{throw new java.io.IOException("indisponível");},agora));
        assertFalse(repo.resolverContatoUm(cliente->java.util.Optional.of(new NotificacaoRepository.Contato("Maria","novo@example.com")),agora));
        assertTrue(repo.resolverContatoUm(cliente->{assertEquals(7,cliente);return java.util.Optional.of(new NotificacaoRepository.Contato("Maria","novo@example.com"));},agora.plusSeconds(30)));
        assertEquals(1,contar("notification_notificacoes"));
        try(var c=db.getConnection();var p=c.prepareStatement("SELECT s.status,s.tentativas,n.destinatario FROM notification_solicitacoes_cliente s JOIN notification_notificacoes n ON n.id=s.notification_id WHERE s.message_id=?")){
            p.setObject(1,mensagem);try(var r=p.executeQuery()){assertTrue(r.next());assertEquals("ENCAMINHADA",r.getString(1));assertEquals(1,r.getInt(2));assertEquals("novo@example.com",r.getString(3));}
        }
        enviar(comando);assertTrue(consumidor.consumirUm());assertEquals(1,contar("notification_notificacoes"));
        n.put("messageId",UUID.randomUUID().toString());payload.put("notificationId",UUID.randomUUID().toString());enviar(json.writeValueAsString(n));assertTrue(consumidor.consumirUm());
        assertTrue(repo.resolverContatoUm(cliente->java.util.Optional.empty(),agora));
        try(var c=db.getConnection();var p=c.createStatement();var r=p.executeQuery("SELECT count(*) FROM notification_solicitacoes_cliente WHERE status='PENDENTE' AND tentativas=1")){assertTrue(r.next());assertEquals(1,r.getInt(1));}
        assertEquals(1,contar("notification_notificacoes"));
        payload.put("notificationId",id.toString());enviar(json.writeValueAsString(n));assertTrue(consumidor.consumirUm());
        try(var c=factory.newConnection();var ch=c.createChannel()){assertNotNull(ch.basicGet(ConsumidorNotificacaoRabbit.FALHAS,true));}
    }
    @Test void filaDeFalhasIndisponivelNaoDescartaOriginal() throws Exception {
        enviar("{\"messageId\":\"duplicado\",\"messageId\":\"duplicado\"}");
        try (var c = factory.newConnection(); var ch = c.createChannel()) { ch.queueDelete(ConsumidorNotificacaoRabbit.FALHAS); }
        assertThrows(java.io.IOException.class, consumidor::consumirUm);
        try (var c = factory.newConnection(); var ch = c.createChannel()) { ConsumidorNotificacaoRabbit.declarar(ch); }
        assertTrue(consumidor.consumirUm());
        try (var c = factory.newConnection(); var ch = c.createChannel()) { assertNotNull(ch.basicGet(ConsumidorNotificacaoRabbit.FALHAS, true)); }
        assertEquals(0, contar("notification_notificacoes"));
    }
    @Test void processoRecebeComandoRecuperaFalhaSmtpEEntrega() throws Exception {
        try (var smtp = new ServidorSmtpTeste()) {
            var entregador = new EntregadorSmtp("127.0.0.1", smtp.porta(), "oficina@example.com", false, null, null, 3000);
            var erros = new java.util.concurrent.CopyOnWriteArrayList<Exception>();
            try (var runtime = NotificationRuntime.iniciar(db, factory, entregador, 3, 50, Clock.systemUTC(), erros::add)) {
                assertTrue(runtime.ativo()); UUID id = UUID.randomUUID(); enviar(comando(UUID.randomUUID(), id, UUID.randomUUID()));
                aguardar(() -> estado(id).equals("PENDENTE:1"));
                try (var c = db.getConnection(); var p = c.prepareStatement("UPDATE notification_notificacoes SET proxima_tentativa=now() WHERE id=?")) { p.setObject(1, id); p.executeUpdate(); }
                aguardar(() -> estado(id).equals("ENVIADA:2"));
                assertEquals(2, smtp.quantidade()); assertTrue(erros.isEmpty(), () -> "Falhas no runtime: " + erros);
                var mensagem = new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new java.util.Properties()),
                    new java.io.ByteArrayInputStream(smtp.ultima().getBytes(StandardCharsets.UTF_8)));
                assertEquals("Status da OS", mensagem.getSubject());
                assertEquals("cliente@example.com", mensagem.getRecipients(jakarta.mail.Message.RecipientType.TO)[0].toString());
                assertTrue(mensagem.getContent().toString().contains("conteudo privado"));
            }
        }
    }
    @Test void runtimeResolveClienteEEntregaComandoV2() throws Exception {
        String segredo="0123456789abcdefghijklmnopqrstuvwxyzABCDEFG";
        var servidor=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress(java.net.InetAddress.getByName("127.0.0.1"),0),0);
        var chamadas=new java.util.concurrent.atomic.AtomicInteger();
        servidor.createContext("/interno/v1/clientes/7/contato",e->{
            if(!segredo.equals(e.getRequestHeaders().getFirst("X-DGCar-Service-Token"))){e.sendResponseHeaders(401,-1);e.close();return;}
            chamadas.incrementAndGet();byte[] resposta="{\"clienteId\":7,\"nome\":\"Maria\",\"email\":\"atual@example.com\"}".getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(200,resposta.length);try(var out=e.getResponseBody()){out.write(resposta);}
        });servidor.start();
        try(var smtp=new ServidorSmtpTeste()){
            var contato=new ConsultaContatoLocal(servidor.getAddress().getPort(),segredo,java.time.Duration.ofSeconds(3));
            var entregador=new EntregadorSmtp("127.0.0.1",smtp.porta(),"oficina@example.com",false,null,null,3000);
            var erros=new java.util.concurrent.CopyOnWriteArrayList<Exception>();
            try(var runtime=NotificationRuntime.iniciar(db,factory,entregador,3,50,Clock.systemUTC(),erros::add,contato::consultar)){
                UUID id=UUID.randomUUID();var n=(com.fasterxml.jackson.databind.node.ObjectNode)json.readTree(comando(UUID.randomUUID(),id,UUID.randomUUID()));
                n.put("version",2);var payload=(com.fasterxml.jackson.databind.node.ObjectNode)n.get("payload");payload.remove("destinatario");payload.put("clienteId",7);enviar(json.writeValueAsString(n));
                aguardar(()->estado(id).equals("PENDENTE:1"));
                try(var c=db.getConnection();var p=c.prepareStatement("UPDATE notification_notificacoes SET proxima_tentativa=now() WHERE id=?")){p.setObject(1,id);p.executeUpdate();}
                aguardar(()->estado(id).equals("ENVIADA:2"));assertTrue(chamadas.get()>0);assertTrue(erros.isEmpty(),()->"Falhas no runtime: "+erros);
                var email=new jakarta.mail.internet.MimeMessage(jakarta.mail.Session.getInstance(new java.util.Properties()),new java.io.ByteArrayInputStream(smtp.ultima().getBytes(StandardCharsets.UTF_8)));
                assertEquals("atual@example.com",email.getRecipients(jakarta.mail.Message.RecipientType.TO)[0].toString());
            }
        }finally{servidor.stop(0);}
    }
    @Test void inicializaProcessoERejeitaConfiguracaoAusente(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var cmd = new java.util.ArrayList<String>();
        cmd.add(java.nio.file.Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString());
        java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments().stream().filter(a -> a.startsWith("-javaagent:") && a.contains("jacoco")).findFirst()
            .ifPresent(a -> cmd.add(a.substring(0, a.indexOf('=')) + "=destfile=" + java.nio.file.Path.of("target", "jacoco-processo.exec").toAbsolutePath() + ",append=true"));
        cmd.add("-cp"); cmd.add(System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"))); cmd.add(NotificationProcessoTeste.class.getName());
        var saida = dir.resolve("notification.log"); var pb = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(saida.toFile());
        pb.environment().keySet().removeIf(k -> k.startsWith("NOTIFICATION_"));
        pb.environment().put("NOTIFICATION_JDBC_URL", postgres.getJdbcUrl()); pb.environment().put("NOTIFICATION_DB_USER", postgres.getUsername()); pb.environment().put("NOTIFICATION_DB_PASSWORD", postgres.getPassword());
        pb.environment().put("NOTIFICATION_RABBIT_URI", "amqp://testuser:testpass@" + rabbit.getHost() + ":" + rabbit.getMappedPort(5672));
        pb.environment().put("NOTIFICATION_SMTP_HOST", "127.0.0.1"); pb.environment().put("NOTIFICATION_SMTP_FROM", "oficina@example.com"); pb.environment().put("NOTIFICATION_SMTP_STARTTLS", "false");
        var p = pb.start();
        try { assertTrue(p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)); assertEquals(0, p.exitValue()); assertTrue(new String(java.nio.file.Files.readAllBytes(saida), StandardCharsets.ISO_8859_1).contains("Notification: consumidor e entregador iniciados")); }
        finally { if (p.isAlive()) p.destroyForcibly(); }
        pb.environment().remove("NOTIFICATION_JDBC_URL"); p = pb.start();
        try { assertTrue(p.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)); assertEquals(1, p.exitValue()); assertTrue(new String(java.nio.file.Files.readAllBytes(saida), StandardCharsets.ISO_8859_1).contains("Falha ao iniciar Notification")); }
        finally { if (p.isAlive()) p.destroyForcibly(); }
    }
    private String estado(UUID id) throws Exception {
        try (var c = db.getConnection(); var p = c.prepareStatement("SELECT status,tentativas FROM notification_notificacoes WHERE id=?")) {
            p.setObject(1, id); try (var r = p.executeQuery()) { return r.next() ? r.getString(1) + ":" + r.getInt(2) : ""; }
        }
    }
    @FunctionalInterface interface Condicao { boolean verificar() throws Exception; }
    private static void aguardar(Condicao condicao) throws Exception {
        long limite = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < limite) { if (condicao.verificar()) return; Thread.sleep(50); }
        fail("Condição não atingida dentro do prazo");
    }
}

class NotificationProcessoTeste {
    public static void main(String[] args) { NotificationApplication.main(args); System.exit(0); }
}
