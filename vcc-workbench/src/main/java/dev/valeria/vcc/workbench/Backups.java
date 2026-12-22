package dev.valeria.vcc.workbench;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import dev.valeria.vcc.workbench.sandbox.Links;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Plain zip backups in VCC\backups, a folder no sandbox can write. A target is one project ("plugins/hello"), one test
 * server ("test-servers/test1") or "assets" (models, textures, resource packs, schematics and docs together).
 * The caller makes sure nothing runs in the target's sandbox while it is copied or restored.
 */
public final class Backups {
    static final List<String> ASSETS = List.of("models", "textures", "resourcepacks", "schematics", "docs");
    private static final Pattern TARGET = Pattern.compile("assets|(plugins|mods|source|test-servers)/[A-Za-z0-9_-][A-Za-z0-9._-]{0,99}");
    private static final Pattern ID = Pattern.compile("(assets|(?:plugins|mods|source|test-servers)/[A-Za-z0-9_-][A-Za-z0-9._-]{0,99})/([0-9]{8}-[0-9]{6}-[a-z-]{1,24}[0-9]{0,4})");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /** Restored files wait here, inside the target, so on Windows they get the target's own permissions. */
    private static final String STAGING = ".vcc-restore";

    /** What is known about one backup; stored next to its zip. */
    public record Entry(String id, String target, String reason, long time, int files, int skippedLinks, long bytes,
                        String sha256, String listing, boolean pinned) {}

    /** An unfinished restore: enough to undo it after a crash. */
    private record Journal(String target, List<String> names, boolean done) {}

    private record Item(String name, Path file, long size, long modified) {} // file == null: an empty folder

    private record Listing(List<Item> items, int links, long bytes, String hash) {}

    private final Path root, dir, journal;
    private final Settings settings;
    private final Clock clock;
    private final LongSupplier free;
    /** Tests: runs before every move of a restore. */
    Runnable beforeMove = () -> {};

    public Backups(Path root, Settings settings, Clock clock, LongSupplier freeBytes) {
        this.root = root;
        this.dir = root.resolve("backups");
        this.journal = dir.resolve("restore-in-progress.json");
        this.settings = settings;
        this.clock = clock;
        this.free = freeBytes;
    }

    // ---- making ----

    /** Backs the target up, or returns empty when nothing changed since its last backup (or it has no files). */
    public synchronized Optional<Entry> create(String target, String reason) throws WorkbenchException, IOException {
        recover();
        Path folder = folder(target);
        if (!target.equals("assets") && !Links.isPlainDir(folder)) throw new WorkbenchException("There's no folder " + target + " to back up.");
        Links.requireNone(root, folder);
        Listing l = listing(target, folder);
        if (l.items.isEmpty()) return Optional.empty();
        List<Entry> all = list();
        Optional<Entry> last = all.stream().filter(e -> e.target.equals(target)).reduce((a, b) -> b);
        if (last.isPresent() && last.get().listing.equals(l.hash)) return Optional.empty();
        if (free.getAsLong() - l.bytes < settings.minFreeBytes()) {
            throw new WorkbenchException("Not enough free space to back up " + target + " (" + mb(l.bytes) + ") and keep " + mb(settings.minFreeBytes()) + " free.");
        }
        Path set = dir.resolve(target);
        Links.requireNone(root, set);
        Files.createDirectories(set);
        long now = clock.millis();
        String stamp = LocalDateTime.ofInstant(clock.instant(), clock.getZone()).format(STAMP) + "-" + reason;
        String name = stamp;
        for (int i = 2; Files.exists(set.resolve(name + ".zip")); i++) name = stamp + i;
        Path part = set.resolve(name + ".zip.part"), zip = set.resolve(name + ".zip");
        try {
            write(l, part);
            Entry e = new Entry(target + "/" + name, target, reason, now, (int) l.items.stream().filter(i -> i.file != null).count(), l.links,
                    Files.size(part), BuildFingerprint.sha256(part), l.hash, false);
            List<Entry> old = toRemove(all, e);
            save(e); // a note without its zip is ignored, so a crash between the two leaves nothing wrong
            Files.move(part, zip);
            for (Entry o : old) delete(o);
            return Optional.of(e);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private static void write(Listing l, Path part) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), 1 << 16), StandardCharsets.UTF_8)) {
            z.setLevel(Deflater.BEST_SPEED);
            byte[] buf = new byte[1 << 16];
            for (Item i : l.items) {
                ZipEntry e = new ZipEntry(i.name);
                e.setLastModifiedTime(FileTime.fromMillis(i.modified));
                z.putNextEntry(e);
                if (i.file != null) {
                    try (InputStream in = Files.newInputStream(i.file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                        for (int n; (n = in.read(buf)) > 0; ) z.write(buf, 0, n);
                    }
                }
                z.closeEntry();
            }
        }
    }

    /** Older backups that must go for this new one: over the count for its target, then oldest first over the total cap. */
    private List<Entry> toRemove(List<Entry> all, Entry fresh) throws WorkbenchException {
        int keep = fresh.target.startsWith("test-servers/") ? settings.serverBackups() : settings.projectBackups();
        List<Entry> left = new ArrayList<>(all);
        List<Entry> out = new ArrayList<>();
        List<Entry> same = left.stream().filter(e -> e.target.equals(fresh.target) && !e.pinned).toList();
        for (Entry e : same.subList(0, Math.max(0, same.size() + 1 - keep))) {
            out.add(e);
            left.remove(e);
        }
        long total = fresh.bytes + left.stream().mapToLong(Entry::bytes).sum();
        for (Entry e : List.copyOf(left)) {
            if (total <= settings.capBytes()) break;
            boolean lastOfAnother = !e.target.equals(fresh.target)
                    && left.stream().filter(x -> x.target.equals(e.target)).count() == 1;
            if (e.pinned || lastOfAnother) continue;
            out.add(e);
            left.remove(e);
            total -= e.bytes;
        }
        if (total > settings.capBytes()) {
            throw new WorkbenchException("The backup of " + fresh.target + " (" + mb(fresh.bytes) + ") doesn't fit under the " + mb(settings.capBytes())
                    + " cap without deleting pinned backups or another folder's only backup. Unpin one, or raise backup.cap.gb in " + Settings.FILE + ".");
        }
        return out;
    }

    private Listing listing(String target, Path folder) throws IOException {
        TreeMap<String, Item> items = new TreeMap<>();
        int[] links = {0};
        List<Path> starts = target.equals("assets") ? ASSETS.stream().map(folder::resolve).toList() : List.of(folder);
        for (Path start : starts) {
            if (!Links.isPlainDir(start)) continue;
            Files.walkFileTree(start, new SimpleFileVisitor<>() {
                @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                    if (d.equals(folder)) return FileVisitResult.CONTINUE;
                    if (left(target, folder, d)) return FileVisitResult.SKIP_SUBTREE;
                    if (a.isSymbolicLink() || a.isOther()) {
                        links[0]++;
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    try (Stream<Path> s = Files.list(d)) {
                        if (s.findAny().isEmpty() && !d.equals(start)) items.put(rel(folder, d) + "/", new Item(rel(folder, d) + "/", null, 0, 0));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) {
                    if (left(target, folder, f)) return FileVisitResult.CONTINUE;
                    if (!a.isRegularFile()) {
                        links[0]++;
                        return FileVisitResult.CONTINUE;
                    }
                    items.put(rel(folder, f), new Item(rel(folder, f), f, a.size(), a.lastModifiedTime().toMillis()));
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        StringBuilder b = new StringBuilder();
        long bytes = 0;
        for (Item i : items.values()) {
            b.append(i.name).append('\n').append(i.size).append('\n').append(i.modified).append('\n');
            bytes += i.size;
        }
        return new Listing(List.copyOf(items.values()), links[0], bytes, BuildFingerprint.sha256(b.toString().getBytes(StandardCharsets.UTF_8)));
    }

    /** Left out of backups, and left alone by a restore. */
    private static boolean left(String target, Path folder, Path p) {
        if (p.getFileName().toString().equals(STAGING)) return true;
        if (target.equals("assets")) return p.getParent().equals(folder) && !ASSETS.contains(p.getFileName().toString());
        return target.startsWith("test-servers/") ? Regenerable.inServer(folder, p) : Regenerable.inProject(folder, p);
    }

    // ---- reading ----

    /** Every backup, oldest first. */
    public synchronized List<Entry> list() throws IOException {
        List<Entry> out = new ArrayList<>();
        for (Path set : sets()) {
            try (Stream<Path> s = Files.list(set)) {
                for (Path f : s.filter(x -> x.getFileName().toString().endsWith(".json")).toList()) {
                    try {
                        Entry e = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Entry.class);
                        if (e != null && e.id != null && ID.matcher(e.id).matches() && e.listing != null && Files.isRegularFile(file(e.id))) out.add(e);
                    } catch (JsonParseException e) {
                        System.err.println("[vcc-workbench] ignoring the unreadable backup note " + f);
                    }
                }
            }
        }
        out.sort(Comparator.comparingLong(Entry::time).thenComparing(Entry::id));
        return out;
    }

    private List<Path> sets() throws IOException {
        List<Path> out = new ArrayList<>();
        if (Links.isPlainDir(dir.resolve("assets"))) out.add(dir.resolve("assets"));
        for (String kind : List.of("plugins", "mods", "source", "test-servers")) {
            if (!Links.isPlainDir(dir.resolve(kind))) continue;
            try (Stream<Path> s = Files.list(dir.resolve(kind))) {
                s.filter(Links::isPlainDir).forEach(out::add);
            }
        }
        return out;
    }

    public long totalBytes() throws IOException {
        return list().stream().mapToLong(Entry::bytes).sum();
    }

    public synchronized String summary() throws IOException {
        List<Entry> all = list();
        return all.size() + " using " + mb(all.stream().mapToLong(Entry::bytes).sum()) + " of " + mb(settings.capBytes()) + "; keeps " + settings.projectBackups()
                + " per project and " + settings.serverBackups() + " per server, plus pinned ones. Jobs stop below " + mb(settings.minFreeBytes()) + " free."
                + (Files.exists(journal) ? " A RESTORE IS UNFINISHED: close programs with those files open and restart Claude." : "");
    }

    public synchronized Entry get(String id) throws WorkbenchException, IOException {
        return list().stream().filter(e -> e.id.equals(id)).findFirst()
                .orElseThrow(() -> new WorkbenchException("There's no backup \"" + id + "\". backup_list shows them."));
    }

    Path file(String id) {
        return dir.resolve(id + ".zip");
    }

    List<String> names(String id) throws IOException {
        try (ZipFile z = new ZipFile(file(id).toFile(), StandardCharsets.UTF_8)) {
            return z.stream().map(ZipEntry::getName).toList();
        }
    }

    public synchronized Entry pin(String id, boolean pinned) throws WorkbenchException, IOException {
        Entry e = get(id);
        Entry n = new Entry(e.id, e.target, e.reason, e.time, e.files, e.skippedLinks, e.bytes, e.sha256, e.listing, pinned);
        save(n);
        return n;
    }

    private void save(Entry e) throws IOException {
        replace(dir.resolve(e.id + ".json"), GSON.toJson(e));
    }

    private void delete(Entry e) throws IOException {
        Files.deleteIfExists(file(e.id));
        Files.deleteIfExists(dir.resolve(e.id + ".json"));
    }

    // ---- restoring ----

    /**
     * Puts a backup back. The current files are backed up first (returned, so the restore can be undone), then
     * swapped by renames. If anything fails, or the PC dies halfway, the current files are put back.
     */
    public synchronized Optional<Entry> restore(String id) throws WorkbenchException, IOException {
        Entry e = get(id);
        recover();
        Path folder = folder(e.target);
        Links.requireNone(root, folder);
        if (!BuildFingerprint.sha256(file(id)).equals(e.sha256)) {
            throw new WorkbenchException("The backup " + id + " is damaged (its checksum doesn't match), so it wasn't used. Nothing changed.");
        }
        long size = 0;
        try (ZipFile z = new ZipFile(file(id).toFile(), StandardCharsets.UTF_8)) {
            for (ZipEntry x : (Iterable<ZipEntry>) z.stream().map(y -> (ZipEntry) y)::iterator) size += Math.max(0, x.getSize());
        }
        if (free.getAsLong() - size < settings.minFreeBytes()) {
            throw new WorkbenchException("Not enough free space to restore " + mb(size) + " and keep " + mb(settings.minFreeBytes()) + " free. Nothing changed.");
        }
        boolean wasPinned = e.pinned;
        if (!wasPinned) pin(id, true); // so making the safety copy can't remove the backup being restored
        Optional<Entry> safety;
        try {
            safety = e.target.equals("assets") || Links.isPlainDir(folder) ? create(e.target, "before-restore") : Optional.empty();
        } finally {
            if (!wasPinned) pin(id, false);
        }
        Files.createDirectories(folder);
        Path staging = folder.resolve(STAGING), fresh = staging.resolve("new"), old = staging.resolve("old");
        Links.deleteTree(staging);
        try {
            Files.createDirectories(fresh);
            Files.createDirectories(old);
            unzip(file(id), fresh);
            List<Path> incoming = children(fresh);
            replace(journal, GSON.toJson(new Journal(e.target, incoming.stream().map(p -> p.getFileName().toString()).toList(), false)));
            for (Path c : children(folder)) if (!left(e.target, folder, c)) move(c, old.resolve(c.getFileName()));
            for (Path c : incoming) move(c, folder.resolve(c.getFileName()));
            replace(journal, GSON.toJson(new Journal(e.target, List.of(), true)));
        } catch (IOException | RuntimeException x) {
            try {
                if (Files.exists(journal)) recover();
                else Links.deleteTree(staging);
            } catch (IOException | RuntimeException again) {
                x.addSuppressed(again);
                throw new WorkbenchException("The restore failed (" + x + ") and couldn't be undone yet (" + again + "). Close programs that have files in "
                        + e.target + " open; it is undone at the next start or backup.");
            }
            throw new WorkbenchException("The restore failed, so the current files were kept: " + x + ". If a program (an editor or Explorer) has files in "
                    + e.target + " open, close it and try again.");
        }
        try {
            recover(); // deletes the replaced files; they are in the safety backup
        } catch (IOException x) {
            System.err.println("[vcc-workbench] the old files of " + e.target + " are deleted later: " + x);
        }
        return Optional.ofNullable(safety.orElseGet(() -> lastOf(e.target)));
    }

    /** When nothing had changed since the last backup, that one is the undo point. */
    private Entry lastOf(String target) {
        try {
            return list().stream().filter(e -> e.target.equals(target)).reduce((a, b) -> b).orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    /** Finishes or undoes a restore that was cut short, and removes half-written backups. Does nothing otherwise. */
    public synchronized void recover() throws IOException {
        for (Path set : sets()) {
            try (Stream<Path> s = Files.list(set)) {
                for (Path f : s.filter(x -> x.getFileName().toString().endsWith(".part")).toList()) Files.deleteIfExists(f);
            }
        }
        if (!Files.isRegularFile(journal, LinkOption.NOFOLLOW_LINKS)) return;
        Journal j;
        try {
            j = GSON.fromJson(Files.readString(journal, StandardCharsets.UTF_8), Journal.class);
        } catch (JsonParseException e) {
            throw new IOException(journal + " is unreadable; an earlier restore may be unfinished.", e);
        }
        Path folder;
        try {
            folder = folder(j.target);
            Links.requireNone(root, folder.resolve(STAGING));
        } catch (WorkbenchException e) {
            throw new IOException(e.getMessage(), e);
        }
        Path staging = folder.resolve(STAGING), fresh = staging.resolve("new"), old = staging.resolve("old");
        if (!j.done && Links.isPlainDir(staging)) {
            // A restored name that already left "new" sits in the folder: take it back out, then put the old files back.
            for (String n : j.names) {
                if (!Files.exists(fresh.resolve(n), LinkOption.NOFOLLOW_LINKS) && Files.exists(folder.resolve(n), LinkOption.NOFOLLOW_LINKS)) {
                    Files.move(folder.resolve(n), fresh.resolve(n));
                }
            }
            for (Path c : children(old)) Files.move(c, folder.resolve(c.getFileName()));
        }
        Links.deleteTree(staging);
        Files.deleteIfExists(journal);
    }

    private void move(Path from, Path to) throws IOException {
        beforeMove.run();
        Files.move(from, to);
    }

    private static List<Path> children(Path d) throws IOException {
        try (Stream<Path> s = Files.list(d)) {
            return s.sorted().toList();
        }
    }

    private static void unzip(Path zip, Path to) throws IOException {
        byte[] buf = new byte[1 << 16];
        Set<String> seen = new HashSet<>();
        try (ZipInputStream z = new ZipInputStream(Files.newInputStream(zip), StandardCharsets.UTF_8)) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                String n = e.getName();
                Path f = to.resolve(n).normalize();
                if (n.startsWith("/") || n.contains("\\") || n.contains(":") || List.of(n.split("/")).contains("..") || !f.startsWith(to) || f.equals(to) || !seen.add(n)) {
                    throw new IOException("the backup holds a bad name: " + n);
                }
                if (e.isDirectory()) {
                    Files.createDirectories(f);
                    continue;
                }
                Files.createDirectories(f.getParent());
                try (OutputStream out = Files.newOutputStream(f, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    for (int r; (r = z.read(buf)) > 0; ) out.write(buf, 0, r);
                }
                Files.setLastModifiedTime(f, e.getLastModifiedTime());
            }
        }
    }

    // ---- helpers ----

    static void checkTarget(String target) throws WorkbenchException {
        if (target == null || !TARGET.matcher(target).matches() || Workspace.badName(target.substring(target.indexOf('/') + 1)).isPresent()) {
            throw new WorkbenchException("Give a backup target like plugins/my-plugin, mods/my-mod, test-servers/test1 or assets, not \"" + target + "\".");
        }
    }

    private Path folder(String target) throws WorkbenchException {
        checkTarget(target);
        return target.equals("assets") ? root : root.resolve(target);
    }

    private static void replace(Path f, String text) throws IOException {
        Path t = f.resolveSibling(f.getFileName() + ".tmp");
        Files.writeString(t, text, StandardCharsets.UTF_8);
        try {
            Files.move(t, f, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(t, f, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String rel(Path base, Path p) {
        return base.relativize(p).toString().replace('\\', '/');
    }

    static String mb(long bytes) {
        return bytes >= 1L << 30 ? String.format(java.util.Locale.ROOT, "%.1f GB", bytes / (double) (1L << 30))
                : String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (double) (1L << 20));
    }
}
