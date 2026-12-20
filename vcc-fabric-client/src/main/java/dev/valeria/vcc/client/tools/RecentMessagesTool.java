package dev.valeria.vcc.client.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.valeria.vcc.client.MessageLog;
import dev.valeria.vcc.client.VccContext;
import dev.valeria.vcc.core.tools.ToolDefinition;
import dev.valeria.vcc.core.tools.ToolHandler;
import dev.valeria.vcc.core.tools.ToolResult;

public final class RecentMessagesTool {
    private RecentMessagesTool() {}

    public static ToolDefinition definition() {
        return new ToolDefinition("recent_messages",
                "The last chat lines Sean's client received (up to 100), oldest first, each tagged system (command feedback, "
                        + "server messages), chat (players) or actionbar.",
                ToolSupport.schema("{\"type\":\"object\",\"properties\":{\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":100}},\"additionalProperties\":false}"),
                true, false);
    }

    public static ToolHandler handler(VccContext ctx) {
        return args -> {
            int limit = ToolSupport.intArg(args, "limit", 20, 1, 100);
            JsonArray out = new JsonArray();
            for (MessageLog.Line l : ctx.messages.last(limit)) {
                JsonObject o = new JsonObject();
                o.addProperty("ts", l.ts().toString());
                o.addProperty("kind", l.kind());
                o.addProperty("text", l.text());
                out.add(o);
            }
            return ToolResult.text(out.toString());
        };
    }
}
