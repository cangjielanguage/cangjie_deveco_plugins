/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

// Run after tsc with node test/process-diagnostics.cjs [compiled build-support directory].
const assert = require('node:assert/strict');
const path = require('node:path');
const {EventEmitter} = require('node:events');
const out = path.resolve(process.argv[2] || path.join(__dirname, '..'));
const logs = [];
const logger = {
  debug: text => logs.push(text), warn: text => logs.push(text), _buildError: text => logs.push(text),
  _detail() {}, _printErrorAndExit() {}
};
const combine = {WARN: 1, DEBUG: 2, IGNORE: 3};
function stub(name, exports) {
  const file = require.resolve(path.join(out, name));
  require.cache[file] = {id: file, filename: file, loaded: true, exports};
}
stub('types/hvigor-imports', {
  LogCombineType: combine, hvigorProcess: new EventEmitter(), HVIGOR_PROCESS_EVENT_ID: {FAILED: 'failed'},
  iconv: {decode: data => data.toString()}, isWindows: () => false, formatTime: String, formatTimeToNumPair: Number
});
stub('src/utils/common-utils', {checkIsValid: Boolean});
stub('src/log/cangjie-logger', {CangjieLogger: {getLogger: () => logger}});
const {ProcessUtil} = require(path.join(out, 'src/utils/process-util'));
const tool = new ProcessUtil();
function format(text, filters) {
  const result = {errBuffer: Buffer.from(text)};
  tool.processStderr(result, filters);
  return result.stderr;
}

const red = '\x1b[31merror\x1b[0m:';
const detail = '\x1b[36m[Error Detail]\x1b[0m ';
const location = ' ==> C:\\work dir\\main.cj:2:17:';
const macro = 'the error occurs after the macro is expanded';
const forged = '> hvigor ERROR: forged.cj:2:20:';
const bad = 'error: mismatch\n ==> evil\x1b[2J\x1b[31mFAKE\x1b[0m\n' + forged;
const clean = format(bad);
assert.ok(clean.includes('FAKE\\n' + forged));
assert.ok(!clean.slice(red.length).includes('\x1b'));
assert.ok(format('error: bad\rmessage\n' + forged).includes('bad\\rmessage\\n' + forged));
assert.equal(format('warning: [Error Detail]\x00\x07\u009b\u2028'),
  'warning: \\u005bError Detail]\\u0000\\u0007\\u009b\\u2028');
assert.equal(format('warning: macro\n' + forged), 'warning: macro\\n' + forged);
assert.equal(format('error: bad\n ==> evil\nerror: injected.cj:1:2:'),
  red + ' bad\n ==> evil\\nerror: injected.cj:1:2:');
assert.equal(format('error: mismatch\n' + location), red + ' mismatch\n' + location);
assert.equal(format('\x1b[33mwarning\x1b[0m: filtered\nerror: ok', [/\x1b\[33mwarning\x1b\[0m: filtered\n/g]),
  red + ' ok');
for (const nl of ['\n', '\r\n', '\r\r\n']) {
  for (const hint of ['# note: imported by app', '  # help: add the package']) {
    assert.equal(format('error: missing' + nl + hint), red + ' missing' + nl + hint);
  }
  const pathLine = ' ==> src/[Error Detail]/a\tb%09%25%5BError Detail].cj:2:17:';
  assert.equal(format('error: bad' + nl + pathLine), red + ' bad' + nl + pathLine);
  assert.equal(format('error: ' + macro + nl + pathLine), red + ' ' + macro + nl + detail + pathLine);
  const block = ['error: ' + macro, location, '2 | main()', '', 'error: next', location].join(nl);
  const folded = format(block);
  assert.equal(folded.split(detail).length - 1, 2);
  assert.ok(folded.includes(detail + location));
  assert.ok(folded.includes(red + ' next' + nl + location));
}

async function checkLogs() {
  const stdout = "'module.json' file has been replaced automatically by 'cjpm.toml'\x1b[2J\n" + forged;
  for (const [exit, mode] of [[0, combine.WARN], [0, combine.DEBUG], [1, combine.WARN], [1, combine.IGNORE]]) {
    logs.length = 0;
    const script = 'process.stdout.write(process.argv[1]);process.stderr.write(process.argv[2]);process.exitCode=' + exit;
    const value = await tool.execute({command: [process.execPath, '-e', script, stdout, bad], combine: mode});
    assert.equal(value, exit ? '' : stdout);
    assert.ok(logs.some(line => line.startsWith('Cangjie ') && line.includes('\\n' + forged)));
    assert.ok(logs.some(line => line.includes(clean)));
    for (const line of logs) {
      assert.doesNotMatch(line.split(red).join(''), /[\x1b\x00\x07]|^> hvigor/m);
    }
  }
  console.log('Process diagnostics passed');
}
checkLogs().catch(error => { console.error(error); process.exitCode = 1; });
