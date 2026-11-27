/* (c) https://github.com/MontiCore/monticore */
package automata.mcp;

import automata.AutomataMill;
import automata.AutomataTool;
import automata._ast.ASTAutomaton;
import automata._prettyprint.AutomataFullPrettyPrinter;
import automata._visitor.AutomataTraverser;
import automata.visitors.CountStates;
import com.google.gson.JsonObject;
import de.monticore.prettyprint.IndentPrinter;
import de.se_rwth.commons.logging.Finding;
import de.se_rwth.commons.logging.Log;
import de.se_rwth.commons.logging.MCFatalError;
import de.se_rwth.commons.mcp.McpHttpServer;
import de.se_rwth.commons.mcp.ToolHandler;
import de.se_rwth.commons.mcp.ToolResult;

import javax.annotation.Nullable;

import static de.se_rwth.commons.mcp.SchemaUtil.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * MCP server exposing the functionality of the {@link AutomataTool}.
 * Every tool accepts the automaton either as model text ({@code model})
 * or as a path to a model file ({@code file}).
 */
public class AutomataMcpServer extends McpHttpServer {
  
  protected final AutomataTool tool;
  
  public AutomataMcpServer(AutomataTool tool) {
    this.tool = tool;
    this._version = captureVersion();
    
    addTool("check_automaton",
        "Parses an automaton model, builds its symbol table and checks all context conditions. "
            + "Returns all errors and warnings found.", modelSchema(),
        args -> withModel(args, ast -> "The automaton '" + ast.getName() + "' is well-formed."));
    
    addTool("pretty_print_automaton",
        "Parses an automaton model (same as check_automaton) and returns it pretty printed.",
        modelSchema(), args -> withModel(args,
            ast -> new AutomataFullPrettyPrinter(new IndentPrinter(), true).prettyprint(ast)));
    
    addTool("count_states",
        "Parses an automaton model (same as check_automaton) and returns the number of states it contains.",
        modelSchema(), args -> withModel(args, ast -> {
          CountStates cs = new CountStates();
          AutomataTraverser t = AutomataMill.traverser();
          t.add4Automata(cs);
          ast.accept(t);
          return String.valueOf(cs.getCount());
        }));
  }
  
  @Override
  public String getServerName() {
    return "automata";
  }
  
  protected String _version;
  
  protected String captureVersion() {
    // Note to self: Expose "getVersion" via the tool class
    PrintStream originalOut = System.out;
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    
    try (PrintStream capture = new PrintStream(output, true, StandardCharsets.UTF_8)) {
      System.setOut(capture);
      tool.printVersion();
    }
    finally {
      System.setOut(originalOut);
    }
    
    return output.toString(StandardCharsets.UTF_8);
  }
  
  @Override
  public String getServerVersion() {
    return this._version;
  }
  
  @Override
  public String getInstructions() {
    // Note to self: Serve from resources?
    return """
        Tools for the MontiCore Automata DSL. Example model:
        automaton PingPong {
          state NoGame <<initial>>;
          state Ping;
          state Pong <<final>>;
          NoGame - startGame > Ping;
          Ping - returnBall > Pong;
          Pong - returnBall > Ping;
        }""";
  }
  
  protected static boolean hasErrors() {
    return Log.getFindings().stream().anyMatch(Finding::isError);
  }
  
  protected void setErrorHook() {
    Log.setErrorHook(() -> {
      throw new MCFatalError(
          Log.getFindings().stream().map(Finding::buildMsg).collect(Collectors.joining("\n")));
    });
  }
  
  // MCP schema for the model input
  protected static JsonObject modelSchema() {
    return objectSchema(properties("model", stringProperty("The automaton model as text"), "file",
        stringProperty("Path to an automaton model file (alternative to 'model')")));
  }
  
  /**
   * Loads and parses the model given in the arguments, builds its symbol
   * table and checks the context conditions. If no errors occurred,
   * {@code action} is applied to the AST. All findings are reported.
   */
  protected ToolResult withModel(JsonObject args, Function<ASTAutomaton, String> action)
      throws IOException {
    String model = optionalString(args, "model");
    String file = optionalString(args, "file");
    if ((model == null) == (file == null)) {
      throw new ToolHandler.InvalidParamsException(
          "Exactly one of the arguments 'model' or 'file' is required");
    }
    if (file != null) {
      model = Files.readString(Paths.get(file));
    }
    
    setErrorHook();
    Log.enableFailQuick(false);
    Log.getFindings().clear();
    
    // First parse
    Optional<ASTAutomaton> ast = AutomataMill.parser().parse_String(model);
    @Nullable
    String result = null;
    if (ast.isPresent() && !hasErrors()) {
      // then create STS
      tool.createSymbolTable(ast.get());
      if (!hasErrors()) {
        tool.runDefaultCoCos(ast.get());
        if (!hasErrors()) {
          result = action.apply(ast.get());
        }
      }
    }
    List<Finding> findings = new ArrayList<>(Log.getFindings());
    boolean hasErrors = findings.stream().anyMatch(Finding::isError) || result == null;
    Log.getFindings().clear();
    
    StringBuilder resultText = new StringBuilder();
    if (result != null) {
      resultText.append(result);
    }
    else {
      resultText.append(
          ast.isPresent() ? "The model contains errors." : "The model could not be parsed.");
    }
    for (Finding f : findings) {
      resultText.append('\n').append(f.getType()).append(": ").append(f.buildMsg());
    }
    return new ToolResult(resultText.toString(), hasErrors);
  }
}
