package dev.valeria.vcc.workbench;

import dev.valeria.vcc.workbench.sandbox.SafeFiles;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Every project builds with pinned inputs: the Gradle download is checked against gradle.org's SHA-256
 * (distributionSha256Sum in gradle-wrapper.properties), and every dependency against
 * gradle/verification-metadata.xml. gradle_pin records both once, with internet and Sean's Allow.
 */
public final class GradlePins {
    static final String PROPS = "gradle/wrapper/gradle-wrapper.properties";
    static final String METADATA = "gradle/verification-metadata.xml";

    private GradlePins() {}

    /** What's missing, in plain words; empty when the project is pinned. */
    public static List<String> missing(Path base, Path project) throws IOException, WorkbenchException {
        List<String> out = new ArrayList<>();
        Path props = project.resolve(PROPS);
        if (!Files.isRegularFile(props)) {
            out.add("there is no " + PROPS);
        } else {
            Properties p = load(base, props);
            if (!String.valueOf(p.getProperty("distributionSha256Sum", "")).matches("[0-9a-fA-F]{64}")) {
                out.add("the Gradle download isn't pinned (no distributionSha256Sum in " + PROPS + ")");
            }
        }
        if (!Files.isRegularFile(project.resolve(METADATA))) out.add("dependencies aren't verified (no " + METADATA + ")");
        return out;
    }

    static Properties load(Path base, Path props) throws IOException, WorkbenchException {
        Properties p = new Properties();
        p.load(new StringReader(SafeFiles.read(base, props)));
        return p;
    }

    /** The official checksum URL for the wrapper's Gradle distribution; only gradle.org distributions are accepted. */
    public static URI checksumUrl(String distributionUrl) throws WorkbenchException {
        if (distributionUrl == null || !distributionUrl.matches("https://services\\.gradle\\.org/distributions/gradle-[0-9][0-9A-Za-z.\\-]{0,40}-(bin|all)\\.zip")) {
            throw new WorkbenchException("Only Gradle distributions from https://services.gradle.org/distributions/ can be pinned, got " + distributionUrl + ".");
        }
        return URI.create(distributionUrl + ".sha256");
    }

    /** Fetches the SHA-256 from gradle.org, following one redirect to downloads.gradle.org only. */
    public static String fetchSha(HttpClient http, URI url) throws IOException, InterruptedException, WorkbenchException {
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() / 100 == 3) {
            URI next = URI.create(r.headers().firstValue("location").orElse(""));
            if (!"https".equals(next.getScheme()) || !"downloads.gradle.org".equals(next.getHost())) {
                throw new WorkbenchException("gradle.org redirected to " + next + ", which isn't gradle.org's download host.");
            }
            r = http.send(HttpRequest.newBuilder(next).timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofString());
        }
        String sha = r.body().strip().toLowerCase(java.util.Locale.ROOT);
        if (r.statusCode() != 200 || !sha.matches("[0-9a-f]{64}")) throw new WorkbenchException("gradle.org didn't return a SHA-256 for " + url + ".");
        return sha;
    }

    /**
     * Before every build: the Gradle download in this project's Gradle home must still match the pinned SHA-256
     * (a mismatching or unknown zip is deleted, so the next internet build downloads and checks it again), and the
     * unpacked copy is removed so the wrapper unpacks it fresh from the checked zip. Earlier builds could have
     * changed the unpacked files; they can't change a zip without the check noticing.
     * Returns a short note for the build report.
     */
    public static String freshDistribution(Path base, Path project, Path gradleHome) throws IOException, WorkbenchException {
        String sha = load(base, project.resolve(PROPS)).getProperty("distributionSha256Sum", "").toLowerCase(java.util.Locale.ROOT);
        Path dists = gradleHome.resolve("wrapper").resolve("dists");
        // Everything under the Gradle home is sandbox-writable: never enter a link or junction, only remove it.
        if (!dev.valeria.vcc.workbench.sandbox.Links.isPlainDir(gradleHome) || !dev.valeria.vcc.workbench.sandbox.Links.isPlainDir(gradleHome.resolve("wrapper"))) return "";
        if (!dev.valeria.vcc.workbench.sandbox.Links.isPlainDir(dists)) {
            if (dev.valeria.vcc.workbench.sandbox.Links.isLinkLike(dists)) Files.delete(dists);
            return "";
        }
        int verified = 0, removed = 0;
        try (var names = Files.list(dists)) {
            for (Path name : names.toList()) {
                if (!dev.valeria.vcc.workbench.sandbox.Links.isPlainDir(name)) {
                    if (dev.valeria.vcc.workbench.sandbox.Links.isLinkLike(name)) Files.delete(name);
                    continue;
                }
                try (var hashes = Files.list(name)) {
                    for (Path h : hashes.toList()) {
                        if (!dev.valeria.vcc.workbench.sandbox.Links.isPlainDir(h)) {
                            if (dev.valeria.vcc.workbench.sandbox.Links.isLinkLike(h)) Files.delete(h);
                            continue;
                        }
                        try (var items = Files.list(h)) {
                            for (Path item : items.toList()) {
                                String n = item.getFileName().toString();
                                if (n.endsWith(".zip") && Files.isRegularFile(item, java.nio.file.LinkOption.NOFOLLOW_LINKS) && !dev.valeria.vcc.workbench.sandbox.Links.isLinkLike(item)) {
                                    if (BuildFingerprint.sha256(item).equals(sha)) {
                                        verified++;
                                    } else {
                                        Files.delete(item);
                                        removed++;
                                    }
                                } else if (!n.endsWith(".lck")) {
                                    deleteTree(item); // the unpacked Gradle and its .ok marker: unpacked again from the checked zip
                                }
                            }
                        }
                    }
                }
            }
        }
        return removed > 0 ? "Removed " + removed + " Gradle download(s) that didn't match the pinned checksum.\n" : verified > 0 ? "" : "";
    }

    private static void deleteTree(Path p) throws IOException {
        dev.valeria.vcc.workbench.sandbox.Links.deleteTree(p);
    }

    /** Writes distributionSha256Sum into the wrapper properties, keeping every other line. */
    public static void pinWrapper(Path base, Path project, String sha) throws IOException, WorkbenchException {
        Path props = project.resolve(PROPS);
        List<String> lines = new ArrayList<>(SafeFiles.read(base, props).lines().filter(l -> !l.trim().startsWith("distributionSha256Sum")).toList());
        lines.add("distributionSha256Sum=" + sha);
        SafeFiles.write(base, props, String.join("\n", lines) + "\n");
    }
}
