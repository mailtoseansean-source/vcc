package dev.valeria.vcc.workbench;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import static org.junit.Assert.*;

public class RedactorTest {
    private static void hidden(String input, String secret) {
        String out = Redactor.redact(input);
        assertFalse("leaked in: " + out, out.contains(secret));
        assertTrue(out.contains("***"));
    }

    @Test public void hidesGithubTokens() {
        hidden("token ghp_abcdefghijklmnopqrstuvwxyz0123456789 used", "ghp_abcdefghijklmnopqrstuvwxyz0123456789");
        hidden("github_pat_11ABCDEFG0123456789_abcdefghijklmnopqrstuvwxyz", "github_pat_11ABCDEFG");
    }

    @Test public void hidesKeyValueSecrets() {
        hidden("password=hunter2", "hunter2");
        hidden("RCON_PASSWORD: s3cret!", "s3cret!");
        hidden("api_key = abc123xyz", "abc123xyz");
        hidden("-Dmy.secret.value=topsecret", "topsecret");
        hidden("\"token\":\"abc.def\"", "abc.def");
    }

    @Test public void hidesAuthorizationHeaders() {
        hidden("Authorization: Bearer eyJhbGciOi.payload.sig", "eyJhbGciOi.payload.sig");
    }

    @Test public void hidesLongBase64Runs() {
        hidden("blob QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVphYmNkZWZnaGlqa2xtbm9w end",
                "QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVphYmNkZWZnaGlqa2xtbm9w");
    }

    @Test public void leavesOrdinaryBuildOutputAlone() {
        String line = "> Task :vcc-core:compileJava UP-TO-DATE  BUILD SUCCESSFUL in 4s (12 actionable tasks)";
        assertEquals(line, Redactor.redact(line));
        String path = "C:\\Users\\mailt\\VCC\\source\\vcc\\vcc-core\\build\\libs\\vcc-core-0.2.0.jar";
        assertEquals(path, Redactor.redact(path));
    }

    @Test public void redactsJsonByKeyAndValue() {
        JsonObject o = JsonParser.parseString("{\"Token\":\"plain\",\"args\":{\"cmd\":\"x password=pw1\"},\"n\":3}").getAsJsonObject();
        String s = Redactor.redact(o).toString();
        assertFalse(s, s.contains("plain"));
        assertFalse(s, s.contains("pw1"));
        assertTrue(s.contains("\"n\":3"));
    }
}
