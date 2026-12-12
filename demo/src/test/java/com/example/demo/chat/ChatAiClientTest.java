package com.example.demo.chat;

import static org.assertj.core.api.Assertions.*;

import com.example.demo.chat.ChatAiClient.ChatAiException;
import com.example.demo.chat.ChatAiClient.Failure;
import com.example.demo.chat.ChatContract.ChatRequest;
import com.example.demo.chat.ChatContract.HistoryItem;
import com.example.demo.chat.ChatContract.Role;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ChatAiClientTest {
  final JsonMapper json = JsonMapper.builder().build();
  HttpServer server;
  String response;
  int status = 200;
  long delay;
  volatile String receivedBody;
  volatile String receivedContentType;
  volatile String receivedAuthorization;

  @BeforeEach
  void start() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/api/v1/chat",
        exchange -> {
          receivedContentType = exchange.getRequestHeaders().getFirst("Content-Type");
          receivedAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
          receivedBody =
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          try {
            Thread.sleep(delay);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(status, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  ChatAiClient client(long timeout) {
    return new ChatAiClient(
        "http://127.0.0.1:" + server.getAddress().getPort() + "/", 500, timeout, json);
  }

  ChatRequest request() {
    return new ChatRequest(
        "laptop",
        "s-1",
        List.of(new HistoryItem(Role.user, "hi"), new HistoryItem(Role.assistant, "hello")));
  }

  Failure failure(ChatAiClient client) {
    return catchThrowableOfType(ChatAiException.class, () -> client.chat(request())).failure;
  }

  @Test
  void sendsSnakeCaseAndParsesAnswer() throws Exception {
    UUID a = UUID.randomUUID(), b = UUID.randomUUID();
    response =
        """
        {"answer":"Try these","session_id":"s-1","catalog_verified":true,
         "product_ids":["%s","%s"]}
        """
            .formatted(a, b);
    var answer = client(2000).chat(request());
    assertThat(answer.answer()).isEqualTo("Try these");
    assertThat(answer.catalogVerified()).isTrue();
    assertThat(answer.productIds()).containsExactly(a, b);
    assertThat(receivedContentType).isEqualTo("application/json");
    var sent = json.readTree(receivedBody);
    assertThat(sent.propertyNames()).containsExactlyInAnyOrder("message", "session_id", "history");
    assertThat(sent.get("session_id").stringValue()).isEqualTo("s-1");
    assertThat(sent.get("history").get(1).get("role").stringValue()).isEqualTo("assistant");
  }

  @Test
  void sendsNullSessionAndEmptyHistory() throws Exception {
    response =
        "{\"answer\":\"ok\",\"session_id\":null,\"catalog_verified\":false,\"product_ids\":[]}";
    var answer = client(2000).chat(new ChatRequest("hi", null, List.of()));
    assertThat(answer.catalogVerified()).isFalse();
    var sent = json.readTree(receivedBody);
    assertThat(sent.get("session_id").isNull()).isTrue();
    assertThat(sent.get("history").size()).isZero();
  }

  @Test
  void mapsStatuses() {
    response = "{\"detail\":\"x\"}";
    status = 422;
    assertThat(failure(client(2000))).isEqualTo(Failure.REJECTED_INPUT);
    status = 503;
    assertThat(failure(client(2000))).isEqualTo(Failure.UNAVAILABLE);
    for (int code : new int[] {500, 502, 401, 404}) {
      status = code;
      assertThat(failure(client(2000))).isEqualTo(Failure.BAD_RESPONSE);
    }
  }

  @Test
  void timesOut() {
    delay = 500;
    response = "{}";
    assertThat(failure(client(100))).isEqualTo(Failure.TIMEOUT);
  }

  @Test
  void unreachableIsUnavailable() throws Exception {
    int port;
    try (var socket = new ServerSocket(0)) {
      port = socket.getLocalPort();
    }
    var client = new ChatAiClient("http://127.0.0.1:" + port, 500, 2000, json);
    assertThat(failure(client)).isEqualTo(Failure.UNAVAILABLE);
  }

  @Test
  void oversizedResponseIsBadResponse() {
    response = "{\"answer\":\"" + "x".repeat(ChatAiClient.MAX_RESPONSE_BYTES) + "\"}";
    assertThat(failure(client(2000))).isEqualTo(Failure.BAD_RESPONSE);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "not json",
        "[]",
        "{\"status\":\"not_implemented\",\"message\":\"x\",\"session_id\":null}",
        "{\"answer\":\"  \",\"session_id\":null,\"catalog_verified\":true,\"product_ids\":[]}",
        "{\"answer\":\"a\",\"catalog_verified\":true,\"product_ids\":[]}",
        "{\"answer\":\"a\",\"session_id\":1,\"catalog_verified\":true,\"product_ids\":[]}",
        "{\"answer\":\"a\",\"session_id\":null,\"catalog_verified\":\"true\",\"product_ids\":[]}",
        "{\"answer\":\"a\",\"session_id\":null,\"catalog_verified\":true,\"product_ids\":null}",
        "{\"answer\":\"a\",\"session_id\":null,\"catalog_verified\":true,\"product_ids\":[\"nope\"]}",
        "{\"answer\":\"a\",\"session_id\":null,\"catalog_verified\":true,\"product_ids\":[1]}",
        "{\"answer\":\"a\",\"session_id\":null,\"catalog_verified\":true,\"product_ids\":[\"00000000-0000-0000-0000-000000000001\",\"00000000-0000-0000-0000-000000000001\"]}",
        "{\"answer\":\"a\",\"answer\":\"b\",\"session_id\":null,\"catalog_verified\":true,\"product_ids\":[]}",
        "{\"answer\":\"a\",\"session_id\":null,\"catalog_verified\":true,\"product_ids\":[]} {}"
      })
  void rejectsBodiesOutsideContract(String body) {
    response = body;
    assertThat(failure(client(2000))).isEqualTo(Failure.BAD_RESPONSE);
  }

  @Test
  void rejectsMoreThanTwentyIds() {
    var ids = new ArrayList<String>();
    for (int i = 0; i < 21; i++) ids.add("\"" + UUID.randomUUID() + "\"");
    response =
        "{\"answer\":\"a\",\"session_id\":null,\"catalog_verified\":true,\"product_ids\":["
            + String.join(",", ids)
            + "]}";
    assertThat(failure(client(2000))).isEqualTo(Failure.BAD_RESPONSE);
  }

  @Test
  void rejectsInvalidConfiguration() {
    for (String url : List.of("ftp://ai", "http://user:pw@ai", "http://ai?x=1", "not a url"))
      assertThatThrownBy(() -> new ChatAiClient(url, 500, 35000, json)).isInstanceOf(
          IllegalArgumentException.class);
    assertThatThrownBy(() -> new ChatAiClient("http://ai", 500, 60001, json))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void parsesPendingActionsAndForwardsAuthorizationHeader() throws Exception {
    response =
        """
        {
          "answer": "Vui lòng xác nhận thêm vào giỏ",
          "session_id": "s-1",
          "catalog_verified": true,
          "product_ids": [],
          "pending_actions": [
            {
              "action_type": "ADD_TO_CART",
              "requires_confirmation": true,
              "summary": "Thêm 1x Sony WF-1000XM5 vào giỏ hàng",
              "payload": {"productVariantId": "5c6d81f6-8cf3-5871-8ed9-45c08149153d", "quantity": 1}
            }
          ]
        }
        """;
    var answer = client(2000).chat(request(), "Bearer user-jwt-token");
    assertThat(receivedAuthorization).isEqualTo("Bearer user-jwt-token");
    assertThat(answer.pendingActions()).hasSize(1);
    var action = answer.pendingActions().get(0);
    assertThat(action.actionType()).isEqualTo("ADD_TO_CART");
    assertThat(action.requiresConfirmation()).isTrue();
    assertThat(action.summary()).isEqualTo("Thêm 1x Sony WF-1000XM5 vào giỏ hàng");
    assertThat(action.payload().get("quantity").intValue()).isEqualTo(1);
  }
}
