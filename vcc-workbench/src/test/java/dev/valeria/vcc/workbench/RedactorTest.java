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

    @Test public void hidesMoreSecretShapes() {
        hidden("cloning https://sean:hunter22@github.com/x.git", "hunter22");
        hidden("jwt eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U ok",
                "dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U");
        hidden("MODRINTH_TOKEN mrp_AbCdEf123456GhIjKl7890", "mrp_AbCdEf123456GhIjKl7890");
        hidden("key sk_live_51Habcdefghijklmnop", "sk_live_51Habcdefghijklmnop");
        hidden("slack xoxb-1234-5678-abcdefghij", "xoxb-1234-5678-abcdefghij");
        hidden("aws AKIAIOSFODNN7EXAMPLE", "AKIAIOSFODNN7EXAMPLE");
        hidden("--password hunter2", "hunter2");
        hidden("password hunter3", "hunter3");
        hidden("header X-Api-Key abcdef1234567890abcdef12", "abcdef1234567890abcdef12");
    }

    @Test(timeout = 3000) public void longHostileLinesStayFast() {
        StringBuilder a = new StringBuilder();
        while (a.length() < 200_000) a.append("token");
        Redactor.redact(a.toString());
        Redactor.redact("a".repeat(200_000));
        Redactor.redact("password=".repeat(20_000));
    }

    @Test public void cutsVeryLongLines() {
        String out = Redactor.redact("x".repeat(10_000));
        assertTrue(out.length() < 5_000);
        assertTrue(out.endsWith("(line cut)"));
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
