/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

import type {BooleanCallback} from '../../types/hvigor-imports';
import {
  formatTime,
  formatTimeToNumPair,
  HVIGOR_PROCESS_EVENT_ID,
  hvigorProcess,
  iconv,
  isWindows,
  LogCombineType,
  OhosLogger
} from '../../types/hvigor-imports';
import {type ChildProcess, execSync, spawn, type SpawnOptionsWithoutStdio, type SpawnSyncOptions} from 'child_process';
import fs from 'fs';
import * as os from 'os';
import path from 'path';
import {checkIsValid, killProcessAndChildren} from './common-utils';
import {CangjieLogger} from '../log/cangjie-logger';

const ESC = '\x1b';
const COMPILER_STYLE = new RegExp(`${ESC}\\[[0-9;]*m`, 'g');

function escapeLogField(text: string, location = false): string {
  const escaped = text.replace(/[\p{Cc}\p{Zl}\p{Zp}]/gu, ch => {
    if (location && ch === '\t') {
      return ch;
    }
    if (ch === '\n' || ch === '\r') {
      return ch === '\n' ? '\\n' : '\\r';
    }
    return `\\u${ch.charCodeAt(0).toString(16).padStart(4, '0')}`;
  });

  // The IDE looks up the path verbatim, including tabs and literal marker text.
  return location ? escaped : escaped.replace(/\[Error Detail]/g, '\\u005bError Detail]');
}

function formatDiagnostics(text: string): string {
  // Remove compiler styling before adding our own color and folding markers.
  const lines = text.replace(COMPILER_STYLE, '').split(/(\r?\r?\n)/);
  const output: string[] = [];
  let inLocation = false;
  let inMessage = false;
  for (let i = 0; i < lines.length; i += 2) {
    const separator = i === 0 ? '' : lines[i - 1];

    const location = /^\s*==>/.test(lines[i]);
    const line = escapeLogField(lines[i], location);
    const header = /^(?:error|warning|note|help|\s*#\s*(?:note|help)):/.test(line);
    const source = /^\s*(?:\d+\s*)?\|/.test(line);
    const summary = /^\d+ (?:errors?|warnings?) generated,/.test(line);
    const continuation: boolean = inMessage && !!line && !location && !header && !source && !summary;
    const embedded: boolean = inLocation || continuation;
    output.push(embedded ? escapeLogField(separator) : separator);
    output.push(!embedded && /^\s*>/.test(line) ? `| ${line}` : line);

    // A filename can span physical lines. Only its trailing line/column ends the location.
    inLocation = (inLocation || location) && !/:\d+(?::\d+)?:?\s*$/.test(line);
    inMessage = !inLocation && (header || continuation);
  }
  return output.join('');
}

const DEFAULT_OUTPUT_LIMIT = 16 * 1024 * 1024;
const TRUNCATED = '[output truncated]';

// Grow only as needed. Once full, keep the prefix and rotate the suffix in place.
class OutputBuffer {
  private bytes = Buffer.alloc(0);
  private length = 0;
  private cursor?: number;
  private readonly limit: number;

  constructor(limit = DEFAULT_OUTPUT_LIMIT) {
    this.limit = Number.isSafeInteger(limit) && limit > 0 ? limit : DEFAULT_OUTPUT_LIMIT;
  }

  append(chunk: Buffer): void {
    const count = Math.min(chunk.length, this.limit - this.length);
    if (this.length + count > this.bytes.length) {
      const capacity = Math.max(this.length + count, this.bytes.length * 2);
      const expanded = Buffer.allocUnsafe(Math.min(this.limit, capacity));
      this.bytes.copy(expanded, 0, 0, this.length);
      this.bytes = expanded;
    }
    chunk.copy(this.bytes, this.length, 0, count);
    this.length += count;
    if (count < chunk.length) {
      this.rotate(chunk.subarray(count));
    }
  }

  private rotate(chunk: Buffer): void {
    const start = Math.floor(this.limit / 2);
    const size = this.limit - start;
    if (chunk.length >= size) {
      chunk.copy(this.bytes, start, chunk.length - size);
      this.cursor = start;
      return;
    }
    const offset = this.cursor ?? start;
    const written = chunk.copy(this.bytes, offset);
    chunk.copy(this.bytes, start, written);
    this.cursor = start + (offset - start + chunk.length) % size;
  }

  finish(): Buffer {
    if (this.cursor === undefined) {
      return this.bytes.subarray(0, this.length);
    }
    const start = Math.floor(this.limit / 2);
    return Buffer.concat([this.bytes.subarray(0, start), Buffer.from(TRUNCATED),
      this.bytes.subarray(this.cursor), this.bytes.subarray(start, this.cursor)]);
  }
}

/**
 * Tool class for executing commands.
 *
 * @since 2024-01-14
 */
export class ProcessUtil {
  private _log: OhosLogger = CangjieLogger.getLogger(ProcessUtil.name);
  private readonly _moduleName: string;
  private readonly _taskName: string;
  private readonly _errLog: string;
  private readonly _ohosCharset: string;
  private readonly _solution: string;
  private readonly _defaultOptions: SpawnSyncOptions = {
    encoding: null,
    windowsHide: true,
  };

  constructor(moduleName = 'root', taskName = 'defaultTask', errLog = '01101000 Tools execution failed.',
    solution = 'Please check the message from tools.',
    charset = isWindows() ? 'GBK' : 'utf-8') {
    this._moduleName = moduleName;
    this._taskName = taskName;
    this._errLog = errLog;
    this._solution = solution;
    this._ohosCharset = charset;
  }

  private static makeError(stdout: string, stderr: string, errorObj: any, exitCode: number | null, command: string,
    escapedCommand: string): any {
    const safeCommand = escapeLogField(command);
    const spawnMessage = exitCode === undefined ? `failed: ${safeCommand}` :
      `Command failed with exit code ${exitCode}: ${safeCommand}`;
    const isError = Object.prototype.toString.call(errorObj) === '[object Error]';
    const shortMessage = isError ? `${spawnMessage}\n${errorObj.message}` : spawnMessage;
    const message = [shortMessage, stderr, escapeLogField(stdout)].filter(Boolean).join('\n');
    let error = errorObj;
    if (isError) {
      error.originalMessage = error.message;
      error.message = message;
    } else {
      error = new Error(message);
    }

    error.shortMessage = shortMessage;
    error.command = command;
    error.escapedCommand = escapedCommand;
    error.exitCode = exitCode;
    error.stdout = stdout;
    error.stderr = stderr;

    if ('bufferedData' in error) {
      delete error.bufferedData;
    }

    error.failed = true;
    return error;
  }

  async execute(executeOptions: ExecuteOptions): Promise<string> {
    const {command, options, filterMsgs, combine = LogCombineType.WARN, specialLogCallBack} = executeOptions;
    const mergedOptions = this.processOptionsFactory(options);
    const result: ExecuteResult = {stdout: '', stderr: '', errBuffer: Buffer.from('')};

    try {
      this.validateExecuteFile(command[0]);
      const start = Number(process.hrtime.bigint());
      const spawnChildProcess = spawn(command[0], command.slice(1), mergedOptions);
      this.captureOutput(spawnChildProcess, result, mergedOptions.maxBuffer);
      this.setupProcessFailHandler(spawnChildProcess);

      await this.handleProcessCompletion({
        spawnChildProcess,
        result,
        filterMsgs,
        combine,
        specialLogCallBack,
        command,
        start,
      });
      return result.stdout;
    } catch (e) {
      this.handleException(e, combine);
      return '';
    }
  }

  private captureOutput(child: ChildProcess, result: ExecuteResult, limit?: number): void {
    const stdout = new OutputBuffer(limit);
    const stderr = new OutputBuffer(limit);
    const onOutput = (chunk: Buffer): void => stdout.append(chunk);
    const onErrorOutput = (chunk: Buffer): void => stderr.append(chunk);
    child.stdout?.on('data', onOutput);
    child.stderr?.on('data', onErrorOutput);
    child.once('close', () => {
      child.stdout?.off('data', onOutput);
      child.stderr?.off('data', onErrorOutput);
      result.stdout = iconv.decode(stdout.finish(), this._ohosCharset);
      result.errBuffer = stderr.finish();
      if (result.stdout) {
        this._log.debug(escapeLogField(result.stdout));
      }
    });
  }

  /**
   * Input Parameter options Required for Generating execa
   *
   * @param options - Input parameters
   */
  processOptionsFactory(options: SpawnSyncOptions | undefined | SpawnOptionsWithoutStdio): SpawnSyncOptions {
    if (options) {
      options.windowsHide = true;
    }
    if (options?.env) {
      if (isWindows()) {
        options.env = {
          ...this.normalizeWindowsPathEnv(process.env),
          ...this.normalizeWindowsPathEnv(options.env),
        };
      } else {
        options.env = {
          ...process.env,
          ...options.env,
        };
        if (options.env.path && process.env.PATH) {
          options.env.path = `${process.env.PATH}:${options.env.path}`;
        }
      }
    }

    return {
      ...this._defaultOptions,
      ...options,
    };
  }

  private normalizeWindowsPathEnv(env: NodeJS.ProcessEnv): NodeJS.ProcessEnv {
    const normalizedEnv: NodeJS.ProcessEnv = {};
    for (const [key, value] of Object.entries(env)) {
      if (key.toLowerCase() === 'path') {
        // Keep the last defined value, including an explicitly empty PATH.
        if (value !== undefined || !Object.prototype.hasOwnProperty.call(normalizedEnv, 'PATH')) {
          normalizedEnv.PATH = value;
        }
      } else {
        normalizedEnv[key] = value;
      }
    }
    return normalizedEnv;
  }

  private handleException(e: any, combine: LogCombineType): void {
    if (e.stderr?.length > 0) {
      // Print the command content to facilitate fault demarcation and locating.
      // Process sensitive information such as the password.
      const regex = /(?<pwdKeyName>-keystorePwd|-keyPwd) \S+/g;
      const command = e.command?.replace(regex, '$<pwdKeyName> ***');
      this._log.debug(`ERROR: command = ${escapeLogField(command ?? '')}`);
      this._log._buildError(combine === LogCombineType.IGNORE ? `${this._errLog}${os.EOL}${e.message}` :
        `${this._errLog}${os.EOL}${e.stderr}`);
    } else {
      this._log._buildError(`${this._errLog}${os.EOL}${escapeLogField(e.message ?? '')}`);
    }
    this._log._detail(this._solution);
    this._log._printErrorAndExit(this._moduleName);
  }

  private validateExecuteFile(file: string): void {
    if (file === 'java' || file === 'javac') {
      return;
    }
    if (!fs.existsSync(path.normalize(file))) {
      this._log.printErrorExit('FILE_NOT_FOUNF_OR_UNEXCUTABLE', [file], [[file], [file]]);
    }
  }

  private setupProcessFailHandler(process: ChildProcess): void {
    const onFailure = (): void => {
      if (process.exitCode !== null || process.pid === undefined) {
        return;
      }
      this.killProcess(process.pid);
    };
    hvigorProcess.prependListener(HVIGOR_PROCESS_EVENT_ID.FAILED, onFailure);
    process.once('close', () => hvigorProcess.removeListener(HVIGOR_PROCESS_EVENT_ID.FAILED, onFailure));
  }

  private killProcess(pid: number): void {
    try {
      if (isWindows()) {
        execSync(`taskkill /T /F /PID ${pid}`,
          {windowsHide: true, env: {Path: 'C:\\Windows;C:\\Windows\\system32'}, stdio: 'ignore'});
      } else {
        killProcessAndChildren(pid);
      }
    } catch (e) {
      // do nothing
    }
  }

  private async handleProcessCompletion(options: CompletionOptions): Promise<void> {
    const {spawnChildProcess, result, filterMsgs, combine, specialLogCallBack, command, start} = options;

    return new Promise<void>((resolve, reject) => {
      spawnChildProcess.once('error', reject);
      spawnChildProcess.once('close', (code) => {
        this._log.debug(
          `cjpm build after: ${formatTime(formatTimeToNumPair(Number(process.hrtime.bigint()) - start))}`
        );
        this.handleStdout(result);
        this.processStderr(result, filterMsgs);

        if (code === 0) {
          this.handleSuccessfulCompletion(result, specialLogCallBack, combine, resolve);
        } else {
          reject(ProcessUtil.makeError(result.stdout.trim(), result.stderr.trim(), '', code, command.join(' '),
            command.join(' ')));
        }
      });
    });
  }

  private handleStdout(result: ExecuteResult): void {
    if (checkIsValid(result.stdout) &&
      result.stdout.includes('\'module.json\' file has been replaced automatically by \'cjpm.toml\'')) {
      const reg = /\r?\ncjpm build success\r?\n/;
      if (reg.test(result.stdout)) {
        result.stdout = result.stdout.replace(reg, '');
      }
      this._log.warn(`Cangjie ${escapeLogField(result.stdout)}`);
    }
  }

  private processStderr(result: ExecuteResult, filterMsgs?: RegExp[]): void {
    if (result.errBuffer.length > 0) {
      let stderr = this.decodeStderr(result.errBuffer);

      // Existing warning filters match the compiler's original SGR sequences.
      filterMsgs?.forEach(item => {
        stderr = stderr.replace(item, '');
      });
      const error = formatDiagnostics(stderr).replace(/^error:/gm, '\x1b[31merror\x1b[0m:');
      result.stderr = this.extractErrors(error).trim();
      if (result.errBuffer.includes(TRUNCATED) && !result.stderr.includes(TRUNCATED)) {
        result.stderr += os.EOL + TRUNCATED;
      }
    }
  }

  private extractErrors(errorOutput: string): string {
    // 正则表达式解释：
    // 1. (\x1b\[31merror\x1b\[0m:): 匹配错误开头（红色"error"文本）
    // 2. ([\s\S]*?): 非贪婪匹配任意字符（包括换行）
    // 3. (?=\r\r\n\r\r\n|\x1b\[31merror\x1b\[0m:|$): 前瞻断言，匹配结束条件
    const start = `${ESC}\\[31merror${ESC}\\[0m:`;
    const errorRegex = new RegExp(`(?<errorItem>${start}[\\s\\S]*?)(?=\\r?\\r?\\n\\r?\\r?\\n|${start}|$)`, 'g');
    const errors: string[] = [];
    let match;
    let lastIndex = 0;
    let resContent = '';

    let firstMatchStartIndex = -1;
    const tempMatch = errorRegex.exec(errorOutput);
    if (tempMatch) {
      firstMatchStartIndex = tempMatch.index;
      errorRegex.lastIndex = 0;
    }
    let preContent = '';
    if (firstMatchStartIndex > 0) {
      preContent = errorOutput.substring(0, firstMatchStartIndex).trim();
      lastIndex = firstMatchStartIndex;
    }
    while ((match = errorRegex.exec(errorOutput)) !== null) {
      const error = match.groups?.errorItem;
      if (error !== undefined) {
        lastIndex = errorRegex.lastIndex;
        errors.push(this.addFoldContent(error));
      }
    }
    resContent = errors.join('\r\r\n\r\r\n');
    if (preContent.length > 0) {
      resContent = `${preContent}\r\r\n${resContent}`;
    }
    const summaryContent = errorOutput.slice(lastIndex);
    resContent += summaryContent;
    return resContent;
  }

  private addFoldContent(content: string): string {
    if (content.includes('the error occurs after the macro is expanded')) {
      return content.replace(/\n/g, '\n\u001b[36m[Error Detail]\u001b[0m ');
    }
    return content;
  }

  private decodeStderr(errBuffer: Buffer): string {
    const regex =
      /(?<errGeneratedNum>\d+) error(?<gNums>s)? generated, (?<errPrintedNum>\d+) error(?<pNums>s)? printed\./;
    const stderr = iconv.decode(errBuffer, this._ohosCharset);
    return isWindows() && regex.test(stderr) ? iconv.decode(errBuffer, 'utf-8') : stderr;
  }

  private handleSuccessfulCompletion(
    result: ExecuteResult,
    specialLogCallBack?: BooleanCallback,
    combine?: LogCombineType,
    resolve?: () => void
  ): void {
    if (specialLogCallBack?.(result, this._ohosCharset)) {
      resolve?.();
      return;
    }
    if (combine === LogCombineType.DEBUG) {
      this._log.debug(result.stderr);
    }
    if (combine === LogCombineType.WARN) {
      this._log.warn(result.stderr);
    }
    resolve?.();
  }
}

interface ExecuteResult {
  stdout: string;
  stderr: string;
  errBuffer: Buffer;
}

interface ExecuteOptions {
  command: string[];
  options?: SpawnSyncOptions;
  filterMsgs?: RegExp[];
  combine?: LogCombineType;
  specialLogCallBack?: BooleanCallback;
}

interface CompletionOptions {
  spawnChildProcess: ChildProcess;
  result: ExecuteResult;
  filterMsgs?: RegExp[];
  combine: LogCombineType;
  specialLogCallBack?: BooleanCallback;
  command: string[];
  start: number;
}
