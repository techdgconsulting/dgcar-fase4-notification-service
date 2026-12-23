package br.com.dgcar.notification;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/** Servidor local de teste: falha a primeira entrega e aceita a segunda. */
final class ServidorSmtpTeste implements AutoCloseable {
    private final ServerSocket servidor;
    private final Thread thread;
    private final AtomicInteger quantidade = new AtomicInteger();
    private volatile String ultima;
    ServidorSmtpTeste() throws Exception {
        servidor = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
        thread = new Thread(this::executar, "smtp-teste"); thread.setDaemon(true); thread.start();
    }
    int porta() { return servidor.getLocalPort(); }
    int quantidade() { return quantidade.get(); }
    String ultima() { return ultima; }
    private void executar() {
        while (!servidor.isClosed()) {
            try (var socket = servidor.accept()) {
                socket.setSoTimeout(5000);
                var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                var out = new PrintWriter(socket.getOutputStream(), true, StandardCharsets.UTF_8);
                resposta(out, "220 localhost SMTP"); String linha;
                while ((linha = in.readLine()) != null) {
                    String comando = linha.toUpperCase(java.util.Locale.ROOT);
                    if (comando.startsWith("EHLO") || comando.startsWith("HELO")) resposta(out, "250 localhost");
                    else if (comando.startsWith("MAIL FROM") || comando.startsWith("RCPT TO") || comando.startsWith("RSET")) resposta(out, "250 OK");
                    else if (comando.equals("DATA")) {
                        resposta(out, "354 Envie a mensagem"); var dados = new StringBuilder();
                        while ((linha = in.readLine()) != null && !linha.equals(".")) dados.append(linha.startsWith("..") ? linha.substring(1) : linha).append("\r\n");
                        ultima = dados.toString(); int tentativa = quantidade.incrementAndGet(); resposta(out, tentativa == 1 ? "451 Falha temporaria" : "250 Aceita");
                    } else if (comando.equals("QUIT")) { resposta(out, "221 Ate logo"); break; }
                    else resposta(out, "250 OK");
                }
            } catch (java.io.IOException e) { if (!servidor.isClosed()) throw new IllegalStateException(e); }
        }
    }
    private static void resposta(PrintWriter out, String texto) { out.print(texto + "\r\n"); out.flush(); }
    @Override public void close() throws Exception { servidor.close(); thread.join(5000); }
}
