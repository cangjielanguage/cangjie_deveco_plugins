/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.cangjie.testframework.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.Optional;

/**
 * CangjieTestLaunchArgsTest
 */
class CangjieTestLaunchArgsTest {
    private static final String[] VALID_TOKENS = {"com.example.app", "entry", "EntryAbility", "a1_b-2.c", "_x"};

    private static final String[] INVALID_TOKENS = {
        null, "", " ", "com.example app", "com.example;app", "com.example|app", "com.example$app",
        "com.example&app", "com.example/app", "../app", "com.example.app\n", "-D", ".hidden", "a.b()"
    };

    @Test
    void validTokensAreAccepted() {
        for (String token : VALID_TOKENS) {
            assertTrue(CangjieTestLaunchArgs.isValidToken(token), token);
        }
    }

    @Test
    void tokensThatCouldSplitOrRedirectAnArgumentAreRejected() {
        for (String token : INVALID_TOKENS) {
            assertFalse(CangjieTestLaunchArgs.isValidToken(token), String.valueOf(token));
        }
    }

    @Test
    void wakeupCommandIsBuiltFromValidatedArgumentsOnly() {
        assertEquals(Optional.of("aa start -b com.example.app -a EntryAbility -m entry"),
                CangjieTestLaunchArgs.buildWakeupCommand("com.example.app", "EntryAbility", "entry"));
        assertTrue(CangjieTestLaunchArgs.buildWakeupCommand("com.example.app;reboot", "EntryAbility", "entry")
                .isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildWakeupCommand("com.example.app", "Entry Ability", "entry").isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildWakeupCommand("com.example.app", "EntryAbility", "-s").isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildWakeupCommand(null, "EntryAbility", "entry").isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildWakeupCommand("com.example.app", null, "entry").isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildWakeupCommand("com.example.app", "EntryAbility", null).isEmpty());
    }

    @Test
    void testClassArgKeepsClassListAndAddsMethodSeparator() {
        assertEquals(Optional.of("pkg.Tests"), CangjieTestLaunchArgs.buildTestClassArg("pkg.Tests", ""));
        assertEquals(Optional.of("pkg.Tests"), CangjieTestLaunchArgs.buildTestClassArg("pkg.Tests", null));
        assertEquals(Optional.of("TestsA,TestsB"), CangjieTestLaunchArgs.buildTestClassArg("TestsA,TestsB", ""));
        assertEquals(Optional.of("pkg.Tests#case1"), CangjieTestLaunchArgs.buildTestClassArg("pkg.Tests", "case1"));
        assertEquals(Optional.of(""), CangjieTestLaunchArgs.buildTestClassArg("", ""));
    }

    @Test
    void testClassArgRejectsInputThatWouldBeMisreadAsSeparators() {
        assertTrue(CangjieTestLaunchArgs.buildTestClassArg("pkg.Tests#case1", "case2").isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildTestClassArg("pkg.Tests#case1", "").isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildTestClassArg("pkg.Tests", "case1,OtherTests").isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildTestClassArg("pkg.Tests", "case1#case2").isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildTestClassArg("pkg.Tests", "case 1").isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildTestClassArg(null, "case1").isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildTestClassArg("pkg.Tests;reboot", "").isEmpty());
        assertTrue(CangjieTestLaunchArgs.buildTestClassArg("pkg Tests", "").isEmpty());
    }

    @Test
    void testClassArgContainsSeparatorsOnlyWhereTheRunnerInsertedThem() {
        String arg = CangjieTestLaunchArgs.buildTestClassArg("TestsA,TestsB", "case1").orElseThrow();
        assertEquals("TestsA,TestsB#case1", arg);
        assertEquals("TestsA,TestsB".length(), arg.indexOf('#'));
        assertEquals(arg.length() - "case1".length() - 1, arg.indexOf('#'));
    }
}
