package dev.valeria.vcc.core.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.Base64;

/** An MCP tool result: text and image content items plus the isError flag. */
public final class ToolResult {
    private final JsonArray content;
    private final boolean error;

    private ToolResult(JsonArray content, boolean error) {
        this.content = content;
        this.error = error;
    }

    public static ToolResult text(String text) {
        JsonArray c = new JsonArray();
        c.add(textItem(text));
        return new ToolResult(c, false);
    }

    public static ToolResult image(byte[] png, String caption) {
        JsonArray c = new JsonArray();
        if (caption != null && !caption.isEmpty()) c.add(textItem(caption));
        JsonObject img = new JsonObject();
        img.addProperty("type", "image");
        img.addProperty("data", Base64.getEncoder().encodeToString(png));
        img.addProperty("mimeType", "image/png");
        c.add(img);
        return new ToolResult(c, false);
    }

    /** A summary line, then a caption and an image for each view. */
    public static ToolResult images(java.util.List<byte[]> pngs, java.util.List<String> captions, String summary) {
        JsonArray c = new JsonArray();
        c.add(textItem(summary));
        for (int i = 0; i < pngs.size(); i++) {
            c.add(textItem(i < captions.size() ? captions.get(i) : "view " + (i + 1)));
            JsonObject img = new JsonObject();
            img.addProperty("type", "image");
            img.addProperty("data", Base64.getEncoder().encodeToString(pngs.get(i)));
            img.addProperty("mimeType", "image/png");
            c.add(img);
        }
        return new ToolResult(c, false);
    }

    public static ToolResult error(String message) {
        JsonArray c = new JsonArray();
        c.add(textItem(message));
        return new ToolResult(c, true);
    }

    private static JsonObject textItem(String text) {
        JsonObject t = new JsonObject();
        t.addProperty("type", "text");
        t.addProperty("text", text);
        return t;
    }

    public boolean isError() {
        return error;
    }

    /** First text item, or "" when there is none. Used for logs. */
    public String firstText() {
        for (var e : content) {
            JsonObject o = e.getAsJsonObject();
            if ("text".equals(o.get("type").getAsString())) return o.get("text").getAsString();
        }
        return "";
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.add("content", content.deepCopy());
        o.addProperty("isError", error);
        return o;
    }
}
