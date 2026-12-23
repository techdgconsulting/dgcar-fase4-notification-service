package br.com.dgcar.notification;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named="dgcar.notification.ambiente",matches="true")
@Testcontainers
class LinkAmbienteExistenteTest {
 @Container static final PostgreSQLContainer<?> POSTGRES=new PostgreSQLContainer<>("postgres:16-alpine");
 @Test void linkEPersistenciaRespeitamReentrega()throws Exception{
  String schema="teste_"+UUID.randomUUID().toString().replace("-","");var admin=fonte(null);
  try(var c=admin.getConnection();var q=c.createStatement()){q.execute("CREATE SCHEMA "+schema);}
  try{
   var db=fonte(schema);Flyway.configure().dataSource(db).schemas(schema).defaultSchema(schema).load().migrate();
   var repo=new NotificacaoRepository(db,3,new LinkAcompanhamento("https://oficina.example"));var agora=Instant.parse("2026-01-01T00:00:00Z");
   var solicitacao=new NotificacaoRepository.SolicitacaoCliente(UUID.randomUUID(),UUID.randomUUID(),"a".repeat(64),UUID.randomUUID(),1,NotificacaoRepository.Tipo.STATUS_OS,"Status","A ordem OS-2026-00012 foi entregue.");
   repo.registrarSolicitacaoCliente(solicitacao,agora);repo.registrarSolicitacaoCliente(solicitacao,agora);
   String segredo="s".repeat(40);try(var api=ConsultaInternaNotificacao.iniciar(repo,"127.0.0.1",0,segredo)){
   var http=java.net.http.HttpClient.newHttpClient();String url="http://127.0.0.1:"+api.porta()+"/interno/v1/notificacoes/"+solicitacao.mensagemId();assertEquals(401,get(http,url,null).statusCode());assertEquals(401,get(http,url,"x".repeat(40)).statusCode());assertEquals(404,get(http,url.replace(solicitacao.mensagemId().toString(),UUID.randomUUID().toString()),segredo).statusCode());assertEquals(400,get(http,url+"?x=1",segredo).statusCode());var inicial=get(http,url,segredo);assertEquals(200,inicial.statusCode());assertEquals("no-store",inicial.headers().firstValue("Cache-Control").orElse(""));assertFalse(inicial.body().contains("cliente@example.invalid"));assertFalse(inicial.body().contains(solicitacao.corpo()));var json=new com.fasterxml.jackson.databind.ObjectMapper();assertEquals("PENDENTE",json.readTree(inicial.body()).path("statusSolicitacao").asText());assertTrue(json.readTree(inicial.body()).path("statusEntrega").isNull());
   assertTrue(repo.resolverContatoUm(id->Optional.of(new NotificacaoRepository.Contato("Cliente","cliente@example.invalid")),agora));
   var pendente=json.readTree(get(http,url,segredo).body());assertEquals("ENCAMINHADA",pendente.path("statusSolicitacao").asText());assertEquals("PENDENTE",pendente.path("statusEntrega").asText());
   var enviado=new java.util.concurrent.atomic.AtomicReference<NotificacaoRepository.Notificacao>();
   assertEquals(NotificacaoRepository.Resultado.ENVIADA,repo.processarUm(n->enviado.set(n),agora));
   var entregue=json.readTree(get(http,url,segredo).body());assertEquals("ENVIADA",entregue.path("statusEntrega").asText());assertEquals(1,entregue.path("tentativas").asInt());assertEquals(agora,Instant.parse(entregue.path("enviadaEm").asText()));
   assertTrue(enviado.get().corpo().contains("https://oficina.example/v1/ordens/numero/OS-2026-00012/status"));
   repo.registrarSolicitacaoCliente(solicitacao,agora);assertFalse(repo.resolverContatoUm(id->Optional.of(new NotificacaoRepository.Contato("Cliente","cliente@example.invalid")),agora));
   assertEquals(NotificacaoRepository.Resultado.VAZIA,repo.processarUm(n->fail("Entrega duplicada"),agora));
   var falha=new NotificacaoRepository.SolicitacaoCliente(UUID.randomUUID(),UUID.randomUUID(),"b".repeat(64),UUID.randomUUID(),1,NotificacaoRepository.Tipo.ORCAMENTO,"Orçamento","Conteúdo confidencial");repo.registrarSolicitacaoCliente(falha,agora);assertTrue(repo.resolverContatoUm(id->Optional.of(new NotificacaoRepository.Contato("Cliente","cliente@example.invalid")),agora));NotificacaoRepository.Entregador indisponivel=n->{throw new java.io.IOException();};assertEquals(NotificacaoRepository.Resultado.REAGENDADA,repo.processarUm(indisponivel,agora));assertEquals(NotificacaoRepository.Resultado.REAGENDADA,repo.processarUm(indisponivel,agora.plusSeconds(60)));assertEquals(NotificacaoRepository.Resultado.FALHOU,repo.processarUm(indisponivel,agora.plusSeconds(180)));var falhou=get(http,url.replace(solicitacao.mensagemId().toString(),falha.mensagemId().toString()),segredo);assertEquals(200,falhou.statusCode());assertFalse(falhou.body().contains("Conteúdo confidencial"));assertEquals("FALHOU",json.readTree(falhou.body()).path("statusEntrega").asText());assertEquals(3,json.readTree(falhou.body()).path("tentativas").asInt());
   }
  }finally{try(var c=admin.getConnection();var q=c.createStatement()){q.execute("DROP SCHEMA "+schema+" CASCADE");}}
 }
 private static java.net.http.HttpResponse<String> get(java.net.http.HttpClient http,String url,String token)throws Exception{var b=java.net.http.HttpRequest.newBuilder(java.net.URI.create(url)).GET();if(token!=null)b.header("X-DGCar-Service-Token",token);return http.send(b.build(),java.net.http.HttpResponse.BodyHandlers.ofString());}
 private static PGSimpleDataSource fonte(String schema){var d=new PGSimpleDataSource();d.setURL(POSTGRES.getJdbcUrl());d.setUser(POSTGRES.getUsername());d.setPassword(POSTGRES.getPassword());if(schema!=null)d.setCurrentSchema(schema);return d;}
}
