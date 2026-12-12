package com.example.demo.chat;

import com.example.demo.chat.ChatContract.ChatResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequiredArgsConstructor
public class ChatController {
  public static final String REQUEST_ID_HEADER = "X-Request-Id";
  static final String REQUEST_ID_ATTRIBUTE = ChatController.class.getName() + ".requestId";

  private final ChatService service;

  @PostMapping("/api/chat")
  @Operation(
      summary = "Ask the AI shopping assistant",
      description =
          "Public (guest or signed-in). Stateless: the client keeps sessionId and up to 20"
              + " completed user/assistant history messages and sends them each turn. message is"
              + " 1-4000 characters after trimming; sessionId is null or 1-128 characters; unknown"
              + " fields are rejected. products holds at most 3 currently published products, in"
              + " AI order. catalogVerified=false means the catalog lookups were incomplete and"
              + " the answer must not be shown as verified. Errors are ProblemDetail with"
              + " requestId: 422 invalid input, 502 invalid AI response, 503 AI unavailable, 504"
              + " AI timeout.",
      requestBody =
          @io.swagger.v3.oas.annotations.parameters.RequestBody(
              content =
                  @Content(
                      examples =
                          @ExampleObject(
                              value =
                                  "{\"message\":\"Laptop for programming under 25 million\","
                                      + "\"sessionId\":null,\"history\":[]}"))))
  @ApiResponse(responseCode = "200", description = "Generated answer")
  @ApiResponse(responseCode = "422", description = "Invalid chat input")
  @ApiResponse(responseCode = "502", description = "Invalid shopping assistance response")
  @ApiResponse(responseCode = "503", description = "Shopping assistance unavailable")
  @ApiResponse(responseCode = "504", description = "Shopping assistance timed out")
  public ResponseEntity<ChatResponse> chat(
      @RequestBody(required = false) JsonNode body,
      jakarta.servlet.http.HttpServletRequest http) {
    String requestId = UUID.randomUUID().toString();
    http.setAttribute(REQUEST_ID_ATTRIBUTE, requestId);
    var request = ChatContract.parse(body);
    return ResponseEntity.ok()
        .header("Cache-Control", "no-store")
        .header(REQUEST_ID_HEADER, requestId)
        .body(service.chat(requestId, request, http.getHeader("Authorization")));
  }
}
