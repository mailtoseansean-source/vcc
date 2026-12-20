package dev.valeria.vcc.core.tools;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.Base64;

import static org.junit.Assert.*;

public class ToolRegistryTest {
    private static ToolDefinition def(String name, boolean readOnly) {
        JsonObject schema = JsonParser.parseString("{\"type\":\"object\",\"properties\":{}}").getAsJsonObject();
        return new ToolDefinition(name, "desc of " + name, schema, readOnly, !readOnly);
    }

    @Test(expected = IllegalArgumentException.class)
    public void registerDuplicateNameThrows() {
        ToolRegistry r = new ToolRegistry();
        r.register(def("a", true), args -> ToolResult.text("x"));
        r.register(def("a", true), args -> ToolResult.text("y"));
    }

    @Test
    public void listJsonCarriesAnnotations() {
        ToolRegistry r = new ToolRegistry();
        r.register(def("look", true), args -> ToolResult.text("x"));
        JsonArray list = r.listJson();
        assertEquals(1, list.size());
        JsonObject t = list.get(0).getAsJsonObject();
        assertEquals("look", t.get("name").getAsString());
        assertEquals("desc of look", t.get("description").getAsString());
        assertEquals("object", t.getAsJsonObject("inputSchema").get("type").getAsString());
        assertTrue(t.getAsJsonObject("annotations").get("readOnlyHint").getAsBoolean());
        assertFalse(t.getAsJsonObject("annotations").get("destructiveHint").getAsBoolean());
    }

    @Test
    public void listKeepsRegistrationOrder() {
        ToolRegistry r = new ToolRegistry();
        r.register(def("b", true), args -> ToolResult.text("x"));
        r.register(def("a", true), args -> ToolResult.text("x"));
        assertEquals("b", r.listJson().get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test
    public void callRoutesToHandler() throws Exception {
        ToolRegistry r = new ToolRegistry();
        r.register(def("hello", true), args -> ToolResult.text("hi"));
        ToolResult res = r.call("hello", new JsonObject());
        assertFalse(res.isError());
        assertEquals(JsonParser.parseString("{\"content\":[{\"type\":\"text\",\"text\":\"hi\"}],\"isError\":false}"), res.toJson());
    }

    @Test
    public void handlerExceptionBecomesErrorResult() throws Exception {
        ToolRegistry r = new ToolRegistry();
        r.register(def("bad", true), args -> { throw new IllegalStateException("boom"); });
        ToolResult res = r.call("bad", new JsonObject());
        assertTrue(res.isError());
        assertTrue(res.toJson().toString().contains("boom"));
    }

    @Test(expected = UnknownToolException.class)
    public void unknownToolThrows() throws Exception {
        new ToolRegistry().call("nope", new JsonObject());
    }

    @Test
    public void imageResultHasBase64Png() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};
        JsonObject json = ToolResult.image(png, "x").toJson();
        JsonArray content = json.getAsJsonArray("content");
        JsonObject img = null;
        for (var e : content) if ("image".equals(e.getAsJsonObject().get("type").getAsString())) img = e.getAsJsonObject();
        assertNotNull(img);
        assertEquals("image/png", img.get("mimeType").getAsString());
        assertArrayEquals(png, Base64.getDecoder().decode(img.get("data").getAsString()));
        assertTrue(json.toString().contains("\"x\""));
    }

    @Test
    public void errorResultIsError() {
        JsonObject json = ToolResult.error("Not in a world").toJson();
        assertTrue(json.get("isError").getAsBoolean());
        assertEquals("Not in a world", json.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString());
    }

    @Test
    public void severalImagesWithCaptions() {
        JsonObject json = ToolResult.images(java.util.List.of(new byte[]{1}, new byte[]{2}), java.util.List.of("north-west", "top"), "2 views").toJson();
        JsonArray c = json.getAsJsonArray("content");
        assertEquals(5, c.size()); // summary, then caption + image per view
        assertEquals("2 views", c.get(0).getAsJsonObject().get("text").getAsString());
        assertEquals("north-west", c.get(1).getAsJsonObject().get("text").getAsString());
        assertEquals("image", c.get(2).getAsJsonObject().get("type").getAsString());
        assertEquals("image", c.get(4).getAsJsonObject().get("type").getAsString());
    }
}
