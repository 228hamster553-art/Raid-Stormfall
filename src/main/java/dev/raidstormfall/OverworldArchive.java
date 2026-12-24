package dev.raidstormfall;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

final class OverworldArchive {
    private static final List<String> COMPONENTS = List.of("region", "entities", "poi");
    private static final String MANIFEST = "sha256.txt";
    private static final LinkOption NO_LINKS = LinkOption.NOFOLLOW_LINKS;

    static final class RevertedRestore extends IOException {
        RevertedRestore(IOException cause) { super(cause.getMessage(), cause); }
    }

    private final Path world;
    private final Path archive;

    OverworldArchive(Path world) {
        this.world = world.toAbsolutePath().normalize();
        archive = this.world.resolve("raidstormfall-overworld");
    }

    String latest() throws IOException { return readId(archive.resolve("latest")); }
    String pending() throws IOException { return readId(archive.resolve("request")); }
    String lastRestore() throws IOException { return readId(archive.resolve("last-restore")); }

    String save() throws IOException {
        Files.createDirectories(archive);
        String previous = latest();
        String id = UUID.randomUUID().toString();
        Path snapshot = snapshot(id);
        Files.createDirectory(snapshot);
        try {
            List<String> entries = inspect(world, snapshot);
            if (entries.stream().noneMatch(entry -> entry.substring(65).startsWith("region/"))) {
                throw new IOException("В Overworld нет сохранённых файлов region.");
            }
            writeAtomic(snapshot.resolve(MANIFEST), String.join(System.lineSeparator(), entries));
            writeAtomic(archive.resolve("latest"), id);
        } catch (IOException error) {
            try { deleteTree(snapshot); } catch (IOException cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
        if (previous != null) {
            try { deleteTree(snapshot(previous)); }
            catch (IOException error) { RaidStormfall.LOGGER.warn("Старый снимок остался в {}.", snapshot(previous), error); }
        }
        return id;
    }

    int verify(String id) throws IOException {
        return verifyCopy(snapshot(id), null);
    }

    void request(String id) throws IOException {
        if (!id.equals(latest())) throw new IOException("Снимок уже заменён.");
        writeAtomic(archive.resolve("request"), id);
    }

    boolean cancel() throws IOException { return Files.deleteIfExists(archive.resolve("request")); }

    boolean restoreAtStartup() throws IOException {
        Path transaction = transaction();
        if (Files.exists(transaction, NO_LINKS)) {
            if (Files.isRegularFile(transaction.resolve("committed"), NO_LINKS)) {
                finish(transaction);
                return true;
            }
            discardPrepared();
        }
        String id = pending();
        if (id == null) return false;
        prepare(id);
        applyPrepared();
        return true;
    }

    void prepare(String id) throws IOException {
        Path transaction = transaction();
        Files.createDirectory(transaction);
        try {
            Path staged = Files.createDirectory(transaction.resolve("staged"));
            Files.createDirectory(transaction.resolve("backup"));
            verifyCopy(snapshot(id), staged);
        } catch (IOException error) {
            if (Files.exists(transaction.resolve("journal"), NO_LINKS)) throw error;
            try {
                deleteTree(transaction);
            } catch (IOException cleanup) {
                error.addSuppressed(cleanup);
                throw error;
            }
            throw new RevertedRestore(error);
        }
    }

    void discardPrepared() throws IOException {
        Path transaction = transaction();
        rollback(transaction);
        deleteTree(transaction);
    }

    void discardUnusedPrepared() throws IOException {
        if (!Files.exists(transaction().resolve("journal"), NO_LINKS)) discardPrepared();
    }

    private Path transaction() { return archive.resolve("restore-work"); }

    void applyPrepared() throws IOException {
        Path transaction = transaction();
        Path staged = transaction.resolve("staged");
        Path backup = transaction.resolve("backup");
        try {
            requireDirectory(staged);
            requireDirectory(backup);
            List<String> originals = new ArrayList<>();
            for (String component : COMPONENTS) {
                Path live = world.resolve(component);
                if (Files.exists(live, NO_LINKS)) {
                    requireDirectory(live);
                    originals.add(component);
                }
            }
            writeAtomic(transaction.resolve("journal"), String.join(",", originals));
            for (String component : COMPONENTS) {
                Path live = world.resolve(component);
                if (originals.contains(component)) move(live, backup.resolve(component));
                Path replacement = staged.resolve(component);
                if (Files.exists(replacement, NO_LINKS)) move(replacement, live);
            }
            writeAtomic(transaction.resolve("committed"), UUID.randomUUID().toString());
        } catch (IOException error) {
            try {
                rollback(transaction);
                deleteTree(transaction);
            } catch (IOException recovery) {
                error.addSuppressed(recovery);
                throw error;
            }
            throw new RevertedRestore(error);
        }
        finish(transaction);
    }

    private void rollback(Path transaction) throws IOException {
        Path journal = transaction.resolve("journal");
        if (!Files.isRegularFile(journal, NO_LINKS)) return;
        List<String> originals = List.of(Files.readString(journal).split(","));
        for (String component : COMPONENTS) {
            Path live = world.resolve(component);
            Path backup = transaction.resolve("backup").resolve(component);
            boolean hasBackup = Files.exists(backup, NO_LINKS);
            if (originals.contains(component) && !hasBackup) {
                requireDirectory(live);
                continue;
            }
            if (Files.exists(live, NO_LINKS)) {
                requireDirectory(live);
                move(live, transaction.resolve("discard-" + UUID.randomUUID()));
            }
            if (hasBackup) move(backup, live);
        }
    }

    private void finish(Path transaction) throws IOException {
        String generation = readId(transaction.resolve("committed"));
        writeAtomic(archive.resolve("last-restore"), generation);
        Files.deleteIfExists(archive.resolve("request"));
        move(transaction, archive.resolve("before-restore-" + UUID.randomUUID()));
    }

    private Path snapshot(String id) throws IOException {
        return archive.resolve("snapshot-" + validateId(id));
    }

    private static int verifyCopy(Path source, Path destination) throws IOException {
        requireDirectory(source);
        Path manifest = source.resolve(MANIFEST);
        if (!Files.isRegularFile(manifest, NO_LINKS)) throw new IOException("Нет файла контрольных сумм.");
        List<String> expected = Files.readAllLines(manifest, StandardCharsets.UTF_8);
        if (expected.isEmpty() || !expected.equals(inspect(source, destination))) {
            throw new IOException("Контрольные суммы или состав файлов снимка не совпадают.");
        }
        return expected.size();
    }

    private static List<String> inspect(Path source, Path destination) throws IOException {
        List<String> entries = new ArrayList<>();
        for (String component : COMPONENTS) {
            Path folder = source.resolve(component);
            if (!Files.exists(folder, NO_LINKS)) continue;
            requireDirectory(folder);
            try (var tree = Files.walk(folder)) {
                for (Path file : tree.sorted().toList()) {
                    if (Files.isDirectory(file, NO_LINKS) && !Files.isSymbolicLink(file)) continue;
                    if (!Files.isRegularFile(file, NO_LINKS)) throw new IOException("Неподдерживаемый путь " + file);
                    Path relative = source.relativize(file);
                    String path = relative.toString().replace(java.io.File.separatorChar, '/');
                    Path target = destination == null ? null : destination.resolve(relative);
                    entries.add(hashCopy(file, target) + " " + path);
                }
            } catch (java.io.UncheckedIOException error) {
                throw error.getCause();
            }
        }
        return entries;
    }

    private static String hashCopy(Path source, Path destination) throws IOException {
        MessageDigest hash;
        try { hash = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); }

        if (destination != null) Files.createDirectories(destination.getParent());
        try (InputStream input = new DigestInputStream(Files.newInputStream(source), hash);
             OutputStream output = destination == null ? OutputStream.nullOutputStream() : Files.newOutputStream(destination)) {
            input.transferTo(output);
        }
        if (destination != null) force(destination);
        return HexFormat.of().formatHex(hash.digest());
    }

    private static String readId(Path file) throws IOException {
        if (!Files.exists(file, NO_LINKS)) return null;
        if (!Files.isRegularFile(file, NO_LINKS) || Files.size(file) > 64) throw new IOException("Повреждён файл " + file.getFileName());
        return validateId(Files.readString(file).strip());
    }

    private static String validateId(String id) throws IOException {
        try {
            if (id != null && UUID.fromString(id).toString().equals(id)) return id;
        } catch (IllegalArgumentException ignored) {}
        throw new IOException("Некорректный идентификатор снимка.");
    }

    private static void writeAtomic(Path path, String text) throws IOException {
        Path temp = Files.createTempFile(path.getParent(), ".write-", ".tmp");
        try {
            Files.writeString(temp, text);
            force(temp);
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void force(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private static void move(Path source, Path target) throws IOException {
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void requireDirectory(Path directory) throws IOException {
        if (!Files.isDirectory(directory, NO_LINKS) || Files.isSymbolicLink(directory)) {
            throw new IOException("Ожидался обычный каталог " + directory);
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root, NO_LINKS)) return;
        try (var tree = Files.walk(root)) {
            for (Path path : tree.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        } catch (java.io.UncheckedIOException error) {
            throw error.getCause();
        }
    }
}
