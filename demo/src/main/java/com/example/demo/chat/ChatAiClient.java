package com.example.demo.chat;

import com.example.demo.chat.ChatContract.AiAnswer;
import com.example.demo.chat.ChatContract.ChatRequest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls AI-SWE {@code POST /api/v1/chat} (snake_case) and validates its four-field response. */
@Component
public class ChatAiClient {
  /** Why the AI call failed; the service maps each kind to a Frontend-facing status. */
  public enum Failure {
    /** AI rejected the conversation (e.g. its 32k context budget): HTTP 422. */
    REJECTED_INPUT,
    /** AI reported itself unavailable (503) or could not be reached. */
    UNAVAILABLE,
    /** AI did not answer within the gateway deadline. */
    TIMEOUT,
    /** AI answered with 500/502, an unexpected status, or a body outside the contract. */
    BAD_RESPONSE
  }

  public static final class ChatAiException extends RuntimeException {
    public final Failure failure;

    ChatAiException(Failure failure, String reason) {
      super(reason);
      this.failure = failure;
    }
  }

  static final int MAX_RESPONSE_BYTES = 256 * 1024;
  static final int MAX_PRODUCT_IDS = 20;
  private static final Set<String> ALLOWED_ACTION_TYPES =
      Set.of("ADD_TO_CART", "APPLY_VOUCHER", "PLACE_ORDER");

  private final URI endpoint;
  private final Duration timeout;
  private final HttpClient http;
  private final JsonMapper json;
  private final JsonMapper responseJson =
      JsonMapper.builder()
          .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
          .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
          .build();

  public ChatAiClient(
      @Value("${chat.ai.url:http://127.0.0.1:8001}") String url,
      @Value("${chat.ai.connect-timeout-ms:500}") long connect,
      @Value("${chat.ai.response-timeout-ms:35000}") long response,
      JsonMapper json) {
    var uri = URI.create(url);
    if (!Set.of("http", "https").contains(uri.getScheme())
        || uri.getHost() == null
        || uri.getUserInfo() != null
        || uri.getQuery() != null
        || uri.getFragment() != null
        || connect < 1
        || connect > 10_000
        || response < 1
        || response > 60_000)
      throw new IllegalArgumentException("Invalid chat AI configuration");
    this.endpoint = URI.create(url.replaceAll("/+$", "") + "/api/v1/chat");
    this.json = json;
    this.timeout = Duration.ofMillis(response);
    this.http =
        HttpClient.newBuilder()
            // Plain-HTTP h2c upgrade attempts are rejected (and logged) by uvicorn.
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofMillis(connect))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
  }

  public AiAnswer chat(ChatRequest request) throws InterruptedException {
    return chat(request, null);
  }

  public AiAnswer chat(ChatRequest request, String authorizationHeader)
      throws InterruptedException {
    var history = new ArrayList<Map<String, String>>(request.history().size());
    for (var item : request.history())
      history.add(Map.of("role", item.role().name(), "content", item.content()));
    var body = new LinkedHashMap<String, Object>();
    body.put("message", request.message());
    body.put("session_id", request.sessionId());
    body.put("history", history);

    var builder =
        HttpRequest.newBuilder(endpoint)
            .timeout(timeout)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json");
    if (authorizationHeader != null && !authorizationHeader.isBlank()) {
      builder.header("Authorization", authorizationHeader);
    }
    var call =
        builder.POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body))).build();

    HttpResponse<byte[]> response;
    try {
      response = http.send(call, info -> new BoundedBodySubscriber(MAX_RESPONSE_BYTES));
    } catch (HttpTimeoutException e) {
      throw new ChatAiException(Failure.TIMEOUT, "AI timeout");
    } catch (IOException e) {
      // Connection refused/reset, or the bounded subscriber rejected an oversized body.
      boolean tooLarge = e instanceof ResponseTooLargeIo || e.getCause() instanceof ResponseTooLargeIo;
      throw new ChatAiException(
          tooLarge ? Failure.BAD_RESPONSE : Failure.UNAVAILABLE, e.getClass().getSimpleName());
    }

    return switch (response.statusCode()) {
      case 200 -> parse(response.body());
      case 422 -> throw new ChatAiException(Failure.REJECTED_INPUT, "AI_HTTP_422");
      case 503 -> throw new ChatAiException(Failure.UNAVAILABLE, "AI_HTTP_503");
      default ->
          throw new ChatAiException(Failure.BAD_RESPONSE, "AI_HTTP_" + response.statusCode());
    };
  }

  AiAnswer parse(byte[] body) {
    JsonNode root;
    try {
      root = responseJson.readTree(body);
    } catch (RuntimeException e) {
      throw new ChatAiException(Failure.BAD_RESPONSE, "Malformed AI JSON");
    }
    if (root == null || !root.isObject()) throw invalid("envelope");
    var answer = root.get("answer");
    var session = root.get("session_id");
    var verified = root.get("catalog_verified");
    var ids = root.get("product_ids");
    if (answer == null || !answer.isString() || answer.stringValue().isBlank())
      throw invalid("answer");
    if (session == null || !(session.isNull() || session.isString())) throw invalid("session_id");
    if (verified == null || !verified.isBoolean()) throw invalid("catalog_verified");
    if (ids == null || !ids.isArray() || ids.size() > MAX_PRODUCT_IDS) throw invalid("product_ids");
    var productIds = new ArrayList<UUID>(ids.size());
    for (var raw : ids) {
      if (!raw.isString()) throw invalid("product_ids");
      UUID id;
      try {
        id = UUID.fromString(raw.stringValue());
      } catch (IllegalArgumentException e) {
        throw invalid("product_ids");
      }
      if (!id.toString().equalsIgnoreCase(raw.stringValue()) || productIds.contains(id))
        throw invalid("product_ids");
      productIds.add(id);
    }
    var pendingActions = parsePendingActions(root.get("pending_actions"));
    var quickReplies = parseQuickReplies(root.get("quick_replies"));
    return new AiAnswer(
        answer.stringValue(),
        verified.booleanValue(),
        List.copyOf(productIds),
        pendingActions,
        quickReplies);
  }

  private static List<String> parseQuickReplies(JsonNode rawReplies) {
    if (rawReplies == null || rawReplies.isNull() || !rawReplies.isArray()) return List.of();
    var replies = new ArrayList<String>(Math.min(rawReplies.size(), ChatContract.MAX_QUICK_REPLIES));
    for (var item : rawReplies) {
      if (replies.size() >= ChatContract.MAX_QUICK_REPLIES) break;
      if (item != null && item.isString()) {
        String text = item.stringValue().strip();
        if (!text.isEmpty() && !replies.contains(text)) {
          replies.add(text);
        }
      }
    }
    return List.copyOf(replies);
  }

  private static List<ChatContract.PendingAction> parsePendingActions(JsonNode rawActions) {
    if (rawActions == null || rawActions.isNull()) return List.of();
    if (!rawActions.isArray() || rawActions.size() > ChatContract.MAX_PENDING_ACTIONS)
      throw invalid("pending_actions");
    var actions = new ArrayList<ChatContract.PendingAction>(rawActions.size());
    for (var item : rawActions) {
      if (item == null || !item.isObject()) throw invalid("pending_actions");
      var type = item.get("action_type");
      var reqConfirm = item.get("requires_confirmation");
      var summary = item.get("summary");
      var payload = item.get("payload");
      if (type == null || !type.isString() || !ALLOWED_ACTION_TYPES.contains(type.stringValue()))
        throw invalid("pending_actions");
      if (reqConfirm == null || !reqConfirm.isBoolean() || !reqConfirm.booleanValue())
        throw invalid("pending_actions");
      if (summary == null || !summary.isString() || summary.stringValue().isBlank())
        throw invalid("pending_actions");
      if (payload == null || !payload.isObject()) throw invalid("pending_actions");
      actions.add(
          new ChatContract.PendingAction(
              type.stringValue(), true, summary.stringValue().strip(), payload));
    }
    return List.copyOf(actions);
  }

  private static ChatAiException invalid(String field) {
    return new ChatAiException(Failure.BAD_RESPONSE, "Invalid AI field " + field);
  }

  private static final class ResponseTooLargeIo extends IOException {}

  /** Rejects oversized responses before buffering them in memory. */
  private static final class BoundedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
    private final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
    private final CompletableFuture<byte[]> result = new CompletableFuture<>();
    private final int max;
    private Flow.Subscription subscription;

    BoundedBodySubscriber(int max) {
      this.max = max;
    }

    public CompletionStage<byte[]> getBody() {
      return result;
    }

    public void onSubscribe(Flow.Subscription s) {
      subscription = s;
      s.request(1);
    }

    public void onNext(List<ByteBuffer> chunks) {
      for (var chunk : chunks) {
        if (chunk.remaining() > max - bytes.size()) {
          subscription.cancel();
          result.completeExceptionally(new ResponseTooLargeIo());
          return;
        }
        byte[] part = new byte[chunk.remaining()];
        chunk.get(part);
        bytes.writeBytes(part);
      }
      subscription.request(1);
    }

    public void onError(Throwable t) {
      result.completeExceptionally(t);
    }

    public void onComplete() {
      result.complete(bytes.toByteArray());
    }
  }
}
