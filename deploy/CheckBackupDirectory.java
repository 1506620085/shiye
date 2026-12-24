import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Random;

import static java.nio.file.StandardOpenOption.*;

/** Run with the application's JDK and service account before enabling backups. */
class CheckBackupDirectory {
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !Path.of(args[0]).isAbsolute() || !Files.isDirectory(Path.of(args[0]))) {
            throw new IllegalArgumentException("Supply an existing absolute directory");
        }
        Path root = Path.of(args[0]).toRealPath();
        var store = Files.getFileStore(root);
        System.out.printf("%s total=%d usable=%d bytes%n", store.type(), store.getTotalSpace(), store.getUsableSpace());

        Path dir = Files.createTempDirectory(root, ".shiye-s1-");
        Path work = dir.resolve("work"), batches = dir.resolve("batches");
        Path src = work.resolve("data"), dst = batches.resolve("data"), lock = dir.resolve(".lock");
        try {
            Files.createDirectory(work);
            Files.createDirectory(batches);
            byte[] data = new byte[1024 * 1024];
            new Random(42).nextBytes(data);
            try (var channel = FileChannel.open(lock, CREATE_NEW, WRITE);
                 var held = channel.tryLock()) {
                if (held == null) throw new IllegalStateException("Lock unavailable");
                try (var other = FileChannel.open(lock, WRITE);
                     var second = other.tryLock()) {
                    if (second != null) throw new IllegalStateException("Conflicting lock acquired");
                } catch (OverlappingFileLockException expected) {
                    // A second channel in this JVM must not obtain the same lock.
                }
                Files.write(src, data, CREATE_NEW, WRITE, SYNC);
                Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE);
                if (!Arrays.equals(data, Files.readAllBytes(dst))) throw new IllegalStateException("Read mismatch");
            }
            try (var channel = FileChannel.open(lock, WRITE);
                 var again = channel.tryLock()) {
                if (again == null) throw new IllegalStateException("Cannot reacquire lock");
            }
        } finally {
            for (Path path : new Path[]{src, dst, lock, work, batches, dir}) Files.deleteIfExists(path);
        }
        System.out.println("OK: write, atomic move, read, lock conflict, relock, cleanup");
    }
}
