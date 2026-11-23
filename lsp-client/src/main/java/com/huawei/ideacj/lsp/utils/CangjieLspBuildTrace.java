/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.ideacj.lsp.utils;

import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;

import org.wso2.lsp4intellij.client.languageserver.wrapper.LanguageServerWrapper;
import org.wso2.lsp4intellij.utils.LogThreshold;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Samples editor-side LSP outcomes once per kind after each project build.
 *
 * @since 2026-11-23
 */
public final class CangjieLspBuildTrace {
    private static final Logger LOG = Logger.getInstance(CangjieLspBuildTrace.class);
    private static final Key<CangjieLspBuildTrace> KEY = Key.create("cangjie.lsp.buildTrace");

    private final Set<Outcome> logged = ConcurrentHashMap.newKeySet();
    private final String context;

    private CangjieLspBuildTrace(Project project) {
        context = "[CangjieLspBuild] project=" + projectId(project) + " build=" + id(this);
    }

    /**
     * Starts a new diagnostic sample after a build when debug logging is enabled.
     *
     * @param project the project whose build completed
     * @return the sample for this build, or empty if debug logging is disabled
     */
    public static Optional<CangjieLspBuildTrace> afterBuild(Project project) {
        if (!LOG.isDebugEnabled()) {
            return Optional.empty();
        }
        CangjieLspBuildTrace trace = new CangjieLspBuildTrace(project);
        project.putUserData(KEY, trace);
        return Optional.of(trace);
    }

    /**
     * Looks up the current sample when debug logging is enabled.
     *
     * @param project the editor project, if available
     * @return the current sample, or empty if unavailable
     */
    public static Optional<CangjieLspBuildTrace> forProject(Project project) {
        if (!LOG.isDebugEnabled() || project == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(project.getUserData(KEY));
    }

    /**
     * Logs the LSP decision made for a completed build.
     *
     * @param isBuildSuccessful whether the build succeeded
     * @param action the action chosen by the build listener
     * @param wrapper the wrapper found by the build listener, if any
     */
    public void buildEnd(boolean isBuildSuccessful, String action, LanguageServerWrapper wrapper) {
        if (LOG.isDebugEnabled()) {
            LOG.debug(context + " buildEnd success=" + isBuildSuccessful + " action=" + action + wrapperState(wrapper));
        }
    }

    /**
     * Logs the project used by an existing connection call after it returns.
     *
     * @param action the connection operation that returned
     * @param targetProject the project passed to that operation
     */
    public void connectionReturned(String action, Project targetProject) {
        if (LOG.isDebugEnabled()) {
            LOG.debug(context + " " + action + " returned targetProject=" + projectId(targetProject));
        }
    }

    /**
     * Records the first Cangjie editor with no LSP event manager in this build sample.
     *
     * @param editor the editor where completion was invoked
     */
    public void noEditorManager(Editor editor) {
        if (LOG.isDebugEnabled() && !editor.isDisposed() && !logged.contains(Outcome.NO_EDITOR_MANAGER)) {
            VirtualFile file = editor.getVirtualFile();
            if (file != null && "cj".equalsIgnoreCase(file.getExtension()) && logged.add(Outcome.NO_EDITOR_MANAGER)) {
                logCompletion("outcome=" + Outcome.NO_EDITOR_MANAGER + " file=" + file.getName());
            }
        }
    }

    /**
     * Records the first completion result of each kind in this build sample.
     *
     * @param editor the editor that initiated completion
     * @param wrapper the wrapper already associated with the editor
     * @param outcome the observed completion result
     * @param queuedAt the monotonic time when completion was queued
     */
    public void completion(Editor editor, LanguageServerWrapper wrapper, Outcome outcome, long queuedAt) {
        if (LOG.isDebugEnabled()) {
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - queuedAt);
            Outcome sample = (outcome == Outcome.REPLY || outcome == Outcome.NULL_REPLY)
                    && elapsedMs > LogThreshold.COMPLETION.getThreshold() ? Outcome.SLOW_REPLY : outcome;
            if (logged.add(sample)) {
                VirtualFile file = editor.isDisposed() ? null : editor.getVirtualFile();
                String fileName = file == null ? "none" : file.getName();
                logCompletion("outcome=" + sample + " file=" + fileName
                        + " elapsedMs=" + elapsedMs + wrapperState(wrapper));
            }
        }
    }

    private void logCompletion(String details) {
        if (LOG.isDebugEnabled()) {
            LOG.debug(context + " completion " + details);
        }
    }

    private static String wrapperState(LanguageServerWrapper wrapper) {
        if (wrapper == null) {
            return " wrapper=none";
        }
        return " wrapper=" + id(wrapper) + " owner=" + projectId(wrapper.getProject())
                + " status=" + wrapper.getStatus();
    }

    private static String projectId(Project project) {
        if (project == null) {
            return "none";
        }
        return (project.isDisposed() ? "" : project.getName()) + "#" + id(project);
    }

    private static String id(Object object) {
        return Integer.toHexString(System.identityHashCode(object));
    }

    /**
     * Editor-side observations used for diagnostic sampling.
     */
    public enum Outcome {
        NO_EDITOR_MANAGER, REQUEST_UNAVAILABLE, REPLY, NULL_REPLY, SLOW_REPLY, TIMEOUT, INTERRUPTED, REQUEST_ERROR
    }
}
