/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.cangjie.build;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Plain-Java self test for {@link DevEcoBundleDigest}. It needs neither a test framework nor Gradle, so it runs in
 * offline environments (see {@code :buildSrc:digestSelfTest}). Exit code 0 means every check passed.
 *
 * @since 2026
 */
public final class DevEcoBundleDigestSelfTest {
    // Published NIST FIPS 180-2 test vectors.
    private static final String SHA256_OF_EMPTY = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String SHA256_OF_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String SHA256_OF_MILLION_A =
            "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0";

    private static int checks;

    private DevEcoBundleDigestSelfTest() {
    }

    public static void main(String[] args) throws Exception {
        Path work = Files.createTempDirectory("deveco-bundle-digest-selftest");
        try {
            knownVectors(work);
            twoArchivesWithSameLayout(work);
            missingDigest(work);
            malformedDigest(work);
            digestNormalisation(work);
            missingArchive(work);
            System.getLogger(DevEcoBundleDigestSelfTest.class.getName())
                .log(System.Logger.Level.INFO, checks + " checks passed");
        } finally {
            try (Stream<Path> paths = Files.walk(work)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    private static void knownVectors(Path work) throws Exception {
        check(SHA256_OF_EMPTY.equals(DevEcoBundleDigest.sha256Hex(write(work.resolve("empty.bin"), new byte[0]))),
                "sha256Hex of empty file");
        check(SHA256_OF_ABC.equals(DevEcoBundleDigest.sha256Hex(write(work.resolve("abc.bin"), "abc".getBytes(
                StandardCharsets.US_ASCII)))), "sha256Hex of 'abc'");
        byte[] millionA = new byte[1_000_000];
        java.util.Arrays.fill(millionA, (byte) 'a');
        check(SHA256_OF_MILLION_A.equals(DevEcoBundleDigest.sha256Hex(write(work.resolve("aaa.bin"), millionA))),
                "sha256Hex streams a file larger than the read buffer");
    }

    /**
     * Verifies that archives with identical entry names but different content have distinct digests.
     *
     * @param work temporary test directory
     * @throws Exception if archive creation or verification fails
     */
    private static void twoArchivesWithSameLayout(Path work) throws Exception {
        File archiveA = bundle(work.resolve("bundle-a"), "devEco-dependencies-26.0.0.621.zip", "AAAA");
        File archiveB = bundle(work.resolve("bundle-b"), "devEco-dependencies-26.0.0.621.zip", "B");
        String digestA = DevEcoBundleDigest.sha256Hex(archiveA);
        String digestB = DevEcoBundleDigest.sha256Hex(archiveB);
        check(!digestA.equals(digestB), "archives with the same layout but different content hash differently");

        DevEcoBundleDigest.verify(archiveA, "26.0.0.621", digestA);
        checks++;
        DevEcoBundleDigest.verify(archiveB, "26.0.0.621", digestB);
        checks++;

        String message = rejection(archiveB, "26.0.0.621", digestA);
        check(message.contains("SHA-256 mismatch"), "mismatch message names the problem: " + message);
        check(message.contains("expected: " + digestA) && message.contains("actual:   " + digestB),
                "mismatch message shows expected and actual digests");
        check(message.contains("deveco-dependencies-26.0.0.621.zip"), "mismatch message names the bundle version");
    }

    private static void missingDigest(Path work) throws Exception {
        File archive = bundle(work.resolve("missing"), "deveco-dependencies-26.0.0.621.zip", "AAAA");
        for (String missing : new String[] {null, "", "   \t"}) {
            String message = rejection(archive, "26.0.0.621", missing);
            check(message.contains("no trusted SHA-256 digest is configured"),
                "missing digest is rejected: " + message);
            check(message.contains("-P" + DevEcoBundleDigest.SHA256_PROPERTY + "="),
                "missing digest names the property");
            check(message.contains(DevEcoBundleDigest.SHA256_ENVIRONMENT_VARIABLE + "="),
                    "missing digest names the environment variable");
            check(message.contains("gradle.properties"), "missing digest names the user properties file");
            check(message.contains("26.0.0.621"), "missing digest message names the version");
        }
    }

    private static void malformedDigest(Path work) throws Exception {
        File archive = bundle(work.resolve("malformed"), "deveco-dependencies-26.0.0.621.zip", "AAAA");
        String good = DevEcoBundleDigest.sha256Hex(archive);
        String[] malformed = {
                good.substring(0, 63),
                good + "0",
                good.substring(0, 63) + "g",
                "sha256:" + good
        };
        for (String digest : malformed) {
            String message = rejection(archive, "26.0.0.621", digest);
            check(message.contains("malformed"), "malformed digest '" + digest + "' is rejected: " + message);
            check(message.contains("64 hexadecimal characters"), "malformed message states the expected format");
        }
    }

    private static void digestNormalisation(Path work) throws Exception {
        File archive = bundle(work.resolve("normalisation"), "deveco-dependencies-26.0.0.621.zip", "AAAA");
        String digest = DevEcoBundleDigest.sha256Hex(archive);
        DevEcoBundleDigest.verify(archive, "26.0.0.621", digest.toUpperCase(java.util.Locale.ROOT));
        checks++;
        DevEcoBundleDigest.verify(archive, "26.0.0.621", "  " + digest + "\n");
        checks++;
        check(rejection(archive, "26.0.0.621", digest.substring(1) + "0").contains("SHA-256 mismatch"),
                "a digest that differs in its last character is rejected");
    }

    private static void missingArchive(Path work) throws Exception {
        String message = rejection(work.resolve("does-not-exist.zip").toFile(), "26.0.0.621",
                "0000000000000000000000000000000000000000000000000000000000000000");
        check(message.contains("bundle archive not found"), "missing archive is reported: " + message);
    }

    private static String rejection(File archive, String version, String digest) throws IOException {
        try {
            DevEcoBundleDigest.verify(archive, version, digest);
        } catch (DevEcoBundleDigest.VerificationException e) {
            return e.getMessage();
        }
        throw new AssertionError("expected verification of " + archive + " with digest '" + digest + "' to fail");
    }

    /**
     * Creates a bundle with the layout expected by the root build script.
     *
     * @param dir output directory
     * @param name archive name
     * @param marker payload distinguishing the test bundles
     * @return the generated archive
     * @throws IOException if the bundle cannot be written
     */
    private static File bundle(Path dir, String name, String marker) throws IOException {
        Files.createDirectories(dir);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("product-info.json", ("{\"name\":\"" + marker + "\"}").getBytes(StandardCharsets.UTF_8));
        entries.put("plugins/openharmony/lib/deveco-stub.jar", marker.getBytes(StandardCharsets.UTF_8));
        File archive = dir.resolve(name).toFile();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive.toPath()))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return archive;
    }

    private static File write(Path file, byte[] content) throws IOException {
        try (OutputStream out = Files.newOutputStream(file)) {
            out.write(content);
        }
        return file.toFile();
    }

    private static void check(boolean isSatisfied, String description) {
        if (!isSatisfied) {
            throw new AssertionError("FAILED: " + description);
        }
        checks++;
    }
}
