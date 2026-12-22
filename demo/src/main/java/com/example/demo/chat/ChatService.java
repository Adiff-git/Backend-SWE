package com.example.demo.chat;

import com.example.demo.catalog.dto.response.ProductListingItem;
import com.example.demo.chat.ChatAiClient.ChatAiException;
import com.example.demo.chat.ChatContract.ChatRequest;
import com.example.demo.chat.ChatContract.ChatResponse;
import com.example.demo.recommendation.RecommendationHydrator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Gateway between Frontend and AI-SWE. AI stays stateless: the Frontend owns sessionId and
 * history, Backend validates and forwards them, then hydrates AI product IDs from current catalog
 * data. Message content is never logged.
 */
@Service
@RequiredArgsConstructor
public class ChatService {
  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ChatService.class);

  private final ChatAiClient ai;
  private final RecommendationHydrator hydrator;

  /** Failure surfaced to the Frontend with a fixed, non-sensitive detail. */
  public static final class ChatFailure extends RuntimeException {
    public final int status;

    ChatFailure(int status, String detail) {
      super(detail);
      this.status = status;
    }
  }

  public ChatResponse chat(String requestId, ChatRequest request) {
    return chat(requestId, request, null);
  }

  public ChatResponse chat(String requestId, ChatRequest request, String authorizationHeader) {
    long started = System.nanoTime();
    ChatContract.AiAnswer answer;
    try {
      answer =
          (authorizationHeader != null && !authorizationHeader.isBlank())
              ? ai.chat(request, authorizationHeader)
              : ai.chat(request);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      log.warn("chat requestId={} interrupted", requestId);
      throw new ChatFailure(503, "Shopping assistance unavailable");
    } catch (ChatAiException e) {
      log.warn(
          "chat requestId={} ai_failure={} reason={} elapsedMs={}",
          requestId,
          e.failure,
          e.getMessage(),
          elapsed(started));
      throw switch (e.failure) {
        case REJECTED_INPUT -> new ChatFailure(422, "Invalid conversation input");
        case UNAVAILABLE -> new ChatFailure(503, "Shopping assistance unavailable");
        case TIMEOUT -> new ChatFailure(504, "Shopping assistance timed out");
        case BAD_RESPONSE -> new ChatFailure(502, "Invalid shopping assistance response");
      };
    }

    List<ProductListingItem> products = hydrate(requestId, answer.productIds());
    log.info(
        "chat requestId={} verified={} aiProducts={} cards={} pendingActions={} elapsedMs={}",
        requestId,
        answer.catalogVerified(),
        answer.productIds().size(),
        products.size(),
        answer.pendingActions().size(),
        elapsed(started));
    return new ChatResponse(
        requestId,
        request.sessionId(),
        answer.answer(),
        answer.catalogVerified(),
        products,
        answer.pendingActions(),
        answer.quickReplies());
  }

  /** Product cards are optional: a hydration problem never fails the answer. */
  private List<ProductListingItem> hydrate(String requestId, List<java.util.UUID> ids) {
    if (ids.isEmpty()) return List.of();
    try {
      return hydrator.hydrate(ids, ChatContract.MAX_PRODUCT_CARDS);
    } catch (RuntimeException e) {
      log.warn(
          "chat requestId={} hydration failed: {}; answering without cards",
          requestId,
          e.getClass().getSimpleName());
      return List.of();
    }
  }

  private static long elapsed(long started) {
    return (System.nanoTime() - started) / 1_000_000;
  }
}
