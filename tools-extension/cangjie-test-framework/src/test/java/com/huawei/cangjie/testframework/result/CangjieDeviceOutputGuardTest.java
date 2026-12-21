/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.cangjie.testframework.result;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

/**
 * CangjieDeviceOutputGuardTest
 * <p>
 * Drives the coverage import with a simulated device that answers with success, failure and a timeout and
 * checks that only the expected coverage data reaches the source tree and only the staging directory of the
 * current run is removed.
 */
class CangjieDeviceOutputGuardTest {
    private static final int LINK_TIMEOUT_SECONDS = 10;

    private static final String BUNDLE = "com.example.app";

    private static final String COVERAGE_PATH = "/data/app/el2/100/base/com.example.app/cov/";

    private static final String DEVICE_PATH = COVERAGE_PATH + "D:/proj/entry/src/ohosTest/cangjie";

    private Path root;

    private Path source;

    private Path gcno;

    private Path archive;

    private Path stagingParent;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createTempDirectory("cj-device-output-");
        source = Files.createDirectories(root.resolve("entry/src/ohosTest/cangjie"));
        write(source.resolve("foo.cj"), "SOURCE-FOO");
        write(Files.createDirectories(source.resolve("sub")).resolve("bar.cj"), "SOURCE-BAR");
        write(source.resolve("foo.gcda"), "OLD-GCDA");
        gcno = Files.createDirectories(source.resolve("build_gcno_output"));
        write(gcno.resolve("foo.cj"), "GCNO-DIR-FOO");
        write(gcno.resolve("foo.gcno"), "GCNO-FOO");
        write(Files.createDirectories(gcno.resolve("sub")).resolve("bar.gcno"), "GCNO-BAR");
        archive = source.resolve("test_gcno_output");
        stagingParent = Files.createDirectories(root.resolve("entry/.test"));
        write(Files.createDirectories(stagingParent.resolve("reports")).resolve("test-old.xml"), "OLD-REPORT");
        write(Files.createDirectories(stagingParent.resolve("coverage-previous")).resolve("x.gcda"), "PREVIOUS");
    }

    @AfterEach
    void tearDown() throws IOException {
        CangjieDeviceOutputGuard.deleteTree(root);
    }

    @Test
    void devicePathMustBeInsideTheSandboxOfTheApplication() {
        assertTrue(CangjieDeviceOutputGuard.isDeviceOutputPath(BUNDLE,
                "/data/app/el2/100/base/com.example.app/tests/test-foo.xml", "tests/test-[\\p{L}\\p{N}_.-]+\\.xml"));
        assertTrue(CangjieDeviceOutputGuard.isDeviceOutputPath(BUNDLE,
                "/data/app/el2/100/base/com.example.app/cov/", "cov/"));
        assertFalse(CangjieDeviceOutputGuard.isDeviceOutputPath(BUNDLE,
                "/data/app/el2/100/base/com.other.app/tests/test-foo.xml", "tests/test-[\\p{L}\\p{N}_.-]+\\.xml"));
        assertFalse(CangjieDeviceOutputGuard.isDeviceOutputPath(BUNDLE,
                "/data/app/el2/100/base/com.example.app/../com.other.app/tests/test-foo.xml",
                "tests/test-[\\p{L}\\p{N}_.-]+\\.xml"));
        assertFalse(CangjieDeviceOutputGuard.isDeviceOutputPath(BUNDLE,
                "/data/app/el2/100/base/com.example.app/tests/test-foo.xml\n", "tests/test-[\\p{L}\\p{N}_.-]+\\.xml"));
        assertFalse(CangjieDeviceOutputGuard.isDeviceOutputPath(BUNDLE,
                "/data/app/el2/100/base/comXexampleXapp/tests/test-foo.xml", "tests/test-[\\p{L}\\p{N}_.-]+\\.xml"),
                "the bundle name must be quoted, '.' in it must not match any character");
        assertFalse(CangjieDeviceOutputGuard.isDeviceOutputPath("com.example.app+others",
                "/data/app/el2/100/base/com.example.app+others/tests/test-foo.xml",
                "tests/test-[\\p{L}\\p{N}_.-]+\\.xml"),
                "a bundle name that is not a valid identifier must not be embedded in the pattern");
        assertFalse(CangjieDeviceOutputGuard.isDeviceOutputPath(null,
                "/data/app/el2/100/base/com.example.app/tests/test-foo.xml", "tests/test-[\\p{L}\\p{N}_.-]+\\.xml"));
        assertFalse(CangjieDeviceOutputGuard.isDeviceOutputPath(BUNDLE, null, "cov/"));
        assertFalse(CangjieDeviceOutputGuard.isDeviceOutputPath(BUNDLE, "tests/test-foo.xml", "cov/"));
        assertFalse(CangjieDeviceOutputGuard.isDeviceOutputPath(BUNDLE,
                "/data/app/el2/100/base/com.example.app/cov/", "tests/test-[\\p{L}\\p{N}_.-]+\\.xml"));
    }

    @Test
    void transferResultIsOnlySuccessfulWithTheFinishMarker() {
        assertTrue(CangjieDeviceOutputGuard.isTransferFinished("FileTransfer finish, size: 12"));
        assertFalse(CangjieDeviceOutputGuard.isTransferFinished(null));
        assertFalse(CangjieDeviceOutputGuard.isTransferFinished(""));
        assertFalse(CangjieDeviceOutputGuard.isTransferFinished("Connect server failed"));
        assertFalse(CangjieDeviceOutputGuard.isTransferFinished("FileTransfer Finish"), "marker is case sensitive");
    }

    @Test
    void successfulTransferImportsOnlyCoverageAndClearsOwnStaging() throws Exception {
        CangjieDeviceOutputGuard.FileReceiver device = (path, local) -> {
            assertEquals(DEVICE_PATH, path);
            assertTrue(Files.isDirectory(local));
            try (Stream<Path> content = Files.list(local)) {
                assertFalse(content.findAny().isPresent(), "staging directory of a run must start empty");
            }
            Path received = Files.createDirectories(local.resolve("cangjie"));
            write(received.resolve("foo.cj"), "RECEIVED-CJ");
            write(received.resolve("foo.gcda"), "NEW-GCDA");
            write(received.resolve("notes.txt"), "RECEIVED-NOTE");
            write(Files.createDirectories(received.resolve("sub")).resolve("x.gcda"), "GCDA-X");
            return "FileTransfer finish, size: 4096";
        };

        byte[] sourceDigestBefore = sourceDigest();
        boolean isImported = CangjieDeviceOutputGuard.receiveAndImportCoverage(DEVICE_PATH, coveragePaths(), device);

        assertTrue(isImported);
        assertArrayEquals(sourceDigestBefore, sourceDigest(), "project files must not change");
        assertEquals("SOURCE-FOO", read(source.resolve("foo.cj")));
        assertEquals("SOURCE-BAR", read(source.resolve("sub/bar.cj")));
        assertFalse(Files.exists(source.resolve("notes.txt")));
        assertEquals("NEW-GCDA", read(source.resolve("foo.gcda")));
        assertEquals("GCDA-X", read(source.resolve("sub/x.gcda")));
        assertEquals("GCNO-FOO", read(source.resolve("foo.gcno")));
        assertEquals("GCNO-BAR", read(source.resolve("sub/bar.gcno")));
        assertEquals("GCNO-DIR-FOO", read(gcno.resolve("foo.cj")), "the gcno directory itself is left alone");
        assertEquals("NEW-GCDA", read(archive.resolve("cangjie/foo.gcda")));
        assertFalse(Files.exists(archive.resolve("cangjie/foo.cj")));
        assertFalse(Files.exists(archive.resolve("cangjie/notes.txt")));
        assertEquals(List.of("coverage-previous", "reports"), list(stagingParent),
                "only the staging directory of this run is removed");
        assertEquals("PREVIOUS", read(stagingParent.resolve("coverage-previous/x.gcda")));
        assertEquals("OLD-REPORT", read(stagingParent.resolve("reports/test-old.xml")));
    }

    @Test
    void failedTransferKeepsTheReceivedDataAndLeavesTheSourceUnchanged() throws Exception {
        byte[] sourceDigestBefore = sourceDigest();
        CangjieDeviceOutputGuard.FileReceiver device = (path, local) -> {
            write(Files.createDirectories(local.resolve("cangjie")).resolve("foo.gcda"), "PARTIAL");
            return "Connect server failed";
        };

        boolean isImported = CangjieDeviceOutputGuard.receiveAndImportCoverage(DEVICE_PATH, coveragePaths(), device);

        assertFalse(isImported);
        assertArrayEquals(sourceDigestBefore, sourceDigest());
        assertEquals("OLD-GCDA", read(source.resolve("foo.gcda")));
        assertFalse(Files.exists(source.resolve("foo.gcno")));
        assertFalse(Files.exists(archive));
        assertEquals(3, list(stagingParent).size(), "the staging directory of the failed run is kept");
        assertEquals("PARTIAL", read(currentStaging().resolve("cangjie/foo.gcda")));
    }

    @Test
    void timedOutTransferKeepsStagingAndPreservesSource() throws Exception {
        byte[] sourceDigestBefore = sourceDigest();
        CangjieDeviceOutputGuard.FileReceiver device = (path, local) -> {
            throw new TimeoutException("timeout");
        };

        assertThrows(TimeoutException.class, () -> CangjieDeviceOutputGuard.receiveAndImportCoverage(
                DEVICE_PATH, coveragePaths(), device));

        assertArrayEquals(sourceDigestBefore, sourceDigest());
        assertEquals("OLD-GCDA", read(source.resolve("foo.gcda")));
        assertFalse(Files.exists(archive));
        assertEquals(3, list(stagingParent).size());
        assertEquals(root.resolve("entry/.test"), currentStaging().getParent());
        assertEquals("PREVIOUS", read(stagingParent.resolve("coverage-previous/x.gcda")));
        assertEquals("OLD-REPORT", read(stagingParent.resolve("reports/test-old.xml")));
    }

    @Test
    void gcnoImportDoesNotOverwriteSameNamedProjectFiles() throws Exception {
        byte[] sourceDigestBefore = sourceDigest();

        CangjieDeviceOutputGuard.copyCoverageFiles(gcno, source, CangjieDeviceOutputGuard.GCNO_SUFFIX);

        assertArrayEquals(sourceDigestBefore, sourceDigest());
        assertEquals("SOURCE-FOO", read(source.resolve("foo.cj")));
        assertEquals("GCNO-FOO", read(source.resolve("foo.gcno")));
        assertEquals("GCNO-BAR", read(source.resolve("sub/bar.gcno")));
        assertEquals("OLD-GCDA", read(source.resolve("foo.gcda")), "gcno import must not touch gcda");
    }

    @Test
    void directoryLinksInTheReceivedDataAreNotFollowed() throws Exception {
        Path outside = Files.createDirectories(root.resolve("outside"));
        write(outside.resolve("secret.gcda"), "SECRET");
        CangjieDeviceOutputGuard.FileReceiver device = (path, local) -> {
            Path received = Files.createDirectories(local.resolve("cangjie"));
            write(received.resolve("real.gcda"), "REAL");
            createDirectoryLink(received.resolve("linked"), outside);
            return "FileTransfer finish";
        };

        assertTrue(CangjieDeviceOutputGuard.receiveAndImportCoverage(DEVICE_PATH, coveragePaths(), device));

        assertEquals("REAL", read(source.resolve("real.gcda")));
        assertFalse(Files.exists(source.resolve("secret.gcda")), "data behind a directory link is not imported");
        assertEquals("SECRET", read(outside.resolve("secret.gcda")));
        assertFalse(Files.exists(archive.resolve("cangjie/linked")));
    }

    @Test
    void directoryLinksInTheTargetAreNotWrittenThrough() throws Exception {
        Path outside = Files.createDirectories(root.resolve("outside"));
        createDirectoryLink(source.resolve("linked"), outside);
        CangjieDeviceOutputGuard.FileReceiver device = (path, local) -> {
            Path received = Files.createDirectories(local.resolve("cangjie"));
            write(Files.createDirectories(received.resolve("linked")).resolve("secret.gcda"), "LEAK");
            return "FileTransfer finish";
        };

        assertTrue(CangjieDeviceOutputGuard.receiveAndImportCoverage(DEVICE_PATH, coveragePaths(), device));

        assertFalse(Files.exists(outside.resolve("secret.gcda")), "nothing is written through a link in target");
    }

    @Test
    void deleteTreeRemovesLinksButNotTheirTargets() throws Exception {
        Path outside = Files.createDirectories(root.resolve("outside"));
        write(outside.resolve("keep.txt"), "KEEP");
        Path tree = Files.createDirectories(root.resolve("tree"));
        write(tree.resolve("a.txt"), "A");
        createDirectoryLink(tree.resolve("linked"), outside);

        CangjieDeviceOutputGuard.deleteTree(tree);

        assertFalse(Files.exists(tree));
        assertEquals("KEEP", read(outside.resolve("keep.txt")));
    }

    private static void createDirectoryLink(Path link, Path target) throws IOException {
        try {
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
                Process process = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                try {
                    process.onExit().orTimeout(LINK_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
                    Assumptions.assumeTrue(Files.exists(link), "mklink /J failed");
                } finally {
                    if (process.isAlive()) {
                        process.destroyForcibly();
                    }
                }
            } else {
                Files.createSymbolicLink(link, target);
            }
        } catch (IOException error) {
            Assumptions.assumeTrue(false, "directory links cannot be created here: " + error);
        }
        assertTrue(Files.isSameFile(link, target));
    }

    private CangjieDeviceOutputGuard.CoveragePaths coveragePaths() {
        return new CangjieDeviceOutputGuard.CoveragePaths(source, archive, gcno, stagingParent);
    }

    private Path currentStaging() throws IOException {
        List<String> names = list(stagingParent);
        names.removeAll(List.of("coverage-previous", "reports"));
        assertEquals(1, names.size(), names.toString());
        return stagingParent.resolve(names.get(0));
    }

    private static List<String> list(Path dir) throws IOException {
        try (Stream<Path> content = Files.list(dir)) {
            List<String> names = new ArrayList<>();
            content.map(path -> path.getFileName().toString()).sorted().forEach(names::add);
            return names;
        }
    }

    private byte[] sourceDigest() throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.filter(path -> path.getFileName().toString().endsWith(".cj"))
                    .sorted(Comparator.comparing(source::relativize)).toList()) {
                digest.update(source.relativize(file).toString().getBytes(StandardCharsets.UTF_8));
                digest.update(Files.readAllBytes(file));
            }
        }
        return digest.digest();
    }

    private static void write(Path file, String content) throws IOException {
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }
}
