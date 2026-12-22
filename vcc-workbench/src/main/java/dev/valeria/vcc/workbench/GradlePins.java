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

    /** Downloads one Gradle zip to a file. The caller checks its SHA-256. */
    public interface ZipSource {
        void download(URI url, Path target) throws Exception;
    }

    static final long MAX_ZIP = 500L * 1024 * 1024;

    /** From services.gradle.org, following its https redirects. The pinned SHA-256 decides whether the file is used, not the host. */
    static void download(URI url, Path target) throws Exception {
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build();
        HttpResponse<java.io.InputStream> r = http.send(HttpRequest.newBuilder(url).timeout(Duration.ofMinutes(10)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        try (java.io.InputStream in = r.body(); java.io.OutputStream out = Files.newOutputStream(target)) {
            if (r.statusCode() != 200) throw new WorkbenchException("gradle.org answered " + r.statusCode() + " for " + url + ".");
            byte[] buf = new byte[1 << 16];
            long total = 0;
            for (int n; (n = in.read(buf)) != -1; ) {
                total += n;
                if (total > MAX_ZIP) throw new WorkbenchException("The Gradle download is bigger than " + MAX_ZIP / (1024 * 1024) + " MB, so it was stopped.");
                out.write(buf, 0, n);
            }
        }
    }

    /**
     * Puts the pinned Gradle zip where the wrapper looks for it. The wrapper deletes its zip after unpacking, and the
     * unpacked copy is thrown away before every build, so without this only builds with internet could ever start.
     * The helper's own copy is in VCC\\downloads\\gradle, which no sandbox can touch, and is checked before every use.
     * Call after {@link #freshDistribution}, while the project's sandbox is reserved.
     */
    public static void supplyZip(Path base, Path project, Path gradleHome, boolean internet, ZipSource source) throws IOException, WorkbenchException {
        Properties p = load(base, project.resolve(PROPS));
        String url = p.getProperty("distributionUrl", ""), sha = p.getProperty("distributionSha256Sum", "").toLowerCase(java.util.Locale.ROOT);
        checksumUrl(url); // only gradle.org's own distributions
        if (!"GRADLE_USER_HOME".equals(p.getProperty("zipStoreBase", "GRADLE_USER_HOME")) || !"wrapper/dists".equals(p.getProperty("zipStorePath", "wrapper/dists"))) {
            throw new WorkbenchException("This project's " + PROPS + " keeps Gradle in a custom place (zipStoreBase/zipStorePath). Use the defaults: GRADLE_USER_HOME and wrapper/dists.");
        }
        String file = url.substring(url.lastIndexOf('/') + 1);
        Path store = base.resolve("downloads").resolve("gradle"), kept = store.resolve(file);
        dev.valeria.vcc.workbench.sandbox.Links.requireNone(base, kept);
        if (!Files.isRegularFile(kept) || !BuildFingerprint.sha256(kept).equals(sha)) {
            if (!internet) {
                throw new WorkbenchException("The helper has no checked copy of " + file + " yet, so an offline build can't start. Run this build once with internet: true (Sean allows it), then offline builds work.");
            }
            Files.createDirectories(store);
            Path part = store.resolve(file + ".part");
            try {
                source.download(URI.create(url), part);
                String got = BuildFingerprint.sha256(part);
                if (!got.equals(sha)) throw new WorkbenchException("The Gradle download doesn't match the pinned checksum (got " + got + ", pinned " + sha + "), so it was deleted and nothing was built.");
                Files.move(part, kept, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (WorkbenchException | IOException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException("Couldn't download " + url + ": " + e, e);
            } finally {
                Files.deleteIfExists(part);
            }
        }
        Path target = gradleHome.resolve("wrapper").resolve("dists").resolve(file.substring(0, file.length() - ".zip".length())).resolve(wrapperHash(url)).resolve(file);
        dev.valeria.vcc.workbench.sandbox.Links.requireNone(base, target);
        Files.createDirectories(target.getParent());
        SafeFiles.copy(kept, base, target);
    }

    /** The wrapper's folder name for a distribution: the MD5 of its URL in base 36 (a name, not a security check). */
    static String wrapperHash(String url) {
        try {
            byte[] md5 = java.security.MessageDigest.getInstance("MD5").digest(url.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return new java.math.BigInteger(1, md5).toString(36);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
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
