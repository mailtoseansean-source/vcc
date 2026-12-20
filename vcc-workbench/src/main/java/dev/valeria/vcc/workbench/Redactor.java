package dev.valeria.vcc.workbench;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Hides passwords, tokens and keys before anything is logged or returned. */
public final class Redactor {
    private static final String MASK = "***";
    private static final String SECRET_WORD = "(?:password|passwd|pwd|secret|token|api[_-]?key|apikey|access[_-]?key|private[_-]?key|credential|auth)";
    private static final Pattern[] VALUE_PATTERNS = {
            Pattern.compile("gh[pousr]_[A-Za-z0-9]{20,}"),
            Pattern.compile("github_pat_[A-Za-z0-9_]{20,}"),
            Pattern.compile("(?i)(authorization\\s*[:=]\\s*(?:bearer|basic|token)?\\s*)[^\\s\"']+"),
            // name=value or name: value where the name contains a secret word; quotes optional
            Pattern.compile("(?i)([\\w.\\-]*" + SECRET_WORD + "[\\w.\\-]*\"?\\s*[:=]\\s*\"?)([^\\s\"',;]+)"),
            // long base64-like runs (keys, encoded credentials)
            Pattern.compile("(?<![A-Za-z0-9+/=_\\\\.-])[A-Za-z0-9+/]{40,}={0,2}(?![A-Za-z0-9+/=])"),
    };
    private static final Pattern SECRET_KEY = Pattern.compile("(?i).*" + SECRET_WORD + ".*");

    private Redactor() {}

    public static String redact(String s) {
        if (s == null || s.isEmpty()) return s;
        String out = s;
        for (Pattern p : VALUE_PATTERNS) {
            Matcher m = p.matcher(out);
            StringBuilder b = new StringBuilder();
            while (m.find()) {
                String keep = m.groupCount() >= 1 && m.group(1) != null ? m.group(1) : "";
                m.appendReplacement(b, Matcher.quoteReplacement(keep + MASK));
            }
            m.appendTail(b);
            out = b.toString();
        }
        return out;
    }

    public static JsonElement redact(JsonElement e) {
        if (e == null || e.isJsonNull()) return e;
        if (e.isJsonObject()) {
            JsonObject o = new JsonObject();
            for (Map.Entry<String, JsonElement> m : e.getAsJsonObject().entrySet()) {
                boolean secretKey = SECRET_KEY.matcher(m.getKey()).matches() && m.getValue().isJsonPrimitive();
                o.add(m.getKey(), secretKey ? new JsonPrimitive(MASK) : redact(m.getValue()));
            }
            return o;
        }
        if (e.isJsonArray()) {
            JsonArray a = new JsonArray();
            for (JsonElement x : e.getAsJsonArray()) a.add(redact(x));
            return a;
        }
        JsonPrimitive p = e.getAsJsonPrimitive();
        return p.isString() ? new JsonPrimitive(redact(p.getAsString())) : p;
    }
}
