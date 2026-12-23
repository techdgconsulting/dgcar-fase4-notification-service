package br.com.dgcar.notification;

import com.rabbitmq.client.ConnectionFactory;
import java.time.Clock;
import java.util.Objects;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;

/** Inicializa dependências e mantém os ciclos de consumo e entrega independentes. */
public final class NotificationRuntime implements AutoCloseable {
    private final Thread consumidor, entregas, contatos;
    private NotificationRuntime(Thread consumidor, Thread entregas, Thread contatos) { this.consumidor = consumidor; this.entregas = entregas; this.contatos=contatos; }

    public static NotificationRuntime iniciar(DataSource banco, ConnectionFactory rabbit, NotificacaoRepository.Entregador entregador,
                                              int limiteTentativas, long esperaMs, Clock clock, Consumer<Exception> falhas) throws Exception {
        return iniciar(banco,rabbit,entregador,limiteTentativas,esperaMs,clock,falhas,null);
    }
    public static NotificationRuntime iniciar(DataSource banco, ConnectionFactory rabbit, NotificacaoRepository.Entregador entregador,
                                              int limiteTentativas, long esperaMs, Clock clock, Consumer<Exception> falhas, NotificacaoRepository.ConsultaContato consulta) throws Exception {
        return iniciar(banco,rabbit,entregador,limiteTentativas,esperaMs,clock,falhas,consulta,new LinkAcompanhamento(null));
    }
    public static NotificationRuntime iniciar(DataSource banco, ConnectionFactory rabbit, NotificacaoRepository.Entregador entregador,
                                              int limiteTentativas, long esperaMs, Clock clock, Consumer<Exception> falhas, NotificacaoRepository.ConsultaContato consulta,LinkAcompanhamento link) throws Exception {
        Objects.requireNonNull(banco); Objects.requireNonNull(rabbit); Objects.requireNonNull(entregador); Objects.requireNonNull(clock); Objects.requireNonNull(falhas);
        if (esperaMs <= 0 || esperaMs > 60000) throw new IllegalArgumentException("Intervalo inválido");
        var repo = new NotificacaoRepository(banco, limiteTentativas,link);
        Flyway.configure().dataSource(banco).load().migrate();
        try (var conexao = rabbit.newConnection(); var canal = conexao.createChannel()) { ConsumidorNotificacaoRabbit.declarar(canal); }
        var entrada = new ConsumidorNotificacaoRabbit(rabbit, repo, clock, 5000);
        var consumidor = new Thread(() -> ciclo(() -> entrada.consumirUm(), esperaMs, falhas), "notification-consumidor");
        var entregas = new Thread(() -> ciclo(() -> repo.processarUm(entregador, clock.instant()) != NotificacaoRepository.Resultado.VAZIA, esperaMs, falhas), "notification-entregas");
        var contatos=consulta==null?null:new Thread(() -> ciclo(() -> repo.resolverContatoUm(consulta,clock.instant()),esperaMs,falhas),"notification-contatos");
        consumidor.start(); entregas.start(); if(contatos!=null)contatos.start(); return new NotificationRuntime(consumidor, entregas, contatos);
    }

    @FunctionalInterface private interface Trabalho { boolean executar() throws Exception; }
    private static void ciclo(Trabalho trabalho, long esperaMs, Consumer<Exception> falhas) {
        while (!Thread.currentThread().isInterrupted()) {
            try { if (!trabalho.executar()) Thread.sleep(esperaMs); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            catch (Exception e) {
                if (Thread.currentThread().isInterrupted()) break;
                falhas.accept(e);
                try { Thread.sleep(esperaMs); } catch (InterruptedException interrompida) { Thread.currentThread().interrupt(); }
            }
        }
    }
    public boolean ativo() { return consumidor.isAlive() && entregas.isAlive() && (contatos==null||contatos.isAlive()); }
    @Override public void close() throws InterruptedException {
        consumidor.interrupt(); entregas.interrupt(); if(contatos!=null)contatos.interrupt(); consumidor.join(15000); entregas.join(15000);if(contatos!=null)contatos.join(35000);
        if (consumidor.isAlive() || entregas.isAlive() || (contatos!=null&&contatos.isAlive())) throw new IllegalStateException("Processadores não encerraram no prazo");
    }
}
