package com.example.demo.chat;

import com.example.demo.chat.ChatContract.InvalidChatInput;
import com.example.demo.chat.ChatService.ChatFailure;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.*;

/** ProblemDetail errors for /api/chat; every response carries requestId and no input or AI body. */
@RestControllerAdvice(basePackageClasses = ChatController.class)
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE)
public class ChatErrors {
  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ChatErrors.class);

  @ExceptionHandler(InvalidChatInput.class)
  ResponseEntity<ProblemDetail> invalid(InvalidChatInput error, HttpServletRequest request) {
    var response = response(422, "Invalid chat input", request);
    response.getBody().setProperty("field", error.field);
    return response;
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<ProblemDetail> unreadable(HttpServletRequest request) {
    var response = response(422, "Invalid chat input", request);
    response.getBody().setProperty("field", "body");
    return response;
  }

  @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
  ResponseEntity<ProblemDetail> mediaType(HttpServletRequest request) {
    return response(415, "Content-Type must be application/json", request);
  }

  @ExceptionHandler(ChatFailure.class)
  ResponseEntity<ProblemDetail> failure(ChatFailure error, HttpServletRequest request) {
    return response(error.status, error.getMessage(), request);
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<ProblemDetail> unexpected(Exception error, HttpServletRequest request) {
    var response = response(500, "Shopping assistance failed", request);
    log.error(
        "chat requestId={} unexpected failure", response.getBody().getProperties().get("requestId"),
        error);
    return response;
  }

  private static ResponseEntity<ProblemDetail> response(
      int status, String detail, HttpServletRequest request) {
    Object id = request.getAttribute(ChatController.REQUEST_ID_ATTRIBUTE);
    String requestId = id instanceof String s ? s : UUID.randomUUID().toString();
    var body = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), detail);
    body.setProperty("requestId", requestId);
    return ResponseEntity.status(status)
        .header("Cache-Control", "no-store")
        .header(ChatController.REQUEST_ID_HEADER, requestId)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(body);
  }
}
