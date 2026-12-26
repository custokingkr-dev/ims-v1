'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { createAuthentication } = require('./authentication');
const { createQuotaControls } = require('./quota');
const { createProxyTransport } = require('./transport');
const { Readable } = require('node:stream');

const quotaConfig = { MAX_BEARER_TOKEN_BYTES: 128, RATE_LIMIT_RPS: 1, RATE_LIMIT_BURST: 1, RATE_LIMIT_MAX_KEYS: 2, TRUSTED_PROXY_HOPS: 0 };
const req = () => ({ headers: { authorization: 'Bearer fixture-token' }, socket: { remoteAddress: '127.0.0.1' }, method: 'GET', url: '/api/v1/students?schoolId=7' });

test('diagnostic aliases and forged role headers cannot escape the authenticated Superadmin ceiling', async () => {
  let calls = 0;
  const denied = [];
  const transport = createProxyTransport({ upstreams: { student: new URL('https://school.example') },
    tokenHeaders: {}, serviceTokens: {}, activeSpanContext: () => null,
    sendJson(_response, status) { denied.push(status); }, fetchFn: async () => { calls++; return new Response(null, { status: 204 }); } });
  await transport.proxy({ method: 'POST', url: '/student-api/v1/student-photo-imports',
    headers: { 'x-authenticated-role': 'OPERATOR_SUPERADMIN' } }, {},
    { service: 'student', rewrite: () => '/api/v1/student-photo-imports' },
    { pathname: '/student-api/v1/student-photo-imports', search: '' }, 'role-ceiling',
    { role: 'SUPERADMIN', permissions: ['platform:admin', 'student:photo-import'] });
  assert.deepEqual(denied, [403]);
  assert.equal(calls, 0);
});

test('quota instances own independent bounded state and associations do not authenticate', () => {
  const first = createQuotaControls(quotaConfig);
  const second = createQuotaControls(quotaConfig);
  assert.equal(first.checkRateLimit(req(), { now: 1 }).allowed, true);
  assert.equal(first.checkRateLimit(req(), { now: 1 }).allowed, false);
  assert.equal(second.checkRateLimit(req(), { now: 1 }).allowed, true);
  first.rememberVerifiedRatePrincipal(req(), { userId: 7 }, { now: 1 });
  assert.equal(first.preAuthRateLimitKey(req(), { now: 2 }), 'verified-user:7');
  assert.equal(second.preAuthRateLimitKey(req(), { now: 2 }), 'ip:127.0.0.1');
});

test('authentication factory always uses current identity and passes only bounded operation context', async () => {
  const requests = [];
  const auth = createAuthentication({ LOCAL_JWT_VERIFY: false, APP_JWT_SECRET: '',
    upstreams: { identity: new URL('https://identity.example') },
    tokenHeaders: { identity: 'X-Identity-Service-Token' }, serviceTokens: { identity: 'fixture-identity-token' },
    parseBearerToken: createQuotaControls(quotaConfig).parseBearerToken,
    addCloudRunAuthorization: async headers => { headers.authorization = 'Bearer fixture-oidc'; },
    fetchFn: async (target, init) => {
      requests.push({ target, init });
      return new Response(JSON.stringify({ active: requests.length === 1, principal: { userId: 7, permissions: [] } }));
    },
  });
  assert.deepEqual(await auth.authenticate(req(), 'first'), { userId: 7, permissions: [] });
  assert.equal(await auth.authenticate(req(), 'revoked'), null);
  assert.equal(requests.length, 2);
  assert.equal(requests[0].target.href, 'https://identity.example/api/v1/auth/introspect');
  assert.deepEqual(JSON.parse(requests[0].init.body), { token: 'fixture-token', method: 'GET', path: '/api/v1/students', schoolId: 7 });
  assert.equal(requests[0].init.headers.authorization, 'Bearer fixture-oidc');
});

test('transport factory rejects spoofed identity and shares its configured service credential only upstream', async () => {
  const seen = [];
  const transport = createProxyTransport({ upstreams: {}, tokenHeaders: { student: 'X-Student-Service-Token' },
    serviceTokens: { student: 'fixture-service-credential' }, CLOUD_RUN_AUTH: 'never', MAX_BODY_BYTES: 8,
    PROXY_TIMEOUT_MS: 1000, EXPORT_TIMEOUT_MS: 3000, AUTH_TIMEOUT_MS: 2000,
    activeSpanContext: () => null, formatTraceparent: () => '', sendJson: () => {},
    fetchFn: async (target, init) => { seen.push(init); return new Response(null, { status: 204, headers: { 'Permissions-Policy': 'camera=()', 'Cache-Control': 'public, max-age=31536000, immutable' } }); },
  });
  const request = req();
  request.headers['x-authenticated-role'] = 'SUPERADMIN';
  request.headers['x-student-service-token'] = 'forged';
  const responseHeaders = new Map([['permissions-policy', 'camera=(self)'], ['cache-control', 'private, no-store']]);
  const response = { writableFinished: true, setHeader(name, value) { responseHeaders.set(name.toLowerCase(), value); }, end() {} };
  await transport.proxyToUrl(request, response, new URL('https://student.example/api/v1/students'), 'trace-request', 'student', { userId: 7, role: 'ADMIN', branchId: 10 });
  assert.equal(seen[0].headers['x-authenticated-role'], 'ADMIN');
  assert.equal(seen[0].headers['x-authenticated-school-id'], '10');
  assert.equal(seen[0].headers['X-Student-Service-Token'], 'fixture-service-credential');
  assert.equal(seen[0].headers['x-student-service-token'], undefined);
  assert.equal(seen[0].headers['x-request-id'], 'trace-request');
  assert.equal(transport.proxyDeadline('/api/v1/students/export'), 3000);
  assert.equal(response.statusCode, 204);
  assert.equal(responseHeaders.get('permissions-policy'), 'camera=()');
  assert.equal(responseHeaders.get('cache-control'), 'public, max-age=31536000, immutable');
});

test('workbook preview has a bounded upload allowance above the default gateway body cap', async () => {
  const received = [];
  const transport = createProxyTransport({ upstreams: { schoolCore: new URL('https://school-core.example') },
    tokenHeaders: { schoolCore: 'X-Catalog-Service-Token' }, serviceTokens: { schoolCore: 'fixture-token' },
    CLOUD_RUN_AUTH: 'never', MAX_BODY_BYTES: 1024, PROXY_TIMEOUT_MS: 1000, EXPORT_TIMEOUT_MS: 3000, AUTH_TIMEOUT_MS: 2000,
    activeSpanContext: () => null, formatTraceparent: () => '', sendJson: () => {},
    fetchFn: async (_target, init) => {
      let bytes = 0;
      for await (const chunk of init.body) bytes += chunk.length;
      received.push(bytes);
      return new Response(null, { status: 204 });
    },
  });
  const call = (size) => {
    const request = Readable.from([Buffer.alloc(size)]);
    request.method = 'POST';
    request.url = '/api/v1/catalog/orders/CK-1/workbook-preview';
    request.headers = { 'content-type': 'multipart/form-data; boundary=fixture', 'content-length': String(size) };
    request.socket = { remoteAddress: '127.0.0.1' };
    const response = { writableFinished: true, setHeader() {}, end() {} };
    return transport.proxy(request, response, {
      service: 'schoolCore', rewrite: path => path,
    }, { pathname: request.url, search: '' }, 'workbook-upload', null);
  };

  await call(10 * 1024 * 1024 + 1024);
  assert.equal(received[0], 10 * 1024 * 1024 + 1024);
  await assert.rejects(call(11 * 1024 * 1024 + 1), transport.isPayloadTooLargeError);
});

test('student import upload admits a 10 MB file and its rows before and during proxying', async () => {
  const received = [];
  const transport = createProxyTransport({ upstreams: { student: new URL('https://student.example') },
    tokenHeaders: { student: 'X-Student-Service-Token' }, serviceTokens: { student: 'fixture-token' },
    CLOUD_RUN_AUTH: 'never', MAX_BODY_BYTES: 8 * 1024 * 1024, PROXY_TIMEOUT_MS: 1000, EXPORT_TIMEOUT_MS: 3000,
    AUTH_TIMEOUT_MS: 2000, activeSpanContext: () => null, formatTraceparent: () => '', sendJson: () => {},
    fetchFn: async (_target, init) => {
      let bytes = 0;
      for await (const chunk of init.body) bytes += chunk.length;
      received.push(bytes);
      return new Response(null, { status: 204 });
    },
  });
  const url = '/api/v1/students/import/upload-preview';
  const headers = (size) => ({ 'content-type': 'multipart/form-data; boundary=fixture', 'content-length': String(size) });
  assert.equal(transport.bodyTooLarge({ method: 'POST', url: `${url}?schoolId=7`, headers: headers(10 * 1024 * 1024 + 1024) }), false);
  assert.equal(transport.bodyTooLarge({ method: 'POST', url, headers: headers(11 * 1024 * 1024 + 1) }), true);
  // Only the multipart upload gets the allowance; the JSON preview keeps the default cap.
  assert.equal(transport.bodyTooLarge({ method: 'POST', url: '/api/v1/students/imports/preview', headers: {
    'content-type': 'application/json', 'content-length': String(9 * 1024 * 1024) } }), true);
  const call = (size) => {
    const request = Readable.from([Buffer.alloc(size)]);
    request.method = 'POST';
    request.url = url;
    request.headers = headers(size);
    request.socket = { remoteAddress: '127.0.0.1' };
    const response = { writableFinished: true, setHeader() {}, end() {} };
    return transport.proxy(request, response, { service: 'student', rewrite: path => path },
      { pathname: url, search: '' }, 'student-import', null);
  };
  await call(10 * 1024 * 1024 + 1024);
  assert.equal(received[0], 10 * 1024 * 1024 + 1024);
  await assert.rejects(call(11 * 1024 * 1024 + 1), transport.isPayloadTooLargeError);
});

test('award workbook preview admits the same bounded body before and during proxying', () => {
  const transport = createProxyTransport({ upstreams: {}, tokenHeaders: {}, serviceTokens: {}, CLOUD_RUN_AUTH: 'never',
    MAX_BODY_BYTES: 8 * 1024 * 1024, PROXY_TIMEOUT_MS: 1000, EXPORT_TIMEOUT_MS: 3000, AUTH_TIMEOUT_MS: 2000,
    activeSpanContext: () => null, formatTraceparent: () => '', sendJson: () => {} });
  for (const url of ['/api/v1/catalog/orders/workbook-preview?category=TROPHIES', '/api/v1/catalog/orders/CK-7/workbook-preview']) {
    const request = { method: 'POST', url, headers: { 'content-type': 'multipart/form-data; boundary=fixture',
      'content-length': String(10 * 1024 * 1024 + 1024) } };
    assert.equal(transport.bodyTooLarge(request), false, url);
    assert.equal(transport.bodyTooLarge({ ...request, headers: { ...request.headers, 'content-length': String(11 * 1024 * 1024 + 1) } }), true);
  }
  assert.equal(transport.bodyTooLarge({ method: 'POST', url: '/api/v1/catalog/orders', headers: {
    'content-type': 'application/json', 'content-length': String(9 * 1024 * 1024) } }), true);
});

test('design revisions and Sub Item uploads use the bounded design multipart allowance', async () => {
  const received = [];
  const transport = createProxyTransport({ upstreams: { schoolCore: new URL('https://school-core.example') },
    tokenHeaders: { schoolCore: 'X-Catalog-Service-Token' }, serviceTokens: { schoolCore: 'fixture-token' },
    CLOUD_RUN_AUTH: 'never', MAX_BODY_BYTES: 1024, PROXY_TIMEOUT_MS: 1000, EXPORT_TIMEOUT_MS: 3000, AUTH_TIMEOUT_MS: 2000,
    activeSpanContext: () => null, formatTraceparent: () => '', sendJson: () => {},
    fetchFn: async (_target, init) => { let bytes = 0; for await (const chunk of init.body) bytes += chunk.length; received.push(bytes); return new Response(null, { status: 204 }); },
  });
  const call = (path, size, type = 'multipart/form-data; boundary=fixture') => {
    const request = Readable.from([Buffer.alloc(size)]); request.method = 'POST'; request.url = path;
    request.headers = { 'content-type': type, 'content-length': String(size) }; request.socket = { remoteAddress: '127.0.0.1' };
    return transport.proxy(request, { writableFinished: true, setHeader() {}, end() {} }, { service: 'schoolCore', rewrite: path => path }, { pathname: path, search: '' }, 'design-upload', null);
  };
  for (const prefix of ['catalog', 'supply']) {
    await call(`/api/v1/${prefix}/orders/CK-1/design-revisions`, 2048);
    await call(`/api/v1/${prefix}/orders/CK-1/lines/11111111-1111-4111-8111-111111111111/design`, 2048);
  }
  assert.deepEqual(received, [2048, 2048, 2048, 2048]);
  await assert.rejects(call('/api/v1/catalog/orders/CK-1/design-revisions', 2048, 'application/json'), transport.isPayloadTooLargeError);
  await assert.rejects(call('/api/v1/catalog/orders/CK-1/design-revisions', 27 * 1024 * 1024 + 1), transport.isPayloadTooLargeError);
});

test('unified approval uses the gateway principal and the selected owner audience for each stage', async () => {
  const cases = [
    ['catalog', 'approve', 'CATALOG_APPROVE', 'catalog', '/api/v1/supply/orders/CK-22/superadmin-approve', null],
    ['catalog', 'reject', 'CATALOG_REJECT', 'catalog', '/api/v1/supply/orders/CK-22/superadmin-reject', { reason: 'Reviewed' }],
    ['firefighting', 'approve', 'BURSAR_APPROVE', 'firefighting', '/api/v1/ff/requests/CK-22/approve-bursar', { note: 'Reviewed' }],
    ['firefighting', 'approve', 'PRINCIPAL_APPROVE', 'firefighting', '/api/v1/ff/requests/CK-22/approve-principal', { note: 'Reviewed' }],
    ['firefighting', 'approve', 'CUSTOKING_APPROVE', 'firefighting', '/api/v1/ff/requests/CK-22/approve-custoking', null],
    ['firefighting', 'reject', 'FIREFIGHTING_REJECT', 'firefighting', '/api/v1/ff/requests/CK-22/reject', { reason: 'Reviewed', expectedStatus: 'AWAITING_PRINCIPAL' }],
  ];
  for (const [source, action, command, service, path, body] of cases) {
    const result = await approvalRequest({ source, action, command });
    assert.equal(result.calls.length, 2);
    const [resolver, owner] = result.calls;
    assert.equal(resolver.headers.get('x-authenticated-approval-dispatch'), 'v1');
    assert.equal(resolver.url.pathname.endsWith('/resolve-stage'), source === 'firefighting');
    assert.equal(owner.url.href, 'https://' + service + '.example' + path);
    assert.equal(owner.headers.get('x-ims-principal-carrier-token'), 'Bearer fixture-' + service + '.example');
    assert.equal(owner.headers.get('x-authenticated-role'), source === 'catalog' ? 'SUPERADMIN' : 'OPERATOR_SUPERADMIN');
    assert.equal(owner.headers.get('x-authenticated-user-id'), '7');
    assert.equal(owner.headers.get('x-authenticated-email'), 'operator@example.test');
    assert.equal(owner.headers.get('x-authenticated-school-id'), '19');
    assert.equal(owner.headers.get('x-reporting-service-token'), null);
    assert.equal(owner.headers.get('content-encoding'), null);
    assert.equal(owner.headers.get('x-authenticated-approval-dispatch'), null);
    assert.equal(owner.headers.get('x-' + service + '-service-token'), service);
    assert.deepEqual(owner.body, body);
    assert.deepEqual(result.body, { id: source + ':CK-22', sourceType: source.toUpperCase(), sourceId: 'CK-22',
      status: action === 'approve' ? 'APPROVED' : 'REJECTED' });
    assert.equal(result.status, 200);
  }
});

test('unified approval fails closed on untrusted decisions and preserves owner errors', async () => {
  for (const [options, expectedStatus, calls] of [
    [{ role: 'ADMIN' }, 403, 0],
    [{ command: 'CATALOG_REJECT' }, 502, 1],
    [{ command: 'PRINCIPAL_APPROVE' }, 502, 1],
    [{ ownerStatus: 404 }, 404, 2],
    [{ ownerStatus: 403 }, 409, 2],
    [{ ownerStatus: 500 }, 502, 2],
    [{ sourceId: '..' }, 400, 0],
    [{ sourceId: '%2F' }, 400, 0],
    [{ sourceId: '%zz' }, 400, 0],
  ]) {
    const result = await approvalRequest(options);
    assert.equal(result.status, expectedStatus);
    assert.equal(result.calls.length, calls);
  }
});

test('gateway passes through an older reporting service decision without a second write', async () => {
  const result = await approvalRequest({ legacyCompletion: true });
  assert.equal(result.status, 200);
  assert.equal(result.calls.length, 1);
  assert.deepEqual(result.body, { id: 'catalog:CK-22', sourceType: 'CATALOG', sourceId: 'CK-22', status: 'APPROVED' });
});

test('stage-bound procurement calls do not fall back to the old resolver', async () => {
  const result = await approvalRequest({ source: 'firefighting', command: 'BURSAR_APPROVE', oldReporting: true });
  assert.equal(result.status, 404);
  assert.equal(result.calls.length, 1);
  assert.ok(result.calls[0].url.pathname.endsWith('/resolve-stage'));
});

test('the restricted Superadmin cannot dispatch procurement even with a valid stage', async () => {
  const result = await approvalRequest({ source: 'firefighting', role: 'SUPERADMIN', command: 'BURSAR_APPROVE' });
  assert.equal(result.status, 403);
  assert.equal(result.calls.length, 0);
});

async function approvalRequest({ source = 'catalog', action = 'approve', command = 'CATALOG_APPROVE',
  role = source === 'firefighting' ? 'OPERATOR_SUPERADMIN' : 'SUPERADMIN', ownerStatus = 200, sourceId = 'CK-22', legacyCompletion = false, oldReporting = false } = {}) {
  const calls = [];
  const upstreams = {}, tokenHeaders = {}, serviceTokens = {};
  for (const peer of ['reporting', 'catalog', 'firefighting']) {
    upstreams[peer] = new URL('https://' + peer + '.example');
    tokenHeaders[peer] = 'x-' + peer + '-service-token';
    serviceTokens[peer] = peer;
  }
  const transport = createProxyTransport({ upstreams, tokenHeaders, serviceTokens, CLOUD_RUN_AUTH: 'always',
    PROXY_TIMEOUT_MS: 2000, MAX_BODY_BYTES: 1024, activeSpanContext: () => null,
    sendJson(response, status, body) { response.statusCode = status; response.end(JSON.stringify(body)); },
    async fetchFn(target, init) {
      const url = new URL(target);
      if (url.hostname === 'metadata.google.internal') {
        return new Response('fixture-' + new URL(url.searchParams.get('audience')).hostname);
      }
      const headers = new Headers(init.headers);
      if (url.hostname === 'reporting.example') {
        calls.push({ url, headers });
        if (oldReporting && url.pathname.endsWith('/resolve-stage')) {
          return Response.json({ message: 'Not found' }, { status: 404 });
        }
        if (legacyCompletion) {
          return Response.json({ id: 'catalog:CK-22', sourceType: 'CATALOG', sourceId: 'CK-22', status: 'APPROVED' });
        }
        return Response.json({ command, note: 'Reviewed', expectedStatus: 'AWAITING_PRINCIPAL' }, { status: 202 });
      }
      calls.push({ url, headers, body: init.body ? JSON.parse(init.body) : null });
      return Response.json({}, { status: ownerStatus });
    } });
  const request = Readable.from([Buffer.from('{"decisionNote":"Reviewed"}')]);
  request.method = 'POST';
  request.url = '/api/v1/approvals/' + source + '%3A' + sourceId + '/' + action;
  request.headers = { 'content-type': 'application/json', 'content-encoding': 'gzip', 'x-authenticated-role': 'STAFF',
    'x-ims-principal-carrier-token': 'discard', 'x-authenticated-approval-dispatch': 'discard' };
  request.socket = { remoteAddress: '127.0.0.1' };
  const chunks = [];
  const response = { writableFinished: true, setHeader() {}, write(chunk) { chunks.push(Buffer.from(chunk)); return true; },
    end(chunk) { if (chunk) chunks.push(Buffer.from(chunk)); } };
  await transport.proxy(request, response, { service: 'reporting', rewrite: path => path },
    { pathname: request.url, search: '' }, 'approval-test',
    { userId: 7, email: 'operator@example.test', role, branchId: 19 });
  return { calls, status: response.statusCode, body: JSON.parse(Buffer.concat(chunks).toString()) };
}
