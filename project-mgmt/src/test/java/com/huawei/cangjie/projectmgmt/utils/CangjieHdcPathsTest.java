/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.cangjie.projectmgmt.utils;

/**
 * Plain JDK regression runner for {@link CangjieHdcPaths}.
 *
 * @since 2026
 */
public final class CangjieHdcPathsTest {
    private CangjieHdcPathsTest() {
    }

    /**
     * Runs the tests.
     *
     * @param args unused
     */
    public static void main(String[] args) {
        testCommands();
        testRejectedCommands();
        testBundle();
        testPid();
    }

    private static void testCommands() {
        assertEquals("file recv /data/R&D/test C:/R&D/reports",
            CangjieHdcPaths.receiveCommand("/data/R&D/test", "C:/R&D/reports"));
        assertEquals("file recv \"/data/local/tmp/app 测试.zip\" \"/home/user/下载 目录/app 测试.zip\"",
            CangjieHdcPaths.receiveCommand("/data/local/tmp/app 测试.zip", "/home/user/下载 目录/app 测试.zip"));
        assertEquals("file recv /data/local/tmp/a.zip \"C:\\Users\\测试 用户\\coverage\\report 2026.zip\"",
            CangjieHdcPaths.receiveCommand("/data/local/tmp/a.zip",
                "C:\\Users\\测试 用户\\coverage\\report 2026.zip"));
        assertEquals("file recv /data/local/tmp/a.zip C:/coverage/a.zip",
            CangjieHdcPaths.receiveCommand("/data/local/tmp/a.zip", "C:/coverage/a.zip"));
        assertEquals("file recv \"/data/local/tmp/a b.zip\" \"\\\\server\\share\\下载 目录\\a b.zip\"",
            CangjieHdcPaths.receiveCommand("/data/local/tmp/a b.zip",
                "\\\\server\\share\\下载 目录\\a b.zip"));
        assertEquals("file recv \"/data/测试 目录/coverage/report.zip\" /coverage/report.zip",
            CangjieHdcPaths.receiveCommand("/data/测试 目录/coverage/report.zip", "/coverage/report.zip"));
    }

    private static void testRejectedCommands() {
        assertRejected(() -> CangjieHdcPaths.receiveCommand("data/local/tmp/a.zip", "/tmp/a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand(null, "/tmp/a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/a.zip", null));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/a.zip", "relative/a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/a.zip", "C:relative/a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("data/a.zip", "/tmp/a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/../a.zip", "/tmp/a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/./a.zip", "/tmp/a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("/data\\..\\a.zip", "/tmp/a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/a.zip", "C:\\tmp\\..\\a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/a.zip", "C:\\tmp\\.\\a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/a.zip", "/tmp\\.\\a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/\"a.zip", "/tmp/a.zip"));
        assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/a.zip", "\\\\server"));
        for (String ch : new String[] {"\"", "\n", "\r", "\t", "\u0000", "\u007f"}) {
            assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/a" + ch + "b.zip", "/tmp/a.zip"));
            assertRejected(() -> CangjieHdcPaths.receiveCommand("/data/a.zip", "/tmp/a" + ch + "b.zip"));
        }
    }

    private static void testBundle() {
        assertTrue(CangjieHdcPaths.isValidBundle("com.example.app"));
        assertTrue(CangjieHdcPaths.isValidBundle("_bundle-1.2"));
        assertTrue(CangjieHdcPaths.isValidBundle("A"));
        assertFalse(CangjieHdcPaths.isValidBundle(null));
        assertFalse(CangjieHdcPaths.isValidBundle(""));
        assertFalse(CangjieHdcPaths.isValidBundle(".hidden"));
        assertFalse(CangjieHdcPaths.isValidBundle("-bad"));
        assertFalse(CangjieHdcPaths.isValidBundle("com/example"));
        assertFalse(CangjieHdcPaths.isValidBundle("com example"));
        assertFalse(CangjieHdcPaths.isValidBundle("com;example"));
    }

    private static void testPid() {
        assertTrue(CangjieHdcPaths.isValidPid("1"));
        assertTrue(CangjieHdcPaths.isValidPid("12345"));
        assertFalse(CangjieHdcPaths.isValidPid(null));
        assertFalse(CangjieHdcPaths.isValidPid(""));
        assertFalse(CangjieHdcPaths.isValidPid("0"));
        assertFalse(CangjieHdcPaths.isValidPid("00"));
        assertFalse(CangjieHdcPaths.isValidPid("-1"));
        assertFalse(CangjieHdcPaths.isValidPid("+1"));
        assertFalse(CangjieHdcPaths.isValidPid("12a"));
        assertFalse(CangjieHdcPaths.isValidPid(" 12"));
    }

    private static void assertEquals(String expected, String actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void assertTrue(boolean isActual) {
        if (!isActual) {
            throw new AssertionError("Expected true");
        }
    }

    private static void assertFalse(boolean isActual) {
        if (isActual) {
            throw new AssertionError("Expected false");
        }
    }

    private static void assertRejected(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected IllegalArgumentException");
    }
}
