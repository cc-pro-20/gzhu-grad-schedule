/**
 * 最小真实探针：只登录一次，验证"默认学期 = 当前学期"与本地缓存。
 *
 * 用法：
 *   set GZHU_USER=...  GZHU_PASS=...
 *   node run-quick-cache.js
 *
 * 比 run-live-check.js 轻得多（只登录一次），学校 WAF 容易限流时优先用这个。
 * 它复用 App 真实的 KbRepository：refreshCache 联网一次写缓存，
 * 之后 cachedKb 在本地算出当前周/第 1/2 周。
 */
'use strict';

const fs = require('fs');
const path = require('path');
const { spawnSync } = require('child_process');

const JAVA_HOME = require('./paths').requireJavaHome('run-quick-cache.js');
const JAVAC = path.join(JAVA_HOME, 'bin', 'javac.exe');
const JAVA = path.join(JAVA_HOME, 'bin', 'java.exe');
const ROOT = __dirname;
const SRC = path.join(ROOT, 'app', 'src', 'cn', 'edu', 'gzhu', 'kb');
const STUBS = path.join(ROOT, 'test', 'stubs');
const OUT = path.join(ROOT, 'build', 'quicktest');
const LOG_OUT = path.join(ROOT, 'build', '_quick_out.log');
const LOG_ERR = path.join(ROOT, 'build', '_quick_err.log');

const user = process.env.GZHU_USER;
const pass = process.env.GZHU_PASS;
if (!user || !pass) {
  console.error('请先设置环境变量 GZHU_USER / GZHU_PASS');
  process.exit(1);
}

function run(exe, args, extraEnv) {
  fs.mkdirSync(path.dirname(LOG_OUT), { recursive: true });
  const o = fs.openSync(LOG_OUT, 'w');
  const e = fs.openSync(LOG_ERR, 'w');
  const r = spawnSync(exe, args, {
    cwd: ROOT,
    stdio: ['ignore', o, e],
    env: extraEnv ? Object.assign({}, process.env, extraEnv) : process.env,
  });
  fs.closeSync(o);
  fs.closeSync(e);
  return {
    status: r.status,
    error: r.error,
    output: fs.readFileSync(LOG_OUT, 'utf8') + fs.readFileSync(LOG_ERR, 'utf8'),
  };
}

function walk(dir, acc = []) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, e.name);
    if (e.isDirectory()) walk(full, acc);
    else if (full.endsWith('.java')) acc.push(full);
  }
  return acc;
}

const NEEDED = [
  'Json.java', 'KbStore.java', 'CredentialStore.java', 'MemoryStores.java',
  'Http.java', 'School.java', 'Des.java', 'KbModel.java',
  'KbRepository.java', 'LoginState.java', 'Diag.java',
];
const files = NEEDED.map((f) => path.join(SRC, f))
  .concat(walk(STUBS))
  .concat([path.join(ROOT, 'test', 'QuickCache.java')]);

fs.rmSync(OUT, { recursive: true, force: true });
fs.mkdirSync(OUT, { recursive: true });

let r = run(JAVAC, ['-encoding', 'UTF-8', '-nowarn', '-d', OUT, ...files]);
if (r.error || r.status !== 0) {
  console.error('编译失败:');
  console.error(r.output.trim().slice(0, 5000));
  process.exit(1);
}

r = run(JAVA, ['-Dfile.encoding=UTF-8', '-cp', OUT, 'QuickCache'], {
  GZHU_USER: user,
  GZHU_PASS: pass,
});
console.log(r.output.trim());
process.exit(r.status === 0 && r.output.includes('节次=') ? 0 : r.status || 1);
