package dev.valeria.vcc.workbench;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hides passwords, tokens and keys before anything is logged or returned.
 * Every pattern has bounded repetition and lines are cut at {@link #MAX_LINE}, so a hostile line can't stall it.
 */
public final class Redactor {
    static final int MAX_LINE = 4096;
    private static final String MASK = "***";
    private static final String SECRET_WORD = "(?:password|passwd|pwd|secret|token|api[_-]?key|apikey|access[_-]?key|private[_-]?key|credential|auth)";

    /** Each pattern's group 1, when present, is kept; the rest of the match becomes ***. */
    private static final Pattern[] PATTERNS = {
            Pattern.compile("gh[pousr]_[A-Za-z0-9]{20,255}+"),
            Pattern.compile("github_pat_[A-Za-z0-9_]{20,255}+"),
            Pattern.compile("(?:mrp|sk_live|sk_test|rk_live|glpat|npm)_[A-Za-z0-9_-]{8,255}+"),
            Pattern.compile("xox[abpors]-[A-Za-z0-9-]{8,255}+"),
            Pattern.compile("(?:AKIA|ASIA)[0-9A-Z]{16}"),
            Pattern.compile("eyJ[A-Za-z0-9_-]{5,2048}+\\.[A-Za-z0-9_-]{5,2048}+\\.[A-Za-z0-9_-]{5,2048}+"),
            // user:password@ in URLs
            Pattern.compile("(://[^/\\s:@]{1,256}+:)[^@\\s/]{1,256}+(?=@)"),
            Pattern.compile("(?i)(authorization\\s{0,4}+[:=]\\s{0,4}+(?:(?:bearer|basic|token)\\s{1,4}+)?)[^\\s\"']{1,4096}+"),
            // secret word, optional rest of a key name, then = or :
            Pattern.compile("(?i)(" + SECRET_WORD + "[\\w.\\-]{0,64}+\"?\\s{0,4}+[:=]\\s{0,4}+\"?)[^\\s\"',;]{1,1024}+"),
            // --password value, password value
            Pattern.compile("(?i)((?<![\\w.])-{0,2}(?:password|passwd|pwd|secret|token|api[_-]?key)\\s{1,4}+)[^\\s\"',;:=-][^\\s\"',;]{0,1023}+"),
            // long base64-like runs (keys, encoded credentials)
            Pattern.compile("(?<![A-Za-z0-9+/=_\\\\.-])[A-Za-z0-9+/]{40,4096}+={0,2}(?![A-Za-z0-9+/=])"),
    };
    private static final Pattern SECRET_KEY = Pattern.compile("(?i).{0,64}" + SECRET_WORD + ".{0,64}");

    private Redactor() {}

    public static String redact(String s) {
        if (s == null || s.isEmpty()) return s;
        String out = s.length() > MAX_LINE ? s.substring(0, MAX_LINE) + "...(line cut)" : s;
        for (Pattern p : PATTERNS) {
            Matcher m = p.matcher(out);
            StringBuilder b = new StringBuilder();
            boolean any = false;
            while (m.find()) {
                any = true;
                String keep = m.groupCount() >= 1 && m.group(1) != null ? m.group(1) : "";
                m.appendReplacement(b, Matcher.quoteReplacement(keep + MASK));
            }
            if (any) {
                m.appendTail(b);
                out = b.toString();
            }
        }
        return out;
    }

    public static JsonElement redact(JsonElement e) {
        if (e == null || e.isJsonNull()) return e;
        if (e.isJsonObject()) {
            JsonObject o = new JsonObject();
            for (Map.Entry<String, JsonElement> m : e.getAsJsonObject().entrySet()) {
                boolean secretKey = m.getKey().length() <= 128 && SECRET_KEY.matcher(m.getKey()).matches()
                        && m.getValue().isJsonPrimitive();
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
