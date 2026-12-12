'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { spawnSync } = require('node:child_process');

// Exercise the runtime from Docker's actual COPY inputs, without borrowing local source files.
test('Docker COPY contents can start the packaged gateway', () => {
  const context = __dirname;
  const staging = fs.mkdtempSync(path.join(os.tmpdir(), 'ims-gateway-image-'));
  try {
    const entries = fs.readdirSync(context);
    for (const line of fs.readFileSync(path.join(context, 'Dockerfile'), 'utf8').split(/\r?\n/).filter(l => l.startsWith('COPY '))) {
      const words = line.trim().split(/\s+/).slice(1);
      assert.equal(words.pop(), './', 'Update the packaging probe for a new destination');
      for (const source of words) {
        const escaped = source.split('*').map(p => p.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('.*');
        const files = entries.filter(name => new RegExp('^' + escaped + '$').test(name));
        assert.ok(files.length, 'COPY source missing: ' + source);
        for (const name of files) fs.copyFileSync(path.join(context, name), path.join(staging, name));
      }
    }
    const childEnv = { ...process.env, NODE_PATH: path.join(context, 'node_modules') };
    delete childEnv.NODE_TEST_CONTEXT;
    const result = spawnSync(process.execPath, ['--test', '--test-reporter=tap', 'image-smoke.test.js'], {
      cwd: staging, encoding: 'utf8', timeout: 20000, windowsHide: true,
      env: childEnv,
    });
    assert.equal(result.status, 0, result.error?.message || result.stdout + result.stderr);
    assert.match(result.stdout, /^# tests 1$/m);
    assert.match(result.stdout, /^# pass 1$/m);
  } finally {
    assert.equal(path.dirname(path.resolve(staging)), path.resolve(os.tmpdir()));
    assert.ok(path.basename(staging).startsWith('ims-gateway-image-'));
    fs.rmSync(staging, { recursive: true, force: true });
  }
});
