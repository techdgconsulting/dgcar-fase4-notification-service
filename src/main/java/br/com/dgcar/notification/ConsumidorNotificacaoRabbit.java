package br.com.dgcar.notification;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.ConnectionFactory;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Recebe comandos; confirmação no broker ocorre somente após commit ou encaminhamento de falha confirmado. */
public final class ConsumidorNotificacaoRabbit {
    public static final String EXCHANGE = "dgcar.comandos.v1", ROTA = "notification.enviar.v1",
        FILA = "notification.enviar.comandos.v1", FALHAS = "notification.enviar.falhas.v1";
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final ConnectionFactory rabbit;
    private final NotificacaoRepository repo;
    private final Clock clock;
    private final long timeout;

    public ConsumidorNotificacaoRabbit(ConnectionFactory rabbit, NotificacaoRepository repo, Clock clock, long timeout) {
        this.rabbit = Objects.requireNonNull(rabbit); this.repo = Objects.requireNonNull(repo); this.clock = Objects.requireNonNull(clock);
        if (timeout <= 0) throw new IllegalArgumentException("Timeout inválido"); this.timeout = timeout;
    }
    public static void declarar(Channel canal) throws IOException {
        canal.exchangeDeclare(EXCHANGE, "topic", true); canal.queueDeclare(FILA, true, false, false, null);
        canal.queueDeclare(FALHAS, true, false, false, null); canal.queueBind(FILA, EXCHANGE, ROTA);
    }
    public boolean consumirUm() throws IOException, TimeoutException, SQLException, InterruptedException {
        try (var conexao = rabbit.newConnection(); var canal = conexao.createChannel()) {
            var entrega = canal.basicGet(FILA, false); if (entrega == null) return false;
            try {
                processar(entrega.getBody()); canal.basicAck(entrega.getEnvelope().getDeliveryTag(), false);
            } catch (IllegalArgumentException e) {
                canal.confirmSelect(); var devolvida = new AtomicBoolean();
                canal.addReturnListener((codigo, texto, exchange, chave, propriedades, corpo) -> devolvida.set(true));
                byte[] resumo = JSON.writeValueAsBytes(java.util.Map.of("motivo", "INVALIDA_OU_CONFLITANTE", "tamanhoBytes", entrega.getBody().length));
                canal.basicPublish("", FALHAS, true, new AMQP.BasicProperties.Builder().contentType("application/json").deliveryMode(2).build(), resumo);
                canal.waitForConfirmsOrDie(timeout); if (devolvida.get()) throw new IOException("Fila de falhas indisponível");
                canal.basicAck(entrega.getEnvelope().getDeliveryTag(), false);
            }
            return true;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw e; }
    }

    void processar(byte[] corpo) throws SQLException {
        if (corpo == null || corpo.length == 0 || corpo.length > 65536) throw new IllegalArgumentException("Mensagem inválida");
        try {
            JsonNode n = JSON.readTree(corpo);
            if (n == null || !n.isObject() || !"SolicitarNotificacao".equals(texto(n, "type")) || !n.path("version").isIntegralNumber() || !n.path("version").canConvertToInt() || (n.path("version").intValue() != 1 && n.path("version").intValue() != 2))
                throw new IllegalArgumentException("Tipo ou versão inválidos");
            UUID mensagem = UUID.fromString(texto(n, "messageId")); UUID os = UUID.fromString(texto(n, "osId"));
            Instant ocorrido = Instant.parse(texto(n, "occurredAt")); String correlacao = texto(n, "correlationId");
            if (correlacao.length() > 128) throw new IllegalArgumentException("Correlação inválida");
            var p = n.path("payload"); UUID id = UUID.fromString(texto(p, "notificationId"));
            if(n.path("version").intValue()==2){
                if(!p.path("clienteId").isIntegralNumber()||!p.path("clienteId").canConvertToLong()||p.path("clienteId").longValue()<=0||p.has("destinatario"))throw new IllegalArgumentException("Cliente inválido");
                long cliente=p.path("clienteId").longValue();var tipo=NotificacaoRepository.Tipo.valueOf(texto(p,"tipo"));String assunto=texto(p,"assunto"),conteudo=texto(p,"corpo");
                byte[] semantica=JSON.writeValueAsBytes(List.of("SolicitarNotificacao",2,ocorrido.toString(),correlacao,os.toString(),id.toString(),cliente,tipo.name(),assunto,conteudo));
                String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(semantica));
                repo.registrarSolicitacaoCliente(new NotificacaoRepository.SolicitacaoCliente(mensagem,id,digest,os,cliente,tipo,assunto,conteudo),clock.instant());return;
            }
            var notificacao = new NotificacaoRepository.Notificacao(id, os, NotificacaoRepository.Tipo.valueOf(texto(p, "tipo")), texto(p, "destinatario"), texto(p, "assunto"), texto(p, "corpo"));
            byte[] semantica = JSON.writeValueAsBytes(List.of("SolicitarNotificacao", 1, ocorrido.toString(), correlacao, os.toString(), id.toString(), notificacao.tipo().name(), notificacao.destinatario(), notificacao.assunto(), notificacao.corpo()));
            String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(semantica));
            repo.registrarMensagem(mensagem, digest, correlacao, ocorrido, notificacao, clock.instant());
        } catch (SQLException e) { throw e; }
        catch (IllegalArgumentException e) { throw e; }
        catch (IOException | NoSuchAlgorithmException | java.time.DateTimeException e) { throw new IllegalArgumentException("Mensagem inválida", e); }
    }
    private static String texto(JsonNode n, String campo) {
        if (n == null || !n.path(campo).isTextual() || n.path(campo).textValue().isBlank()) throw new IllegalArgumentException("Campo inválido: " + campo);
        return n.path(campo).textValue();
    }
}
