package io.github.kaltist.guarddemo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic stand-in for a real LLM. It turns a small set of Chinese commands into
 * Spring AI tool calls and turns tool responses back into text, so the whole
 * model -> guard -> tool -> model loop can run without an API key.
 *
 * <p>Replace it with a real {@code ChatModel} bean (for example an OpenAI-compatible one)
 * to keep the same guard wiring with an actual model.
 */
public class ScriptedChatModel implements ChatModel {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern TRANSFER = Pattern.compile("^转账\\s+(\\S+)(?:\\s+(-?\\d+))?$");

    @Override
    public ChatResponse call(Prompt prompt) {
        List<Message> instructions = prompt.getInstructions();
        Message last = instructions.get(instructions.size() - 1);
        if (last instanceof ToolResponseMessage toolResponses) {
            return text(summarize(toolResponses));
        }
        String input = last.getText() == null ? "" : last.getText().trim();
        return toolCall(input);
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.just(call(prompt));
    }

    private ChatResponse text(String content) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(content))));
    }

    private ChatResponse toolCall(String input) {
        String name = null;
        Map<String, Object> args = new LinkedHashMap<>();

        if (input.startsWith("查课")) {
            name = "searchCourses";
            args.put("keyword", strip(input, "查课"));
        } else if (input.startsWith("天气")) {
            name = "getCampusWeather";
            args.put("city", strip(input, "天气"));
        } else if (input.startsWith("资料")) {
            name = "readCourseMaterial";
            args.put("filePath", strip(input, "资料"));
        } else if (input.startsWith("退课")) {
            name = "cancelCourse";
            args.put("courseId", strip(input, "退课"));
        } else if (input.startsWith("执行")) {
            name = "runMaintenanceCommand";
            args.put("command", strip(input, "执行"));
        } else if (input.startsWith("转账")) {
            name = "transferPoints";
            Matcher matcher = TRANSFER.matcher(input);
            if (matcher.matches()) {
                args.put("targetAccount", matcher.group(1));
                if (matcher.group(2) != null) {
                    args.put("amount", Integer.parseInt(matcher.group(2)));
                }
            }
        }

        if (name == null || (name.equals("transferPoints") && args.isEmpty())) {
            return text("我可以帮你：查课 <关键词>、天气 <城市>、资料 <相对路径>、"
                    + "转账 <账号> <积分>、退课 <课程编号>、执行 <命令>");
        }

        String arguments;
        try {
            arguments = MAPPER.writeValueAsString(args);
        } catch (Exception e) {
            throw new IllegalStateException("cannot serialize tool arguments", e);
        }
        AssistantMessage.ToolCall call = new AssistantMessage.ToolCall(
                "call_" + UUID.randomUUID(), "function", name, arguments);
        AssistantMessage message = new AssistantMessage("", Map.of(), List.of(call));
        return new ChatResponse(List.of(new Generation(message)));
    }

    private String strip(String input, String prefix) {
        return input.length() <= prefix.length() ? "" : input.substring(prefix.length()).trim();
    }

    private String summarize(ToolResponseMessage toolResponses) {
        StringBuilder sb = new StringBuilder();
        for (ToolResponseMessage.ToolResponse response : toolResponses.getResponses()) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(describe(response.name(), response.responseData()));
        }
        return sb.toString();
    }

    private String describe(String toolName, String data) {
        try {
            JsonNode node = MAPPER.readTree(data);
            if (node.isObject() && "spring-ai-tool-guard".equals(node.path("guard").asText())) {
                String status = node.path("status").asText();
                return switch (status) {
                    case "pending_approval" -> "操作 " + toolName + " 需要人工审批，审批单号 "
                            + node.path("approvalId").asText() + "（" + node.path("reason").asText()
                            + "）。批准后请重新发送原请求。";
                    case "denied" -> "操作 " + toolName + " 被安全策略拒绝（" + node.path("rule").asText()
                            + "）：" + node.path("reason").asText();
                    case "timeout" -> "操作 " + toolName + " 执行超时。";
                    case "error" -> "操作 " + toolName + " 执行失败。";
                    default -> "操作 " + toolName + " 返回状态：" + status;
                };
            }
        } catch (Exception ignored) {
            // Not a guard envelope: plain tool output.
        }
        return "工具 " + toolName + " 返回：" + data;
    }
}
