package dev.orthlib.storage;

import dev.orthlib.storage.io.StorageIo;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.FileChannel;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.ToLongFunction;
import org.jspecify.annotations.Nullable;

/**
 * Tells a failure for lack of space apart from other I/O failures (docs/region-storage-format.md, section 9.2). Java
 * gives a failed write neither an errno nor an exception type of its own, only the system's text, so this uses what
 * Java does give, in this order:
 *
 * <ol>
 *   <li>the JVM's own text for ENOSPC, learned once per process by a write to {@code /dev/full}, which fails with
 *       ENOSPC by definition: it is in whatever language the JVM's locale gives its messages, so ENOSPC is recognised
 *       in any language where {@code /dev/full} exists (Linux), btrfs' ENOSPC for metadata included. The lesson is
 *       kept only when it looks like ENOSPC ({@link #accept}, which says exactly what that rules out);</li>
 *   <li>the English texts of ENOSPC, EDQUOT (Linux and macOS) and Windows' disk full;</li>
 *   <li>the usable space of the file's file system, through the I/O seam: below {@link #LOW_SPACE}, the failure
 *       counts as lack of space, whatever its text. On Windows this figure honours the user's disk quota.</li>
 * </ol>
 *
 * <p>The group asks only about failures of operations that need space (writes, forces, creations and folder syncs):
 * a read that fails is a failure of the medium, however full the disk, and counts.
 *
 * <p>What stays heuristic: EDQUOT in another language than English on a file system whose usable space shows room
 * (a Linux user or project quota, or a btrfs qgroup limit), and Windows' messages in another language when the
 * usable space shows room. Those count as any failure, and the caller revives the file once there is room. The other
 * way round, an unrelated failure of a write, force, creation or folder sync on a file system with less than
 * {@link #LOW_SPACE} free counts as lack of space: the file then stays writable, and every round that names it fails
 * until space is freed.
 * And in a JVM whose messages are not English, a {@code /dev/full} emulated to fail with an errno that none of the
 * controls of {@link #accept} covers would teach that errno's text.
 *
 * <p>Runs only on the failure path: a commit that succeeds costs nothing.
 */
final class OutOfSpace {
    /** Below this many usable bytes, a failed write counts as lack of space whatever its message says. */
    static final long LOW_SPACE = 64L << 20;

    /** ENOSPC and EDQUOT as glibc and macOS word them, and Windows' ERROR_DISK_FULL and ERROR_HANDLE_DISK_FULL. */
    static final List<String> TEXTS = List.of("No space left on device", "Disk quota exceeded", "Disc quota exceeded",
            "There is not enough space on the disk", "The disk is full");

    /** At most this many causes are read: a chain longer than that is not the system's. */
    private static final int MAX_CAUSES = 16;

    private OutOfSpace() {
    }

    /**
     * The failure {@code cause} of an operation on {@code file}, as an {@link OutOfSpaceException} when it is one for
     * lack of space, or null. Interrupts, the library's own typed errors and unchecked exceptions never are.
     */
    static @Nullable OutOfSpaceException classify(Path file, Throwable cause, StorageIo seam) {
        return classify(file, cause, p -> usableSpace(seam, p));
    }

    /**
     * As {@link #classify(Path, Throwable, StorageIo)}, with the usable space from {@code usable} (-1 when unknown),
     * which is asked only when the failure's text does not decide.
     */
    static @Nullable OutOfSpaceException classify(Path file, Throwable cause, ToLongFunction<Path> usable) {
        if (cause instanceof OutOfSpaceException o) {
            return o;
        }
        if (!(cause instanceof IOException) || cause instanceof StorageException || Interrupts.caused(cause)) {
            return null;
        }
        String text = matching(cause);
        if (text != null) {
            return new OutOfSpaceException(file, "the system reports \"" + text + "\"", -1, cause);
        }
        long free = usable.applyAsLong(file);
        if (free >= 0 && free < LOW_SPACE) {
            return new OutOfSpaceException(file, "its file system has " + free + " usable bytes, under "
                    + (LOW_SPACE >> 20) + " MiB", free, cause);
        }
        return null;
    }

    /** The text of the first failure in the chain that says it is out of space, or null. */
    static @Nullable String matching(Throwable cause) {
        String jvm = Reference.text();
        Throwable t = cause;
        for (int i = 0; t != null && i < MAX_CAUSES; i++) {
            // A FileSystemException's message starts with its file's name, which must not match: read its reason.
            String m = t instanceof FileSystemException f ? f.getReason() : t.getMessage();
            if (m != null) {
                if (jvm != null && m.contains(jvm)) {
                    return jvm;
                }
                for (String s : TEXTS) {
                    if (m.contains(s)) {
                        return s;
                    }
                }
            }
            t = t.getCause() == t ? null : t.getCause();
        }
        return null;
    }

    static long usableSpace(StorageIo seam, Path file) {
        try {
            return seam.usableSpace(file);
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }

    /**
     * The JVM's text for ENOSPC, as {@code /dev/full} taught it, or null when there is no lesson to trust: no
     * {@code /dev/full} (a character device 1:7), or a failure that does not look like ENOSPC (see {@link #accept}).
     * Learned once per process, on the first failure, with the thread's interrupt status cleared for the write. A
     * lesson that an interrupt or a close still cut short is not kept and the next failure tries again, at most
     * {@link #ATTEMPTS} times in all; after that, or after any other outcome, the lesson is settled for the process.
     */
    static @Nullable String learnedText() {
        return Reference.text();
    }

    /** Forgets the lesson and its attempts, so that the next failure learns it again. Tests only. */
    static void forgetLesson() {
        Reference.forget();
    }

    /** Where the lesson comes from; {@code /dev/full} unless a test says otherwise. */
    @FunctionalInterface
    interface Lesson {
        @Nullable String learn() throws IOException;
    }

    /** Takes the lesson from {@code source} from now on, or from {@code /dev/full} again when null. Tests only. */
    static void lessonFrom(@Nullable Lesson source) {
        Reference.source(source);
    }

    /** At most this many attempts at the lesson are cut short before it settles as no lesson. */
    static final int ATTEMPTS = 3;

    /**
     * English glibc's texts for the control errnos the lesson is checked against, in the order the controls are made:
     * ENOTDIR (opening {@code /dev/full/x}), EISDIR (opening {@code /dev} for writing) and ENAMETOOLONG (opening a
     * name of 300 characters in {@code /dev}).
     */
    static final List<String> CONTROLS_EN = List.of("Not a directory", "Is a directory", "File name too long");

    /**
     * Whether the text a write to {@code /dev/full} failed with looks like ENOSPC, given {@code controls}, the JVM's
     * own texts for the errnos of {@link #CONTROLS_EN}, in that order (an entry is null when that control could not
     * be made). Exactly this is checked, and nothing more:
     *
     * <ul>
     *   <li>Every control must have been made, each with a text of its own: otherwise the messages are not the
     *       system's, and nothing is learned.</li>
     *   <li>When every control is in English, the JVM's messages are English, and only English ENOSPC is learned: a
     *       {@code /dev/full} that fails with any other errno teaches nothing.</li>
     *   <li>When some controls are English and some are not, nothing is learned.</li>
     *   <li>When no control is English, the text is learned unless it is one of the controls' texts or one of the
     *       English {@link #TEXTS}. So an emulated {@code /dev/full} that fails with ENOTDIR, EISDIR or ENAMETOOLONG
     *       teaches nothing; one that fails with yet another errno (EIO, say) would teach that errno's text, since
     *       Java cannot raise every errno on purpose to compare. {@code /dev/full} must also be the character device
     *       1:7 before it is asked at all.</li>
     * </ul>
     *
     * <p>When nothing is learned, the built-in texts and the free space remain.
     *
     * @return the text to learn, or null
     */
    static @Nullable String accept(@Nullable String text, List<? extends @Nullable String> controls) {
        if (text == null || text.isBlank() || text.equals("Write failed") || controls.size() != CONTROLS_EN.size()) {
            return null;
        }
        int english = 0;
        for (int i = 0; i < controls.size(); i++) {
            String c = controls.get(i);
            if (c == null || c.isBlank() || controls.indexOf(c) != i) {
                return null; // missing, or two errnos with one text: not the system's messages
            }
            if (c.equals(CONTROLS_EN.get(i))) {
                english++;
            }
        }
        if (english == controls.size()) {
            return text.equals(TEXTS.get(0)) ? text : null;
        }
        if (english > 0) {
            return null;
        }
        return controls.contains(text) || TEXTS.contains(text) ? null : text;
    }

    private static final class Reference {
        /** glibc's {@code makedev(1, 7)}: the kernel's full device. */
        private static final long DEV_FULL = (1 << 8) | 7;
        private static volatile boolean settled;
        private static volatile @Nullable String text;
        /** Attempts cut short so far; guarded by the class. */
        private static int cutShort;
        private static volatile @Nullable Lesson source;

        private Reference() {
        }

        static @Nullable String text() {
            if (!settled) {
                synchronized (Reference.class) {
                    if (!settled) {
                        boolean was = Thread.interrupted();
                        try {
                            learn();
                        } finally {
                            if (was) {
                                Thread.currentThread().interrupt();
                            }
                        }
                    }
                }
            }
            return text;
        }

        static synchronized void forget() {
            settled = false;
            text = null;
            cutShort = 0;
        }

        static synchronized void source(@Nullable Lesson s) {
            source = s;
            forget();
        }

        /** Settles the lesson, unless an interrupt or a close cut the write short and attempts remain. */
        private static void learn() {
            String learned = null;
            try {
                Lesson s = source;
                learned = s != null ? s.learn() : lesson();
            } catch (ClosedChannelException | InterruptedIOException e) {
                // Cut short (ClosedByInterruptException is a ClosedChannelException): try again on a later failure,
                // a few times, so that a process whose failing threads are always interrupted stops asking.
                if (++cutShort < ATTEMPTS) {
                    return;
                }
                learned = null;
            } catch (IOException | RuntimeException e) {
                learned = null;
            }
            text = learned;
            settled = true;
        }

        private static @Nullable String lesson() throws IOException {
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
                return null;
            }
            Path full = Path.of("/dev/full");
            if (!Files.readAttributes(full, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isOther()
                    || !(Files.getAttribute(full, "unix:rdev", LinkOption.NOFOLLOW_LINKS) instanceof Long rdev)
                    || rdev != DEV_FULL) {
                return null;
            }
            String written;
            try (FileChannel c = FileChannel.open(full, StandardOpenOption.WRITE)) {
                try {
                    c.write(ByteBuffer.wrap(new byte[1]));
                    return null;
                } catch (ClosedChannelException | InterruptedIOException e) {
                    throw e;
                } catch (IOException e) {
                    if (e instanceof FileSystemException) {
                        return null;
                    }
                    written = e.getMessage();
                }
            }
            Path dev = full.getParent();
            List<@Nullable String> controls = Arrays.asList(
                    control(full.resolve("x"), StandardOpenOption.READ), // ENOTDIR
                    control(dev, StandardOpenOption.WRITE), // EISDIR
                    control(dev.resolve("x".repeat(300)), StandardOpenOption.READ)); // ENAMETOOLONG
            return accept(written, controls);
        }

        /** The reason opening {@code path} fails with, or null when it opens or fails some other way. */
        private static @Nullable String control(Path path, StandardOpenOption option) {
            try {
                FileChannel.open(path, option).close();
                return null; // it opened: not the error this control is for
            } catch (FileSystemException e) {
                return e.getReason();
            } catch (IOException e) {
                return null;
            }
        }
    }
}
