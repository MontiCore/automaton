/* (c) https://github.com/MontiCore/monticore */
package automata.mcp;

import automata.AutomataMill;
import automata.AutomataTool;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import de.se_rwth.commons.logging.Log;
import de.se_rwth.commons.logging.LogStub;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class AutomataMcpServerTest {
  
  protected static final String PING_PONG = """
      automaton PingPong {
        state NoGame <<initial>>;
        state Ping;
        state Pong <<final>>;
        NoGame - startGame > Ping;
        Ping - returnBall > Pong;
        Pong - returnBall > Ping;
      }""";
  
  protected AutomataMcpServer server;
  protected final HttpClient client = HttpClient.newHttpClient();
  
  @BeforeEach
  public void setUp() throws Exception {
    AutomataMill.reset();
    AutomataMill.init();
    LogStub.init();
    Log.enableFailQuick(false);
    Log.getFindings().clear();
    server = new AutomataMcpServer(new AutomataTool());
    server.start("0");
  }
  
  @AfterEach
  public void tearDown() {
    server.stop();
  }
  
  protected HttpResponse<String> post(String body, String origin) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(server.getUrl()))
        .header("Content-Type", "application/json")
        .header("Accept", "application/json, text/event-stream")
        .POST(HttpRequest.BodyPublishers.ofString(body));
    if (origin != null) {
      b.header("Origin", origin);
    }
    return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }
  
  protected JsonObject rpc(String method, JsonObject params) throws Exception {
    JsonObject request = new JsonObject();
    request.addProperty("jsonrpc", "2.0");
    request.addProperty("id", 1);
    request.addProperty("method", method);
    request.add("params", params);
    HttpResponse<String> response = post(request.toString(), null);
    assertEquals(200, response.statusCode());
    JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
    assertEquals(1, json.get("id").getAsInt());
    return json;
  }
  
  protected JsonObject callTool(String name, String model) throws Exception {
    JsonObject args = new JsonObject();
    args.addProperty("model", model);
    JsonObject params = new JsonObject();
    params.addProperty("name", name);
    params.add("arguments", args);
    return rpc("tools/call", params).getAsJsonObject("result");
  }
  
  protected static String text(JsonObject toolResult) {
    return toolResult.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
  }
  
  @Test
  public void testInitialize() throws Exception {
    JsonObject params = new JsonObject();
    params.addProperty("protocolVersion", "2025-06-18");
    JsonObject result = rpc("initialize", params).getAsJsonObject("result");
    assertEquals("2025-06-18", result.get("protocolVersion").getAsString());
    assertEquals("automata", result.getAsJsonObject("serverInfo").get("name").getAsString());
    assertTrue(result.getAsJsonObject("capabilities").has("tools"));
  }
  
  @Test
  public void testNotificationIsAccepted() throws Exception {
    HttpResponse<String> response =
        post("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", null);
    assertEquals(202, response.statusCode());
  }
  
  @Test
  public void testToolsList() throws Exception {
    String tools = rpc("tools/list", new JsonObject()).getAsJsonObject("result").toString();
    assertTrue(tools.contains("check_automaton"));
    assertTrue(tools.contains("pretty_print_automaton"));
    assertTrue(tools.contains("count_states"));
  }
  
  @Test
  public void testCheckValidModel() throws Exception {
    JsonObject result = callTool("check_automaton", PING_PONG);
    assertFalse(result.get("isError").getAsBoolean(), text(result));
  }
  
  @Test
  public void testCheckInvalidModel() throws Exception {
    JsonObject result =
        callTool("check_automaton", "automaton A { state S; state T <<final>>; S - x > T; }");
    assertTrue(result.get("isError").getAsBoolean());
    assertTrue(text(result).contains("ERROR"), text(result));
  }
  
  @Test
  public void testUnparsableModel() throws Exception {
    JsonObject result = callTool("check_automaton", "automaton {");
    assertTrue(result.get("isError").getAsBoolean());
    assertTrue(text(result).contains("could not be parsed"), text(result));
  }
  
  @Test
  public void testCountStates() throws Exception {
    assertEquals("3", text(callTool("count_states", PING_PONG)));
  }
  
  @Test
  public void testPrettyPrint() throws Exception {
    assertTrue(text(callTool("pretty_print_automaton", PING_PONG)).contains("automaton PingPong"));
  }
  
  @Test
  public void testUnknownMethod() throws Exception {
    JsonObject response = rpc("does/not/exist", new JsonObject());
    assertEquals(-32601, response.getAsJsonObject("error").get("code").getAsInt());
  }
  
  @Test
  public void testUnknownTool() throws Exception {
    JsonObject params = new JsonObject();
    params.addProperty("name", "nope");
    JsonObject response = rpc("tools/call", params);
    assertEquals(-32602, response.getAsJsonObject("error").get("code").getAsInt());
  }
  
  @Test
  public void testGetNotAllowed() throws Exception {
    HttpResponse<String> response =
        client.send(HttpRequest.newBuilder(URI.create(server.getUrl())).GET().build(),
            HttpResponse.BodyHandlers.ofString());
    assertEquals(405, response.statusCode());
  }
  
  @Test
  public void testForeignOriginRejected() throws Exception {
    HttpResponse<String> response = post("{}", "http://evil.se-rwth.de");
    assertEquals(403, response.statusCode());
  }
  
  @Test
  public void testParseError() throws Exception {
    HttpResponse<String> response = post("{not json", null);
    assertEquals(400, response.statusCode());
    assertTrue(response.body().contains("-32700"));
  }
}
