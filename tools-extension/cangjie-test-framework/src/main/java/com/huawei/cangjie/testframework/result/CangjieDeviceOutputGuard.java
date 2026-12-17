/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.cangjie.testframework.result;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Guards the output that the device test runner reports back to the host.
 * <p>
 * A device path is only accepted when it lies inside the sandbox of the application under test. Coverage
 * data is received into an isolated per-run staging directory instead of the source tree, only the expected
 * {@code *.gcda} / {@code *.gcno} files are imported from there, symbolic links are never followed, and the
 * staging directory is removed only after a successful import so that a failed transfer keeps its data.
 * <p>
 * This class has no dependency on the IDE or DevEco so it can be exercised standalone.
 *
 * @since 2026/06/01
 */
public final class CangjieDeviceOutputGuard {
    /**
     * hdc reports this text after a file transfer completed
     */
    public static final String TRANSFER_FINISHED = "FileTransfer finish";

    /**
     * gcda suffix
     */
    public static final String GCDA_SUFFIX = ".gcda";

    /**
     * gcno suffix
     */
    public static final String GCNO_SUFFIX = ".gcno";

    /**
     * the sandbox every application receives its writable data in
     */
    private static final String DEVICE_OUTPUT_ROOT = "/data/app/el2/[0-9]+/base/";

    /**
     * bundle names are validated before they are embedded in a pattern
     */
    private static final Pattern BUNDLE_NAME = Pattern.compile("[a-zA-Z0-9_][a-zA-Z0-9_.-]*");

    private static final String STAGING_PREFIX = "coverage-";

    private CangjieDeviceOutputGuard() {
    }

    /**
     * Receives a file or directory from the device, for example through {@code hdc file recv}.
     */
    @FunctionalInterface
    public interface FileReceiver {
        /**
         * receive
         *
         * @param devicePath validated path on the device
         * @param localDirectory existing empty directory the data is received into
         * @return the output of the transfer, null or any text without {@link #TRANSFER_FINISHED} on failure
         * @throws TimeoutException the transfer did not answer in time
         * @throws IOException the data could not be written locally
         */
        String receive(String devicePath, Path localDirectory) throws TimeoutException, IOException;
    }

    /**
     * CoveragePaths
     * <p>
     * Groups the host directories a coverage import reads from and writes to, see
     * {@link #receiveAndImportCoverage(String, CoveragePaths, FileReceiver)}.
     *
     * @param sourcePath test source directory the coverage files are imported into
     * @param archivePath directory that keeps a copy of the received gcda files, parent directories are created
     * @param gcnoPath directory with the gcno files of the build
     * @param stagingParent directory the staging directory is created in
     * @since 2026/06/01
     */
    public record CoveragePaths(Path sourcePath, Path archivePath, Path gcnoPath, Path stagingParent) {
    }

    /**
     * isDeviceOutputPath
     *
     * @param bundleName bundle name of the application under test
     * @param path path reported by the device, may be null
     * @param childPattern regular expression the part below the application directory must match
     * @return true only when the path is an absolute path inside the sandbox of the application
     */
    public static boolean isDeviceOutputPath(String bundleName, String path, String childPattern) {
        if (bundleName == null || !BUNDLE_NAME.matcher(bundleName).matches() || path == null) {
            return false;
        }
        return path.matches(DEVICE_OUTPUT_ROOT + Pattern.quote(bundleName) + "/" + childPattern);
    }

    /**
     * isTransferFinished
     *
     * @param receiveResult output of the transfer
     * @return true when the transfer reported success
     */
    public static boolean isTransferFinished(String receiveResult) {
        return receiveResult != null && receiveResult.contains(TRANSFER_FINISHED);
    }

    /**
     * createStagingDirectory
     *
     * @param parent directory the staging directory is created in, created when missing
     * @return a new empty directory with a unique name, so it only ever holds data of a single run
     * @throws IOException the directory could not be created
     */
    public static Path createStagingDirectory(Path parent) throws IOException {
        Files.createDirectories(parent);
        return Files.createTempDirectory(parent, STAGING_PREFIX);
    }

    /**
     * receiveAndImportCoverage
     * <p>
     * Receives the gcda directory the device test runner wrote into a fresh staging directory and imports
     * the expected coverage files: {@code *.gcda} from the staging directory into {@code sourcePath} (next to
     * the sources, where cjcov expects them) and into {@code archivePath}, {@code *.gcno} from
     * {@code gcnoPath} into {@code sourcePath}. Project files are never overwritten. When the transfer does
     * not finish, nothing is imported and the staging directory is kept; it is removed only after the import.
     *
     * @param devicePath validated gcda directory on the device
     * @param paths the import directories, see {@link CoveragePaths}
     * @param receiver transfer to the host
     * @return true when the coverage data was received and imported
     * @throws TimeoutException the transfer did not answer in time, the staging directory is kept
     * @throws IOException the data could not be received, imported or removed, the staging directory is kept
     */
    public static boolean receiveAndImportCoverage(String devicePath, CoveragePaths paths, FileReceiver receiver)
            throws TimeoutException, IOException {
        Path stagingDirectory = createStagingDirectory(paths.stagingParent());
        if (!isTransferFinished(receiver.receive(devicePath, stagingDirectory))) {
            return false;
        }
        // hdc copies the gcda directory, so the content may be nested in a directory named like the device path
        String leafName = devicePath.substring(devicePath.lastIndexOf('/') + 1);
        Path nested = stagingDirectory.resolve(leafName);
        Path received = Files.isDirectory(nested, LinkOption.NOFOLLOW_LINKS) ? nested : stagingDirectory;
        copyCoverageFiles(received, paths.sourcePath(), GCDA_SUFFIX);
        copyCoverageFiles(stagingDirectory, paths.archivePath(), true, GCDA_SUFFIX);
        copyCoverageFiles(paths.gcnoPath(), paths.sourcePath(), GCNO_SUFFIX);
        deleteTree(stagingDirectory);
        return true;
    }

    /**
     * copyCoverageFiles
     *
     * @param source directory to copy from, recursively
     * @param target directory the files are copied into, keeping the relative layout
     * @param suffixes only regular files ending with one of them are copied
     * @throws IOException the files could not be walked or copied
     */
    public static void copyCoverageFiles(Path source, Path target, String... suffixes) throws IOException {
        copyCoverageFiles(source, target, false, suffixes);
    }

    /**
     * copyCoverageFiles
     * <p>
     * Only regular files ending with one of the suffixes are copied. Symbolic links are neither followed
     * nor overwritten and the destination must stay inside {@code target}.
     *
     * @param source directory to copy from, recursively
     * @param target directory the files are copied into, keeping the relative layout
     * @param shouldCreateParentDirectories whether missing parent directories are created below target
     * @param suffixes only regular files ending with one of them are copied
     * @throws IOException the files could not be walked or copied
     */
    public static void copyCoverageFiles(Path source, Path target, boolean shouldCreateParentDirectories,
                                         String... suffixes) throws IOException {
        if (shouldCreateParentDirectories) {
            Files.createDirectories(target);
        }
        Path sourceRoot = source.toRealPath();
        Path root = target.toRealPath();
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !endsWithAny(file, suffixes)) {
                    continue;
                }
                // Files.walk descends into Windows junctions even without FOLLOW_LINKS, so the file must
                // really be inside source
                if (!file.toRealPath().startsWith(sourceRoot)) {
                    continue;
                }
                Path dest = root.resolve(source.relativize(file)).normalize();
                if (!dest.startsWith(root) || Files.isSymbolicLink(dest)) {
                    continue;
                }
                Path parent = dest.getParent();
                if (shouldCreateParentDirectories && !Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
                    // nothing is created below a directory that is not really inside target
                    Path ancestor = parent;
                    while (ancestor != null && !Files.exists(ancestor, LinkOption.NOFOLLOW_LINKS)) {
                        ancestor = ancestor.getParent();
                    }
                    if (ancestor == null || !ancestor.toRealPath().startsWith(root)) {
                        continue;
                    }
                    Files.createDirectories(parent);
                }
                if (!Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) || !parent.toRealPath().startsWith(root)) {
                    continue;
                }
                Files.copy(file, dest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    /**
     * deleteTree
     * <p>
     * Links to other directories (symbolic links, Windows junctions) are removed but never followed, so the
     * data they point to is left untouched.
     *
     * @param root directory to remove
     * @throws IOException a file or directory could not be removed
     */
    public static void deleteTree(Path root) throws IOException {
        Path realRoot = root.toRealPath();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!dir.equals(root) && !dir.toRealPath().startsWith(realRoot)) {
                    Files.deleteIfExists(dir);
                    return FileVisitResult.SKIP_SUBTREE;
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                if (exc != null) {
                    throw exc;
                }
                Files.deleteIfExists(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static boolean endsWithAny(Path file, String... suffixes) {
        String name = file.getFileName().toString();
        for (String suffix : suffixes) {
            if (name.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }
}
