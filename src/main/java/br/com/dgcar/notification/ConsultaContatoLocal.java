package br.com.dgcar.notification;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/** Cliente local para o contato atual mantido pelo Customer. */
public final class ConsultaContatoLocal {
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final URI base;
    private final String segredo;
    private final Duration timeout;
    private final HttpClient http;

    public ConsultaContatoLocal(int porta, String segredo, Duration timeout) {
        this(enderecoLocal(porta),segredo,timeout);
    }
    private static String enderecoLocal(int porta) {
        if (porta < 1 || porta > 65535) throw new IllegalArgumentException("Porta inválida");
        return "http://127.0.0.1:"+porta;
    }
    public ConsultaContatoLocal(String endereco, String segredo, Duration timeout) {
        URI uri=URI.create(endereco);
        if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) || uri.getHost()==null || uri.getPort()==0 || uri.getPort()>65535 || uri.getRawUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null || !(uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath())) || segredo == null || !segredo.matches("[A-Za-z0-9_-]{32,256}") || timeout == null || timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofSeconds(30)) > 0)
            throw new IllegalArgumentException("Configuração de contato inválida");
        this.base = uri; this.segredo = segredo; this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).proxy(java.net.ProxySelector.of(null)).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    /** O Customer deve informar e-mail; resposta sem contato é falha de contrato. */
    public Optional<NotificacaoRepository.Contato> consultar(long clienteId) throws IOException, InterruptedException {
        if (clienteId <= 0) throw new IllegalArgumentException("Cliente inválido");
        var uri = base.resolve("/interno/v1/clientes/" + clienteId + "/contato");
        var pedido = HttpRequest.newBuilder(uri).timeout(timeout).header("X-DGCar-Service-Token", segredo).GET().build();
        HttpResponse<byte[]> resposta;
        try { resposta = http.send(pedido, HttpResponse.BodyHandlers.ofByteArray()); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw e; }
        {
            if (resposta.statusCode() != 200) throw new IOException("Consulta de contato indisponível: HTTP " + resposta.statusCode());
            byte[] bytes = resposta.body();
            if (bytes.length > 8192) throw new IOException("Resposta de contato inválida");
            var json = JSON.readTree(bytes);
            if (json == null || !json.isObject() || json.size() != 3 || !json.path("clienteId").isIntegralNumber() || !json.path("clienteId").canConvertToLong() || json.path("clienteId").longValue() != clienteId || !json.has("nome") || !json.has("email"))
                throw new IOException("Resposta de contato inválida");
            var nome=json.get("nome");if(!nome.isNull()&&(!nome.isTextual()||nome.textValue().isBlank()||nome.textValue().length()>200))throw new IOException("Resposta de contato inválida");
            var email = json.get("email");
            if (email.isNull()) throw new IOException("Contato obrigatório ausente");
            if (!email.isTextual() || email.textValue().isBlank() || email.textValue().length() > 100) throw new IOException("Resposta de contato inválida");
            return Optional.of(new NotificacaoRepository.Contato(nome.isNull()?null:nome.textValue(),email.textValue()));
        }
    }
}
