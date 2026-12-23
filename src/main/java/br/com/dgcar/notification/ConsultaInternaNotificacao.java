package br.com.dgcar.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.Executors;

/** Consulta interna sem dados de destinatário ou conteúdo. */
public final class ConsultaInternaNotificacao implements AutoCloseable {
 private static final ObjectMapper JSON=new ObjectMapper();
 private final HttpServer server;private final java.util.concurrent.ExecutorService executor;
 private ConsultaInternaNotificacao(HttpServer server,java.util.concurrent.ExecutorService executor){this.server=server;this.executor=executor;}
 public static ConsultaInternaNotificacao iniciar(NotificacaoRepository repo,String bind,int porta,String segredo)throws IOException{
  java.util.Objects.requireNonNull(repo);if(!java.util.Set.of("127.0.0.1","0.0.0.0").contains(bind)||porta<0||porta>65535||segredo==null||!segredo.matches("[A-Za-z0-9_-]{32,256}"))throw new IllegalArgumentException("Configuração interna inválida");
  var servidor=HttpServer.create(new InetSocketAddress(InetAddress.getByName(bind),porta),16);var executor=Executors.newFixedThreadPool(2);servidor.setExecutor(executor);
  servidor.createContext("/interno/v1/notificacoes/",e->{try(e){
   var tokens=e.getRequestHeaders().get("X-DGCar-Service-Token");if(tokens==null||tokens.size()!=1||!MessageDigest.isEqual(segredo.getBytes(StandardCharsets.UTF_8),tokens.get(0).getBytes(StandardCharsets.UTF_8))){responder(e,401,"{}");return;}
   if(!"GET".equals(e.getRequestMethod())){e.getResponseHeaders().set("Allow","GET");responder(e,405,"{}");return;}
   try{String texto=e.getRequestURI().getRawPath().substring("/interno/v1/notificacoes/".length());if(e.getRequestURI().getRawQuery()!=null)throw new IllegalArgumentException();UUID id=UUID.fromString(texto);if(!id.toString().equals(texto))throw new IllegalArgumentException();var n=repo.consultarEntrega(id);if(n==null){responder(e,404,"{}");return;}
    var saida=JSON.createObjectNode().put("mensagemId",id.toString()).put("notificacaoId",n.notificacaoId().toString()).put("osId",n.osId().toString()).put("statusSolicitacao",n.statusSolicitacao()).put("tentativas",n.tentativas());if(n.statusEntrega()==null)saida.putNull("statusEntrega");else saida.put("statusEntrega",n.statusEntrega());if(n.enviadaEm()==null)saida.putNull("enviadaEm");else saida.put("enviadaEm",n.enviadaEm().toString());responder(e,200,saida.toString());
   }catch(IllegalArgumentException ex){responder(e,400,"{}");}catch(SQLException ex){responder(e,503,"{}");}
  }});servidor.start();return new ConsultaInternaNotificacao(servidor,executor);
 }
 private static void responder(com.sun.net.httpserver.HttpExchange e,int codigo,String corpo)throws IOException{byte[] b=corpo.getBytes(StandardCharsets.UTF_8);e.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");e.getResponseHeaders().set("Cache-Control","no-store");e.sendResponseHeaders(codigo,b.length);try(var out=e.getResponseBody()){out.write(b);}}
 public int porta(){return server.getAddress().getPort();}
 @Override public void close(){server.stop(0);executor.shutdownNow();}
}
