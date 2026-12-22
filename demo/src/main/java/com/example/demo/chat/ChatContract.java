package com.example.demo.chat;

import com.example.demo.catalog.dto.response.ProductListingItem;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Frontend-facing chat contract (camelCase) and its validation. Mirrors AI-SWE's {@code POST
 * /api/v1/chat} rules (agent-chat-api-contract.md rev 0.3.0) so invalid input is rejected here
 * without spending an AI call.
 */
public final class ChatContract {
  private ChatContract() {}

  public static final int MAX_MESSAGE_CHARS = 4_000;
  public static final int MAX_SESSION_ID_CHARS = 128;
  public static final int MAX_HISTORY_MESSAGES = 20;

  /**
   * Abuse guard on total history content. AI-SWE assembles at most 32,000 characters of context,
   * so longer history can never succeed there.
   */
  public static final int MAX_HISTORY_CHARS = 32_000;

  public static final int MAX_PRODUCT_CARDS = 3;
  public static final int MAX_PENDING_ACTIONS = 3;
  public static final int MAX_QUICK_REPLIES = 6;

  public enum Role {
    user,
    assistant
  }

  public record HistoryItem(Role role, String content) {}

  /** Validated request; message and sessionId are trimmed, history content is preserved. */
  public record ChatRequest(String message, String sessionId, List<HistoryItem> history) {}

  public record PendingAction(
      String actionType, boolean requiresConfirmation, String summary, JsonNode payload) {}

  public record ChatResponse(
      String requestId,
      String sessionId,
      String answer,
      boolean catalogVerified,
      List<ProductListingItem> products,
      List<PendingAction> pendingActions,
      List<String> quickReplies) {
    public ChatResponse(
        String requestId,
        String sessionId,
        String answer,
        boolean catalogVerified,
        List<ProductListingItem> products,
        List<PendingAction> pendingActions) {
      this(requestId, sessionId, answer, catalogVerified, products, pendingActions, List.of());
    }
  }

  /** Result of the AI call, already checked against the AI response contract. */
  public record AiAnswer(
      String answer,
      boolean catalogVerified,
      List<UUID> productIds,
      List<PendingAction> pendingActions,
      List<String> quickReplies) {
    public AiAnswer(String answer, boolean catalogVerified, List<UUID> productIds) {
      this(answer, catalogVerified, productIds, List.of(), List.of());
    }

    public AiAnswer(
        String answer,
        boolean catalogVerified,
        List<UUID> productIds,
        List<PendingAction> pendingActions) {
      this(answer, catalogVerified, productIds, pendingActions, List.of());
    }
  }

  /** Thrown with the JSON location of the first invalid field; never echoes input. */
  public static final class InvalidChatInput extends RuntimeException {
    public final String field;

    InvalidChatInput(String field) {
      super("Invalid chat input");
      this.field = field;
    }
  }

  private static final Set<String> REQUEST_FIELDS = Set.of("message", "sessionId", "history");
  private static final Set<String> HISTORY_FIELDS = Set.of("role", "content");

  public static ChatRequest parse(JsonNode body) {
    if (body == null || !body.isObject()) throw new InvalidChatInput("body");
    for (String name : body.propertyNames())
      if (!REQUEST_FIELDS.contains(name)) throw new InvalidChatInput("body");

    JsonNode rawMessage = body.get("message");
    if (rawMessage == null || !rawMessage.isString()) throw new InvalidChatInput("message");
    String message = rawMessage.stringValue().strip();
    if (message.isEmpty() || message.length() > MAX_MESSAGE_CHARS)
      throw new InvalidChatInput("message");

    String sessionId = null;
    JsonNode rawSession = body.get("sessionId");
    if (rawSession != null && !rawSession.isNull()) {
      if (!rawSession.isString()) throw new InvalidChatInput("sessionId");
      sessionId = rawSession.stringValue().strip();
      if (sessionId.isEmpty() || sessionId.length() > MAX_SESSION_ID_CHARS)
        throw new InvalidChatInput("sessionId");
    }

    return new ChatRequest(message, sessionId, history(body.get("history")));
  }

  private static List<HistoryItem> history(JsonNode raw) {
    if (raw == null) return List.of();
    if (!raw.isArray() || raw.size() > MAX_HISTORY_MESSAGES || raw.size() % 2 != 0)
      throw new InvalidChatInput("history");
    var items = new java.util.ArrayList<HistoryItem>(raw.size());
    long total = 0;
    for (int i = 0; i < raw.size(); i++) {
      String at = "history[" + i + "]";
      JsonNode item = raw.get(i);
      if (!item.isObject()) throw new InvalidChatInput(at);
      for (String name : item.propertyNames())
        if (!HISTORY_FIELDS.contains(name)) throw new InvalidChatInput(at);
      JsonNode role = item.get("role");
      Role expected = i % 2 == 0 ? Role.user : Role.assistant;
      if (role == null || !role.isString() || !expected.name().equals(role.stringValue()))
        throw new InvalidChatInput(at + ".role");
      JsonNode content = item.get("content");
      if (content == null || !content.isString() || content.stringValue().isBlank())
        throw new InvalidChatInput(at + ".content");
      total += content.stringValue().length();
      if (total > MAX_HISTORY_CHARS) throw new InvalidChatInput("history");
      items.add(new HistoryItem(expected, content.stringValue()));
    }
    return List.copyOf(items);
  }
}
