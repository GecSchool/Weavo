package com.weavo.data;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.context.DynamicPropertyRegistry;
import tools.jackson.databind.json.JsonMapper;

/** Auth 공개키와 Control 권한·출처 확인의 로컬 대역. 모든 프로젝트 접근을 허용하고 Auth 호출을 센다. */
public final class PeerServices implements AutoCloseable {
  private final AtomicInteger jwksReads = new AtomicInteger();
  private final AtomicInteger otherAuthCalls = new AtomicInteger();
  private final Map<UUID, UUID> sources = new ConcurrentHashMap<>();
  private final Map<UUID, String> projects = new ConcurrentHashMap<>();
  private volatile Runnable onResolve = () -> {};
  private volatile Runnable afterMappings = () -> {};
  private volatile String watched;
  private volatile boolean watchedValueReceived;
  private final RSAKey key;
  private final HttpServer server;

  public PeerServices() throws IOException, JOSEException {
    key = new RSAKeyGenerator(2048).keyID("example").generate();
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          try (exchange) {
            var path = exchange.getRequestURI().getPath();
            var requestBody =
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            inspect(exchange, requestBody);
            String body;
            if (path.equals("/auth/v1/jwks")) {
              jwksReads.incrementAndGet();
              body = new JWKSet(key.toPublicJWK()).toString();
            } else if (path.matches("/internal/v1/projects/[^/]+/access")) {
              body = "{\"project_id\":\"" + path.split("/")[4] + "\",\"allowed\":true}";
            } else if (path.equals("/internal/v1/project-sources:resolve")) {
              body = resolve(exchange, requestBody);
            } else if (path.matches("/internal/v1/projects/[^/]+/source-mappings")) {
              body = mappings(exchange, UUID.fromString(path.split("/")[4]));
            } else {
              otherAuthCalls.incrementAndGet();
              exchange.sendResponseHeaders(404, -1);
              return;
            }
            if (body == null) {
              exchange.sendResponseHeaders(503, -1);
              return;
            }
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
          }
        });
    server.start();
  }

  public void register(DynamicPropertyRegistry registry) {
    var origin = "http://127.0.0.1:" + server.getAddress().getPort();
    registry.add("weavo.auth.origin", () -> origin);
    registry.add("weavo.control.origin", () -> origin);
    registry.add("weavo.service-token", () -> "test-service");
  }

  public String bearerToken() throws JOSEException {
    var claims =
        new JWTClaimsSet.Builder()
            .subject(UUID.randomUUID().toString())
            .issuer("weavo-auth")
            .audience("weavo-api")
            .expirationTime(Date.from(Instant.now().plusSeconds(300)))
            .build();
    var jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(key));
    return "Bearer " + jwt.serialize();
  }

  /** 등록하지 않은 출처를 조회하면 503으로 응답한다. */
  public void mapSource(UUID projectSource, UUID source) {
    sources.put(projectSource, source);
  }

  /** 등록하지 않은 프로젝트의 매핑을 조회하면 503으로 응답한다. */
  public void mapProject(UUID project, long revision, Map<UUID, UUID> projectSources) {
    var entries =
        projectSources.entrySet().stream()
            .map(e -> Map.of("project_source_id", e.getKey(), "source_id", e.getValue()))
            .toList();
    projects.put(
        project,
        JsonMapper.shared()
            .writeValueAsString(
                Map.of("project_id", project, "mapping_revision", revision, "sources", entries)));
  }

  public void forgetProject(UUID project) {
    projects.remove(project);
  }

  /** 매핑 조회의 응답을 정한 뒤 보내기 전에 실행한다. */
  public void afterMappings(Runnable action) {
    afterMappings = action;
  }

  private String mappings(HttpExchange exchange, UUID project) {
    if (!"GET".equals(exchange.getRequestMethod())
        || !"Bearer test-service".equals(exchange.getRequestHeaders().getFirst("Authorization")))
      return null;
    var body = projects.get(project);
    afterMappings.run();
    return body;
  }

  private String resolve(HttpExchange exchange, String requestBody) {
    if (!"POST".equals(exchange.getRequestMethod())
        || !"Bearer test-service".equals(exchange.getRequestHeaders().getFirst("Authorization")))
      return null;
    var request = JsonMapper.shared().readTree(requestBody);
    onResolve.run();
    var found = new ArrayList<Map<String, UUID>>();
    for (var id : request.get("project_source_ids")) {
      var projectSource = UUID.fromString(id.stringValue());
      var source = sources.get(projectSource);
      if (source == null) return null;
      found.add(Map.of("project_source_id", projectSource, "source_id", source));
    }
    return JsonMapper.shared().writeValueAsString(Map.of("sources", found));
  }

  /** 출처 조회에 답하기 직전에 실행한다. */
  public void onResolve(Runnable action) {
    onResolve = action;
  }

  /** 이후 요청의 주소·헤더·본문에 이 값이 들어 있는지 확인한다. */
  public void watch(String value) {
    watchedValueReceived = false;
    watched = value;
  }

  public boolean watchedValueReceived() {
    return watchedValueReceived;
  }

  private void inspect(HttpExchange exchange, String requestBody) {
    if (watched != null
        && (exchange.getRequestURI().toString().contains(watched)
            || exchange.getRequestHeaders().values().toString().contains(watched)
            || requestBody.contains(watched))) watchedValueReceived = true;
  }

  public int jwksReads() {
    return jwksReads.get();
  }

  public int otherAuthCalls() {
    return otherAuthCalls.get();
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
