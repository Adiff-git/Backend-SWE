package com.example.demo.chat;

import static org.assertj.core.api.Assertions.*;

import com.example.demo.chat.ChatContract.InvalidChatInput;
import com.example.demo.chat.ChatContract.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ChatContractTest {
  final JsonMapper json = JsonMapper.builder().build();

  ChatContract.ChatRequest parse(String body) {
    return ChatContract.parse(json.readTree(body));
  }

  String field(String body) {
    return catchThrowableOfType(InvalidChatInput.class, () -> parse(body)).field;
  }

  @Test
  void trimsMessageAndSessionAndPreservesHistory() {
    var request =
        parse(
            """
            {"message":"  laptop  ","sessionId":" s-1 ","history":[
              {"role":"user","content":"  hi  "},{"role":"assistant","content":"hello"}]}
            """);
    assertThat(request.message()).isEqualTo("laptop");
    assertThat(request.sessionId()).isEqualTo("s-1");
    assertThat(request.history()).hasSize(2);
    assertThat(request.history().get(0).role()).isEqualTo(Role.user);
    assertThat(request.history().get(0).content()).isEqualTo("  hi  ");
  }

  @Test
  void optionalFieldsDefault() {
    var request = parse("{\"message\":\"hi\",\"sessionId\":null}");
    assertThat(request.sessionId()).isNull();
    assertThat(request.history()).isEmpty();
  }

  @Test
  void enforcesLimits() {
    assertThat(field("{\"message\":\"" + "a".repeat(4001) + "\"}")).isEqualTo("message");
    assertThat(parse("{\"message\":\"" + "a".repeat(4000) + "\"}").message()).hasSize(4000);
    assertThat(field("{\"message\":\"hi\",\"sessionId\":\"" + "s".repeat(129) + "\"}"))
        .isEqualTo("sessionId");
    var pairs = new StringBuilder();
    for (int i = 0; i < 11; i++)
      pairs.append(i == 0 ? "" : ",")
          .append("{\"role\":\"user\",\"content\":\"q\"},{\"role\":\"assistant\",\"content\":\"a\"}");
    assertThat(field("{\"message\":\"hi\",\"history\":[" + pairs + "]}")).isEqualTo("history");
    String big = "x".repeat(16_001);
    assertThat(
            field(
                "{\"message\":\"hi\",\"history\":[{\"role\":\"user\",\"content\":\""
                    + big
                    + "\"},{\"role\":\"assistant\",\"content\":\""
                    + big
                    + "\"}]}"))
        .isEqualTo("history");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "[]",
        "\"hi\"",
        "{}",
        "{\"message\":\"   \"}",
        "{\"message\":5}",
        "{\"message\":\"hi\",\"extra\":1}",
        "{\"message\":\"hi\",\"session_id\":\"x\"}",
        "{\"message\":\"hi\",\"sessionId\":\"  \"}",
        "{\"message\":\"hi\",\"sessionId\":3}",
        "{\"message\":\"hi\",\"history\":null}",
        "{\"message\":\"hi\",\"history\":{}}",
        "{\"message\":\"hi\",\"history\":[{\"role\":\"user\",\"content\":\"q\"}]}",
        "{\"message\":\"hi\",\"history\":[{\"role\":\"assistant\",\"content\":\"a\"},{\"role\":\"user\",\"content\":\"q\"}]}",
        "{\"message\":\"hi\",\"history\":[{\"role\":\"user\",\"content\":\"q\"},{\"role\":\"system\",\"content\":\"a\"}]}",
        "{\"message\":\"hi\",\"history\":[{\"role\":\"user\",\"content\":\" \"},{\"role\":\"assistant\",\"content\":\"a\"}]}",
        "{\"message\":\"hi\",\"history\":[{\"role\":\"user\",\"content\":\"q\",\"name\":\"x\"},{\"role\":\"assistant\",\"content\":\"a\"}]}",
        "{\"message\":\"hi\",\"history\":[\"q\",\"a\"]}"
      })
  void rejectsInvalidShapes(String body) {
    assertThatThrownBy(() -> parse(body)).isInstanceOf(InvalidChatInput.class);
  }

  @Test
  void reportsHistoryLocation() {
    assertThat(
            field(
                "{\"message\":\"hi\",\"history\":[{\"role\":\"user\",\"content\":\"q\"},{\"role\":\"user\",\"content\":\"a\"}]}"))
        .isEqualTo("history[1].role");
  }
}
