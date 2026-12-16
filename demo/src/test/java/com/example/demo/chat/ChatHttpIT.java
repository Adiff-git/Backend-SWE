package com.example.demo.chat;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.demo.catalog.CatalogFixtures;
import com.example.demo.catalog.entity.ProductStatus;
import com.example.demo.chat.ChatAiClient.ChatAiException;
import com.example.demo.chat.ChatAiClient.Failure;
import com.example.demo.chat.ChatContract.AiAnswer;
import com.example.demo.recommendation.RecommendationHydrator;
import jakarta.persistence.EntityManager;
import java.util.*;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ChatHttpIT {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate jdbc;
  @Autowired EntityManager em;
  @Autowired TransactionTemplate tx;
  @MockitoBean ChatAiClient ai;
  @MockitoBean com.example.demo.catalog.storage.ProductImageStorage storage;
  @MockitoSpyBean RecommendationHydrator hydrator;
  List<UUID> published;
  UUID draft;

  @BeforeEach
  void setup() {
    cleanup();
    published = new ArrayList<>();
    for (int i = 0; i < 4; i++)
      published.add(tx.execute(s -> CatalogFixtures.persistReadyProduct(em).product().getId()));
    draft =
        tx.execute(s -> CatalogFixtures.persistProduct(em, ProductStatus.DRAFT).product().getId());
    var signer = mock(com.example.demo.catalog.storage.ProductImageStorage.PreparedReadSigner.class);
    when(signer.signReadUrl(anyString())).thenReturn("https://images.test/chat");
    when(storage.prepareReadSigner()).thenReturn(signer);
  }

  @AfterEach
  void cleanup() {
    jdbc.execute("TRUNCATE users,categories CASCADE");
  }

  @Test
  void guestGetsAnswerWithAtMostThreePublishedCardsInAiOrder() throws Exception {
    var ids = List.of(draft, published.get(3), published.get(1), published.get(0), published.get(2));
    when(ai.chat(any())).thenReturn(new AiAnswer("Here you go", true, ids));
    mvc.perform(
            post("/api/chat")
                .contentType("application/json")
                .content(
                    """
                    {"message":" laptop ","sessionId":"s-1","history":[
                      {"role":"user","content":"hi"},{"role":"assistant","content":"hello"}]}
                    """))
        .andExpect(status().isOk())
        .andExpect(header().string("Cache-Control", "no-store"))
        .andExpect(header().exists(ChatController.REQUEST_ID_HEADER))
        .andExpect(jsonPath("$.requestId").isString())
        .andExpect(jsonPath("$.sessionId").value("s-1"))
        .andExpect(jsonPath("$.answer").value("Here you go"))
        .andExpect(jsonPath("$.catalogVerified").value(true))
        .andExpect(jsonPath("$.products.length()").value(3))
        .andExpect(jsonPath("$.products[0].id").value(published.get(3).toString()))
        .andExpect(jsonPath("$.products[1].id").value(published.get(1).toString()))
        .andExpect(jsonPath("$.products[2].id").value(published.get(0).toString()))
        .andExpect(jsonPath("$.products[0].displayPrice.amount").isNumber())
        .andExpect(jsonPath("$.products[0].availability.status").isString());
    var sent = ArgumentCaptor.forClass(ChatContract.ChatRequest.class);
    verify(ai).chat(sent.capture());
    Assertions.assertEquals("laptop", sent.getValue().message());
    Assertions.assertEquals(2, sent.getValue().history().size());
  }

  @Test
  void unverifiedAnswerWithoutProducts() throws Exception {
    when(ai.chat(any())).thenReturn(new AiAnswer("General advice", false, List.of()));
    mvc.perform(post("/api/chat").contentType("application/json").content("{\"message\":\"hi\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sessionId").value(Matchers.nullValue()))
        .andExpect(jsonPath("$.catalogVerified").value(false))
        .andExpect(jsonPath("$.products.length()").value(0));
  }

  @Test
  void hydrationFailureStillAnswers() throws Exception {
    when(ai.chat(any())).thenReturn(new AiAnswer("Answer", true, List.of(published.get(0))));
    doThrow(new IllegalStateException("db down")).when(hydrator).hydrate(any(), anyInt());
    mvc.perform(post("/api/chat").contentType("application/json").content("{\"message\":\"hi\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.answer").value("Answer"))
        .andExpect(jsonPath("$.products.length()").value(0));
  }

  @Test
  void invalidInputIs422WithoutCallingAi() throws Exception {
    for (String body :
        List.of(
            "{\"message\":\"\"}",
            "{\"message\":\"hi\",\"extra\":true}",
            "{\"message\":\"hi\",\"history\":[{\"role\":\"user\",\"content\":\"q\"}]}",
            "{not json",
            ""))
      mvc.perform(post("/api/chat").contentType("application/json").content(body))
          .andExpect(status().isUnprocessableContent())
          .andExpect(jsonPath("$.detail").value("Invalid chat input"))
          .andExpect(jsonPath("$.requestId").isString())
          .andExpect(header().exists(ChatController.REQUEST_ID_HEADER));
    mvc.perform(post("/api/chat").contentType("text/plain").content("hi"))
        .andExpect(status().isUnsupportedMediaType());
    verifyNoInteractions(ai);
  }

  @Test
  void aiFailuresMapToGatewayStatuses() throws Exception {
    var cases =
        Map.of(
            Failure.REJECTED_INPUT, 422,
            Failure.UNAVAILABLE, 503,
            Failure.TIMEOUT, 504,
            Failure.BAD_RESPONSE, 502);
    for (var entry : cases.entrySet()) {
      reset(ai);
      when(ai.chat(any())).thenThrow(new ChatAiException(entry.getKey(), "secret upstream detail"));
      mvc.perform(
              post("/api/chat")
                  .contentType("application/json")
                  .accept("application/json")
                  .content("{\"message\":\"hi\"}"))
          .andExpect(status().is(entry.getValue()))
          .andExpect(jsonPath("$.requestId").isString())
          .andExpect(content().string(Matchers.not(Matchers.containsString("secret"))));
    }
  }

  @Test
  void unexpectedFailureIs500() throws Exception {
    when(ai.chat(any())).thenThrow(new IllegalStateException("boom secret"));
    mvc.perform(post("/api/chat").contentType("application/json").content("{\"message\":\"hi\"}"))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.detail").value("Shopping assistance failed"))
        .andExpect(content().string(Matchers.not(Matchers.containsString("secret"))));
  }
}
