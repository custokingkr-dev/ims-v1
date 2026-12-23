'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const META = '/api/v1/notifications/provider-reports/meta/whatsapp';
const VERIFY = 'synthetic-independent-verification-token';
let upstream, gateway, base, owner, authPolicy, tracing;
let seen = [];

async function listen(server) {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  return `http://127.0.0.1:${server.address().port}`;
}
test.before(async () => {
  upstream = http.createServer((req, res) => {
    const chunks = [];
    req.on('data', chunk => chunks.push(chunk));
    req.on('end', () => {
      seen.push({ url: req.url, method: req.method, headers: req.headers, body: Buffer.concat(chunks) });
      const url = new URL(req.url, 'http://fixture');
      if (req.method === 'GET') {
        res.statusCode = req.headers['x-meta-webhook-verify-token'] === VERIFY ? 200 : 401;
        res.setHeader('content-type', 'text/plain');res.end(url.searchParams.get('hub.challenge') || '');
      } else {
        res.statusCode = req.headers['x-hub-signature-256'] ? 200 : 401;res.end('{}');
      }
    });
  });
  owner = await listen(upstream);
  for (const name of ['IDENTITY', 'TENANT_SCHOOL', 'STUDENT', 'ATTENDANCE', 'FEE', 'CATALOG', 'WORKFLOW', 'FIREFIGHTING', 'REPORTING', 'BILLING', 'AUDIT', 'NOTIFICATION']) {
    process.env[`${name}_SERVICE_TOKEN`] = `fixture-${name.toLowerCase()}`;
    process.env[`${name}_UPSTREAM`] = owner;
  }
  process.env.GATEWAY_AUTH_MODE = 'enforce';process.env.GATEWAY_CLOUD_RUN_AUTH = 'never';
  process.env.GATEWAY_MAX_BODY_BYTES = '1024';process.env.OTEL_SDK_DISABLED = 'true';
  const server = require('./server');gateway = server.server;authPolicy = server.requiresUserAuth;tracing = require('./tracing');
  base = await listen(gateway);
});
test.after(async () => {
  for (const server of [gateway, upstream]) if (server) {server.closeAllConnections();await new Promise(resolve => server.close(resolve));}
});
test.beforeEach(() => {seen = [];});
function raw(path, { method = 'GET', headers = {}, body = null, chunked = false } = {}) {
  return new Promise((resolve, reject) => {
    const request = http.request(base + '/', { method, path, headers }, response => {
      const chunks = [];response.on('data', chunk => chunks.push(chunk));
      response.on('end', () => resolve({ status: response.statusCode, body: Buffer.concat(chunks).toString(), headers: response.headers }));
    });
    request.on('error', reject);
    if (chunked && body) {for (let i = 0; i < body.length; i += 16384) request.write(body.subarray(i, i + 16384));request.end();}
    else request.end(body);
  });
}

test('only canonical Meta GET and POST are public', () => {
  assert.equal(authPolicy(META, 'GET'), false);assert.equal(authPolicy(META, 'POST'), false);
  for (const method of ['HEAD', 'PUT', 'PATCH', 'DELETE']) assert.equal(authPolicy(META, method), true);
  for (const path of [META + '/extra', META + '/', '/notification-api/v1/provider-reports/meta/whatsapp', META.replace('whatsapp', '%77hatsapp')]) assert.equal(authPolicy(path, 'POST'), true);
});
test('verification needs no user login and its token is forwarded privately outside the upstream URL', async () => {
  const result = await raw(`${META}?hub.mode=subscribe&hub.verify_token=${VERIFY}&hub.challenge=123456`, { headers: { 'x-meta-webhook-verify-token': 'forged' } });
  assert.equal(result.status, 200);assert.equal(result.body, '123456');assert.equal(seen.length, 1);
  assert.equal(seen[0].headers['x-meta-webhook-verify-token'], VERIFY);assert.equal(seen[0].headers['x-notification-service-token'], 'fixture-notification');
  assert.equal(seen[0].url.includes('hub.verify_token'), false);assert.equal(seen[0].url.includes(VERIFY), false);
});
test('Meta raw UTF8 bytes and signature survive while forged caller headers do not', async () => {
  const body = Buffer.from('{"synthetic":"é"}\r\n');const signature = 'sha256=' + '1'.repeat(64);
  const result = await raw(META, { method: 'POST', body, headers: { 'content-type': 'application/json', 'x-hub-signature-256': signature,
    'x-notification-service-token': 'forged', 'x-authenticated-role': 'SUPERADMIN', 'x-authenticated-user-id': '1', 'x-ims-principal-carrier-token': 'forged' } });
  assert.equal(result.status, 200);assert.equal(seen.length, 1);assert.deepEqual(seen[0].body, body);
  assert.equal(seen[0].headers['x-hub-signature-256'], signature);assert.equal(seen[0].headers['x-notification-service-token'], 'fixture-notification');
  assert.equal(seen[0].headers['x-authenticated-role'], undefined);assert.equal(seen[0].headers['x-ims-principal-carrier-token'], undefined);
});
test('Meta batches above the ordinary body limit retain their two MiB bound', async () => {
  const body = Buffer.alloc(40000, ' ');
  assert.equal((await raw(META, { method: 'POST', body, headers: { 'content-length': String(body.length), 'x-hub-signature-256': 'sha256=' + '1'.repeat(64) } })).status, 200);
  assert.deepEqual(seen[0].body, body);
});
test('known oversized Meta bodies are rejected before an upstream request', async () => {
  const body = Buffer.alloc(2 * 1024 * 1024 + 1, ' ');
  assert.equal((await raw(META, { method: 'POST', body, headers: { 'content-length': String(body.length) } })).status, 413);assert.equal(seen.length, 0);
});
test('oversized chunked Meta bodies receive 413', async () => {
  const result = await raw(META, { method: 'POST', body: Buffer.alloc(2 * 1024 * 1024 + 1, ' '), chunked: true, headers: { 'x-hub-signature-256': 'sha256=' + '1'.repeat(64) } });
  assert.equal(result.status, 413);
  assert.equal(seen.length, 0);
});
test('missing provider proof is still rejected by the owner', async () => {assert.equal((await raw(META, { method: 'POST', body: Buffer.from('{}') })).status, 401);});
test('aliases, encoded variants and raw normalized paths cannot acquire public authority', async () => {
  for (const path of [META + '/extra', META + '/', META.replace('whatsapp', '%77hatsapp'), META.replace('meta/whatsapp', 'meta/child/../whatsapp'),
    META.replace('meta/whatsapp', 'meta/%2e/whatsapp'), '/notification-api/v1/provider-reports/meta/whatsapp']) {
    const response = await raw(path + '?hub.verify_token=' + VERIFY);assert.ok([401, 404].includes(response.status), `${path}: ${response.status}`);
  }
  assert.equal(seen.length, 0);
});
test('internal date commands remain inaccessible through canonical and diagnostic prefixes', async () => {
  for (const path of ['/api/v1/internal/notifications/order-date-alerts', '/notification-api/v1/internal/notifications/order-date-alerts', '/api/v1/notifications/../internal/notifications/order-date-alerts'])
    assert.ok([401, 404].includes((await raw(path, { method: 'POST', body: Buffer.from('{}') })).status));
  assert.equal(seen.length, 0);
});
test('application request logs never contain the verification query or token', async () => {
  const records = [];const original = console.log;console.log = line => records.push(String(line));
  try {await raw(`${META}?hub.mode=subscribe&hub.verify_token=${VERIFY}&hub.challenge=123456`);}
  finally {console.log = original;}
  assert.equal(records.some(line => line.includes(VERIFY) || line.includes('hub.verify_token')), false);assert.ok(records.some(line => line.includes('gateway.request')));
});
test('automatic HTTP spans exclude verification-token URLs while safe boundary spans remain', () => {
  assert.equal(tracing.hasMetaVerificationToken({ url: `${META}?hub.verify_token=${VERIFY}`, method: 'GET' }), true);
  assert.equal(tracing.hasMetaVerificationToken({ url: '/wrong-url?hub.verify_token=' + VERIFY, method: 'GET' }), true);
  assert.equal(tracing.hasMetaVerificationToken({ url: '/api/v1/students', method: 'GET' }), false);
});
