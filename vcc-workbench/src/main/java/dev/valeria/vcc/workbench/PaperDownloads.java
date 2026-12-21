package dev.valeria.vcc.workbench;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Set;

/** Paper server jars from PaperMC's own download service (fill.papermc.io), checked against its SHA-256. */
public final class PaperDownloads {
    static final Set<String> HOSTS = Set.of("fill.papermc.io", "fill-data.papermc.io");
    static final String USER_AGENT = "vcc-workbench/0.2.2 (https://github.com/mailtoseansean-source/vcc)";

    public record Build(int number, String fileName, URI url, String sha256, long size) {}

    private PaperDownloads() {}

    public static void checkVersion(String version) throws WorkbenchException {
        if (version == null || !version.matches("[0-9]{1,2}\\.[0-9]{1,3}(\\.[0-9]{1,3})?")) {
            throw new WorkbenchException("\"" + version + "\" isn't a Minecraft version like 1.21.11.");
        }
    }

    public static URI buildsUrl(String version) {
        return URI.create("https://fill.papermc.io/v3/projects/paper/versions/" + version + "/builds");
    }

    /** The newest STABLE build in a builds list, with every field checked. */
    public static Build latestStable(String version, String buildsJson) throws WorkbenchException {
        checkVersion(version);
        JsonElement root;
        try {
            root = JsonParser.parseString(buildsJson);
        } catch (RuntimeException e) {
            throw new WorkbenchException("PaperMC's answer wasn't readable.");
        }
        if (!root.isJsonArray()) throw new WorkbenchException("PaperMC has no builds listed for " + version + ".");
        JsonObject best = null;
        for (JsonElement e : (JsonArray) root) {
            if (!e.isJsonObject()) continue;
            JsonObject b = e.getAsJsonObject();
            if (!b.has("channel") || !"STABLE".equals(b.get("channel").getAsString()) || !b.has("id")) continue;
            if (best == null || b.get("id").getAsInt() > best.get("id").getAsInt()) best = b;
        }
        if (best == null) throw new WorkbenchException("PaperMC has no stable build for " + version + " yet.");
        try {
            JsonObject d = best.getAsJsonObject("downloads").getAsJsonObject("server:default");
            String name = d.get("name").getAsString();
            URI url = URI.create(d.get("url").getAsString());
            String sha = d.getAsJsonObject("checksums").get("sha256").getAsString().toLowerCase(java.util.Locale.ROOT);
            long size = d.get("size").getAsLong();
            if (!"https".equals(url.getScheme()) || !HOSTS.contains(url.getHost())) {
                throw new WorkbenchException("The download address isn't PaperMC's own (" + url.getHost() + "), so it's refused.");
            }
            if (!name.matches("paper-[0-9.]{1,12}-[0-9]{1,6}\\.jar")) throw new WorkbenchException("Unexpected file name \"" + name + "\".");
            if (!sha.matches("[0-9a-f]{64}")) throw new WorkbenchException("PaperMC gave no SHA-256 checksum, so the download is refused.");
            if (size <= 0 || size > 500L * 1024 * 1024) throw new WorkbenchException("Unexpected file size " + size + ".");
            return new Build(best.get("id").getAsInt(), name, url, sha, size);
        } catch (WorkbenchException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new WorkbenchException("PaperMC's build entry is missing fields: " + e.getMessage());
        }
    }

    public static String fetchBuildsJson(HttpClient http, String version) throws IOException, InterruptedException, WorkbenchException {
        checkVersion(version);
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(buildsUrl(version)).header("User-Agent", USER_AGENT)
                .timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() == 404) throw new WorkbenchException("PaperMC doesn't know Minecraft " + version + ".");
        if (r.statusCode() != 200) throw new WorkbenchException("PaperMC answered " + r.statusCode() + ".");
        return r.body();
    }

    /** Downloads into {@code downloadsDir}, checks size and SHA-256, and only then gives the file its real name. */
    public static Path download(HttpClient http, Build b, Path downloadsDir) throws IOException, InterruptedException, WorkbenchException {
        Files.createDirectories(downloadsDir);
        Path target = downloadsDir.resolve(b.fileName());
        if (Files.exists(target) && BuildFingerprint.sha256(Files.readAllBytes(target)).equals(b.sha256())) return target;
        Path part = downloadsDir.resolve(b.fileName() + ".part");
        HttpResponse<InputStream> r = http.send(HttpRequest.newBuilder(b.url()).header("User-Agent", USER_AGENT)
                .timeout(Duration.ofMinutes(10)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        if (r.statusCode() != 200) throw new WorkbenchException("The download answered " + r.statusCode() + ".");
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        long total = 0;
        try (InputStream in = r.body(); OutputStream out = Files.newOutputStream(part)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > b.size()) throw new WorkbenchException("The download is bigger than PaperMC said; stopped.");
                md.update(buf, 0, n);
                out.write(buf, 0, n);
            }
        } catch (WorkbenchException | IOException e) {
            Files.deleteIfExists(part);
            throw e;
        }
        String got = HexFormat.of().formatHex(md.digest());
        if (total != b.size() || !got.equals(b.sha256())) {
            Files.deleteIfExists(part);
            throw new WorkbenchException("The downloaded file doesn't match PaperMC's checksum, so it was deleted.");
        }
        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        return target;
    }
}
