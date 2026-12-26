/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.cangjie.projectmgmt.utils;

import java.util.regex.Pattern;

/**
 * Safe argument and command builder for HDC file transfer (#32).
 * <p>
 * HDC file transfers use the file protocol, not a device shell. Quote only paths containing spaces.
 * Package names and PIDs used in shell commands are validated separately.
 *
 * @since 2026
 */
public final class CangjieHdcPaths {
    private static final Pattern BUNDLE = Pattern.compile("[a-zA-Z0-9_][a-zA-Z0-9_.-]*");

    private static final Pattern PID = Pattern.compile("[1-9][0-9]*");

    private static final Pattern WINDOWS_ABSOLUTE = Pattern.compile("^[A-Za-z]:[\\\\/].*");

    private static final Pattern WINDOWS_UNC = Pattern.compile("^(?:\\\\\\\\|//)[^\\\\/]+[\\\\/][^\\\\/]+.*");

    private CangjieHdcPaths() {
    }

    /**
     * Builds the HDC command that receives a file from the device.
     *
     * @param devicePath absolute device path, starting with {@code /}
     * @param localPath absolute local path
     * @return the {@code file recv} command
     * @throws IllegalArgumentException when either path is null or not allowed
     */
    public static String receiveCommand(String devicePath, String localPath) {
        validateDevicePath(devicePath);
        validateLocalPath(localPath);
        return "file recv " + fileArgument(devicePath) + " " + fileArgument(localPath);
    }

    private static String fileArgument(String path) {
        return path.indexOf(' ') < 0 ? path : "\"" + path + "\"";
    }

    /**
     * Is the bundle name valid boolean.
     *
     * @param bundle candidate bundle name
     * @return true when {@code bundle} matches {@code [a-zA-Z0-9_][a-zA-Z0-9_.-]*}
     */
    public static boolean isValidBundle(String bundle) {
        return bundle != null && BUNDLE.matcher(bundle).matches();
    }

    /**
     * Is the process id valid boolean.
     *
     * @param pid candidate process id
     * @return true when {@code pid} is a non-zero positive decimal number
     */
    public static boolean isValidPid(String pid) {
        return pid != null && PID.matcher(pid).matches();
    }

    private static void validateDevicePath(String devicePath) {
        if (devicePath == null || !devicePath.startsWith("/")) {
            throw new IllegalArgumentException("Device path must be absolute and start with '/'");
        }
        validatePathCharactersAndSegments(devicePath, "Device path");
    }

    private static void validateLocalPath(String localPath) {
        if (localPath == null || !(localPath.startsWith("/") || WINDOWS_ABSOLUTE.matcher(localPath).matches()
            || WINDOWS_UNC.matcher(localPath).matches())) {
            throw new IllegalArgumentException("Local path must be absolute");
        }
        validatePathCharactersAndSegments(localPath, "Local path");
    }

    private static void validatePathCharactersAndSegments(String path, String label) {
        for (int i = 0; i < path.length(); i++) {
            char ch = path.charAt(i);
            if (Character.isISOControl(ch) || ch == '"') {
                throw new IllegalArgumentException(label + " contains a forbidden character");
            }
        }
        for (String segment : path.split("[/\\\\]")) {
            if (".".equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException(label + " contains a dot segment");
            }
        }
    }
}
