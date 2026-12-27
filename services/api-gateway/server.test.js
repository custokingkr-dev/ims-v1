'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const http = require('node:http');
const { Readable } = require('node:stream');
const { EventEmitter } = require('node:events');
const { context, trace } = require('@opentelemetry/api');

for (const name of [
  'IDENTITY_SERVICE_TOKEN',
  'TENANT_SCHOOL_SERVICE_TOKEN',
  'STUDENT_SERVICE_TOKEN',
  'ATTENDANCE_SERVICE_TOKEN',
  'FEE_SERVICE_TOKEN',
  'CATALOG_SERVICE_TOKEN',
  'WORKFLOW_SERVICE_TOKEN',
  'FIREFIGHTING_SERVICE_TOKEN',
  'REPORTING_SERVICE_TOKEN',
  'BILLING_SERVICE_TOKEN',
  'AUDIT_SERVICE_TOKEN',
  'NOTIFICATION_SERVICE_TOKEN',
]) {
  process.env[name] = `${name.toLowerCase()}-test`;
}
process.env.GATEWAY_AUTH_MODE = 'enforce';
process.env.GATEWAY_CLOUD_RUN_AUTH = 'never';
process.env.GATEWAY_CORS_ALLOWED_ORIGINS = 'https://app.custoking.com';
process.env.GATEWAY_MAX_BODY_BYTES = '1024';
process.env.OTEL_SDK_DISABLED = 'true';
process.env.GCP_PROJECT = 'custoking-test';

const {
  server,
  routes,
  requiresUserAuth,
  isInternalUpstreamPath,
  isCookieAuthPath,
  outboundHeaders,
  isRequestHopHeader,
  isResponseHopHeader,
  isClientSpoofableHeader,
  stringOrEmpty,
  setSecurityHeaders,
  isOriginAllowed,
  applyCors,
  clientIp,
  parseBearerToken,
  buildUpstreamTarget,
  rateLimitKey,
  checkRateLimit,
  bodyTooLarge,
  boundedRequestBody,
  isPayloadTooLargeError,
  currentTraceFields,
  cloudLoggingTraceFields,
  parseTraceparentHeader,
  verifyJwtLocally,
  principalFromClaims,
  authenticate,
  introspect,
  proxyToUrl,
  proxyLifecycle,
  cookieAuthRequestAllowed,
  isRetiredUpstreamPath,
} = require('./server');
const {
  configuredResourceAttributes,
  flushTracing,
  tracesEndpoint,
} = require('./tracing');
const { inventory } = require('./api-contract');

test.after(() => {
  if (server.listening) {
    server.close();
  }
});

test('gateway health endpoint returns service status without upstream access', async () => {
  const baseUrl = await listen();

  const response = await fetch(`${baseUrl}/gateway-health`);
  const payload = await response.json();

  assert.equal(response.status, 200);
  assert.deepEqual(payload, { status: 'UP', service: 'custoking-api-gateway' });
});

test('gateway tracing preserves service, environment, version, and project resource attributes', () => {
  process.env.OTEL_SERVICE_NAME = 'api-gateway';
  const attributes = configuredResourceAttributes(
    'gcp.project_id=custoking,deployment.environment.name=dev,service.version=abc123',
  );

  assert.deepEqual(attributes, {
    'gcp.project_id': 'custoking',
    'deployment.environment.name': 'dev',
    'service.version': 'abc123',
    'service.name': 'api-gateway',
  });
  process.env.OTEL_EXPORTER_OTLP_TRACES_ENDPOINT = 'https://telemetry.googleapis.com/v1/traces';
  assert.equal(tracesEndpoint(), 'https://telemetry.googleapis.com/v1/traces');
});

test('gateway trace flush is a safe no-op when tracing is disabled', async () => {
  await assert.doesNotReject(flushTracing());
});

test('protected API route returns unauthorized before proxying without bearer token', async () => {
  const baseUrl = await listen();

  const response = await fetch(`${baseUrl}/api/v1/students`);
  const payload = await response.json();

  assert.equal(response.status, 401);
  assert.deepEqual(payload, { message: 'Unauthorized' });
});

test('unknown API route returns gateway route-not-configured response', async () => {
  const baseUrl = await listen();

  const response = await fetch(`${baseUrl}/api/v1/unknown-resource`);
  const payload = await response.json();

  assert.equal(response.status, 404);
  assert.deepEqual(payload, { message: 'No service route is configured for this API path' });
});

test('route table sends class-section student path to student service', () => {
  const matched = routes.find((candidate) => candidate.matches('/api/v1/classes/class-9/sections/a/students'));

  assert.equal(matched.service, 'student');
  assert.equal(matched.rewrite('/api/v1/classes/class-9/sections/a/students'), '/api/v1/classes/class-9/sections/a/students');
});

test('route table sends fee-structure subpaths to fee service without overmatching siblings', () => {
  const matched = routes.find((candidate) => candidate.matches('/api/v1/fee-structure/item'));
  const sibling = routes.find((candidate) => candidate.matches('/api/v1/fee-structurex/item'));

  assert.equal(matched.service, 'fee');
  assert.equal(matched.rewrite('/api/v1/fee-structure/item'), '/api/v1/fee-structure/item');
  assert.equal(sibling, undefined);
});

test('diagnostic route rewrites service-prefixed path to internal api path', () => {
  const matched = routes.find((candidate) => candidate.matches('/reporting-api/v1/dashboard'));

  assert.equal(matched.service, 'reporting');
  assert.equal(matched.rewrite('/reporting-api/v1/dashboard'), '/api/v1/dashboard');
});

test('internal upstream paths are never reachable through the gateway, canonical or aliased', () => {
  assert.equal(isInternalUpstreamPath('/api/v1/internal/async/drain'), true);
  assert.equal(isInternalUpstreamPath('/api/v1/internal/notifications/deliveries'), true);
  assert.equal(isInternalUpstreamPath('/api/v1/internal/outbox/relay'), true);
  assert.equal(isInternalUpstreamPath('/api/v1/pubsub/reporting-events'), true);
  assert.equal(isInternalUpstreamPath('/api/v1/pubsub/notifications'), true);
  assert.equal(isInternalUpstreamPath('/api/v1/internal'), true);
  assert.equal(isInternalUpstreamPath('/api/v1/pubsub'), true);
  assert.equal(isInternalUpstreamPath('/api/v1/internals'), false);
  assert.equal(isInternalUpstreamPath('/api/v1/dashboard'), false);
  assert.equal(isInternalUpstreamPath('/api/v1/notifications/logs'), false);
  // The transport decodes each segment before forwarding, so encoded forms are the same upstream path.
  assert.equal(isInternalUpstreamPath('/api/v1/%69nternal/outbox/relay'), true);
  assert.equal(isInternalUpstreamPath('/api/v1/%70ubsub/notifications'), true);
  assert.equal(isInternalUpstreamPath('/api/v1/%49nternal/outbox/relay'), false);
  assert.equal(isInternalUpstreamPath('/api/v1/%zz/outbox'), false);
});

test('diagnostic alias to an internal upstream path is refused before authentication', async () => {
  const baseUrl = await listen();

  for (const path of [
    '/reporting-api/v1/pubsub/reporting-events',
    '/reporting-api/v1/internal/async/drain',
    '/notification-api/v1/internal/notifications/deliveries',
    '/billing-api/v1/internal/outbox/relay',
    '/billing-api/v1/%69nternal/outbox/relay',
    '/reporting-api/v1/%70ubsub/reporting-events',
  ]) {
    const response = await fetch(`${baseUrl}${path}`, { method: 'POST', body: '{}' });
    const payload = await response.json();
    assert.equal(response.status, 404, path);
    assert.deepEqual(payload, { message: 'No service route is configured for this API path' }, path);
  }
});

test('the caller-less notification log ingest route no longer exists on any service', () => {
  // POST /api/v1/notifications/logs accepted a body schoolId with no tenant check and an RLS bypass.
  // The inventory is regenerated from the controllers, so this fails if the route is reintroduced.
  const inventory = require('./api-route-inventory.json');
  const endpoints = JSON.stringify(inventory);
  assert.equal(endpoints.includes('/api/v1/notifications/logs'), false);
});

test('auth classifier treats login refresh and logout as public auth routes', () => {
  assert.equal(requiresUserAuth('/api/v1/auth/login'), false);
  assert.equal(requiresUserAuth('/api/v1/auth/refresh'), false);
  assert.equal(requiresUserAuth('/api/v1/auth/logout'), false);
  assert.equal(requiresUserAuth('/api/v1/auth/introspect'), true);
  assert.equal(requiresUserAuth('/reporting-api/v1/dashboard'), true);
  assert.equal(requiresUserAuth('/assets/index.js'), false);
});

test('every compatibility controller mapping remains reachable through the owning gateway route', () => {
  const owningGatewayService = {
    BillingPublicCompatibilityController: 'billing',
    IdentityPublicCompatibilityController: 'identity',
    FirefightingPublicCompatibilityController: 'firefighting',
    AuditPublicCompatibilityController: 'audit',
    ReportingApprovalsCompatibilityController: 'reporting',
    ReportingPublicCompatibilityController: 'reporting',
    CatalogPublicCompatibilityController: 'catalog',
    FeePublicCompatibilityController: 'fee',
    StudentWorkspaceCompatibilityController: 'student',
    TenantSchoolPublicCompatibilityController: 'tenant',
  };

  for (const endpoint of inventory.endpoints.filter((candidate) => candidate.classification === 'compatibility')) {
    const samplePath = endpoint.path.replace(/\{[^}]+\}/g, 'sample');
    const matched = routes.find((candidate) => candidate.matches(samplePath, endpoint.method));
    assert.ok(matched, `${endpoint.method} ${endpoint.path} is not exposed by the gateway`);
    assert.equal(matched.service, owningGatewayService[endpoint.controller],
      `${endpoint.method} ${endpoint.path} routes to ${matched.service}`);
  }
});

test('cookie-auth classifier is limited to refresh and logout routes', () => {
  assert.equal(isCookieAuthPath('/api/v1/auth/refresh'), true);
  assert.equal(isCookieAuthPath('/api/v1/auth/logout/session'), true);
  assert.equal(isCookieAuthPath('/api/v1/auth/login'), false);
  assert.equal(isCookieAuthPath('/api/v1/auth/refresh-token'), false);
});

test('outbound headers strip hop-by-hop request headers and add forwarding metadata', () => {
  const headers = outboundHeaders({
    headers: {
      host: 'gateway.local',
      connection: 'keep-alive',
      authorization: 'Bearer user-token',
      'x-forwarded-for': '10.0.0.1',
      'x-forwarded-proto': 'http',
    },
    socket: {
      remoteAddress: '10.0.0.2',
    },
  }, 'request-1');

  assert.equal(headers.host, undefined);
  assert.equal(headers.connection, undefined);
  assert.equal(headers.authorization, 'Bearer user-token');
  assert.equal(headers['x-request-id'], 'request-1');
  assert.equal(headers['x-forwarded-for'], '10.0.0.1, 10.0.0.2');
  assert.equal(headers['x-forwarded-proto'], 'http');
});

test('outbound headers replace inbound traceparent with the active gateway span context', () => {
  const spanContext = {
    traceId: '0af7651916cd43dd8448eb211c80319c',
    spanId: 'b7ad6b7169203331',
    traceFlags: 1,
  };
  const span = trace.wrapSpanContext(spanContext);

  const activeContext = trace.setSpan(context.active(), span);
  const headers = outboundHeaders({
    headers: {
      traceparent: '00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01',
    },
    socket: { remoteAddress: '10.0.0.2' },
  }, 'request-1', activeContext);

  assert.equal(headers.traceparent, '00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01');
});

test('trace helpers expose Cloud Logging trace correlation fields', () => {
  const spanContext = {
    traceId: '4bf92f3577b34da6a3ce929d0e0e4736',
    spanId: '00f067aa0ba902b7',
    traceFlags: 1,
  };
  const span = trace.wrapSpanContext(spanContext);

  const activeContext = trace.setSpan(context.active(), span);
  const fields = currentTraceFields({ headers: {} }, activeContext);
  assert.deepEqual(fields, spanContext);
  assert.deepEqual(cloudLoggingTraceFields(fields), {
    traceId: '4bf92f3577b34da6a3ce929d0e0e4736',
    spanId: '00f067aa0ba902b7',
    'logging.googleapis.com/trace': 'projects/custoking-test/traces/4bf92f3577b34da6a3ce929d0e0e4736',
    'logging.googleapis.com/spanId': '00f067aa0ba902b7',
  });
});

test('trace helpers fall back to a valid incoming traceparent header', () => {
  assert.deepEqual(parseTraceparentHeader('00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01'), {
    traceId: '4bf92f3577b34da6a3ce929d0e0e4736',
    spanId: '00f067aa0ba902b7',
    traceFlags: 1,
  });
  assert.equal(parseTraceparentHeader('00-00000000000000000000000000000000-00f067aa0ba902b7-01'), null);
});

test('hop header helpers classify request and response headers', () => {
  assert.equal(isRequestHopHeader('Connection'), true);
  assert.equal(isRequestHopHeader('X-Request-Id'), false);
  assert.equal(isResponseHopHeader('content-length'), true);
  assert.equal(isResponseHopHeader('content-type'), false);
});

test('stringOrEmpty normalizes nullable principal fields', () => {
  assert.equal(stringOrEmpty(null), '');
  assert.equal(stringOrEmpty(undefined), '');
  assert.equal(stringOrEmpty(4), '4');
});

test('school admin reads route to tenant and provisioning writes route to identity', () => {
  const resolve = (p, method = 'GET') => routes.find((r) => r.matches(p, method))?.service;
  assert.equal(resolve('/api/v1/schools/12/admin', 'GET'), 'tenant');
  assert.equal(resolve('/api/v1/schools/12/admin', 'POST'), 'identity');
  assert.equal(resolve('/api/v1/schools/12/operations-user', 'POST'), 'identity');
  assert.equal(resolve('/api/v1/schools/12/modules'), 'tenant'); // unchanged
  assert.equal(resolve('/api/v1/schools'), 'tenant');            // unchanged
});

test('student-review-items routes to student', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/student-review-items/RV-9'), 'student');
});

test('timetable routes to tenant for both the bare grid path and subpaths', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/timetable'), 'tenant');                 // grid fetch: GET /timetable?sectionId=..
  assert.equal(resolve('/api/v1/timetable/bell-schedules'), 'tenant');  // subpath
  assert.equal(resolve('/api/v1/timetable/entry'), 'tenant');           // subpath
});

test('zone admin routes to identity, zone reads stay tenant', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/zones/12/admin'), 'identity');
  assert.equal(resolve('/api/v1/zones/12/admins'), 'tenant');  // plural list must NOT be captured
  assert.equal(resolve('/api/v1/zones'), 'tenant');
});

test('user directory routes to identity for both exact and sub-paths', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/users'), 'identity');             // exact collection path (UsersPage list)
  assert.equal(resolve('/api/v1/users/7'), 'identity');           // detail
  assert.equal(resolve('/api/v1/users/7/disable'), 'identity');   // command sub-path
  assert.equal(resolve('/api/v1/users/provisioning/schools/1/users/ADMIN'), 'identity');
});

test('workspace firefighting routes to firefighting, not reporting', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/workspace/firefighting'), 'firefighting');
  assert.equal(resolve('/api/v1/workspace/students'), 'student');
  assert.equal(resolve('/api/v1/workspace'), 'reporting');
});

test('workspace staff routes to tenant, not reporting', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/workspace/staff'), 'tenant');
  assert.equal(resolve('/api/v1/workspace'), 'reporting');
});

test('timetable API routes to tenant, workspace reads stay reporting', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/timetable/entry'), 'tenant');
  assert.equal(resolve('/api/v1/workspace'), 'reporting');
});

test('vendor-dues mark-paid routes to owning services, dashboard reads stay reporting', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/dashboard/vendor-dues/catalog-orders/12/mark-paid'), 'catalog');
  assert.equal(resolve('/api/v1/dashboard/vendor-dues/firefighting/FF-3/mark-paid'), 'firefighting');
  assert.equal(resolve('/api/v1/dashboard/vendor-dues'), 'reporting');
});

test('fee-defaulter reminders route to fee, defaulter reads stay reporting', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/dashboard/finance/fee-defaulters/reminders'), 'fee');
  assert.equal(resolve('/api/v1/dashboard/finance/fee-defaulters'), 'reporting');
});

test('school-facing billing compatibility routes to billing without stealing fee payments', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/customers'), 'billing');
  assert.equal(resolve('/api/v1/invoices/12/pdf'), 'billing');
  assert.equal(resolve('/api/v1/billing-payments'), 'billing');
  assert.equal(resolve('/api/v1/payments'), 'fee');
});

test('legacy approvals inbox routes to reporting', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/approvals'), 'reporting');
  assert.equal(resolve('/api/v1/approvals/catalog:CK-1001/approve'), 'reporting');
});

test('security headers are present on responses', async () => {
  const baseUrl = await listen();
  for (const [path, status] of [['/gateway-health', 200], ['/api/v1/students', 401], ['/api/v1/internal/users', 404]]) {
    const response = await fetch(`${baseUrl}${path}`);
    await response.text();
    assert.equal(response.status, status);
    assert.equal(response.headers.get('cache-control'), 'private, no-store');
    assert.match(response.headers.get('strict-transport-security') || '', /max-age=\d+/);
    assert.equal(response.headers.get('x-content-type-options'), 'nosniff');
    assert.equal(response.headers.get('x-frame-options'), 'DENY');
    assert.equal(response.headers.get('referrer-policy'), 'strict-origin-when-cross-origin');
    assert.equal(response.headers.get('permissions-policy'), 'geolocation=(), microphone=(), camera=(self)');
    assert.match(response.headers.get('content-security-policy') || '', /frame-ancestors 'none'/);
  }
});

test('preflight from an allow-listed origin is approved with credentials', async () => {
  const baseUrl = await listen();

  const response = await fetch(`${baseUrl}/api/v1/students`, {
    method: 'OPTIONS',
    headers: {
      origin: 'https://app.custoking.com',
      'access-control-request-method': 'DELETE',
      'access-control-request-headers': 'x-student-delete-confirmation',
    },
  });
  await response.text();

  assert.equal(response.status, 204);
  assert.equal(response.headers.get('access-control-allow-origin'), 'https://app.custoking.com');
  assert.equal(response.headers.get('access-control-allow-credentials'), 'true');
  assert.match(response.headers.get('access-control-allow-headers') || '', /X-Student-Delete-Confirmation/i);
  assert.notEqual(response.headers.get('access-control-allow-origin'), '*');
});

test('preflight from a disallowed origin is blocked', async () => {
  const baseUrl = await listen();

  const response = await fetch(`${baseUrl}/api/v1/students`, {
    method: 'OPTIONS',
    headers: {
      origin: 'https://evil.example.com',
      'access-control-request-method': 'GET',
    },
  });
  const payload = await response.json();

  assert.equal(response.status, 403);
  assert.equal(response.headers.get('access-control-allow-origin'), null);
  assert.deepEqual(payload, { message: 'Origin not allowed' });
});

test('ordinary refresh and logout requests from a disallowed origin are blocked', async () => {
  const baseUrl = await listen();

  for (const path of ['/api/v1/auth/refresh', '/api/v1/auth/logout']) {
    const response = await fetch(`${baseUrl}${path}`, {
      method: 'POST',
      headers: {
        origin: 'https://evil.example.com',
        'content-type': 'application/json',
      },
      body: '{}',
    });
    assert.equal(response.status, 403);
    assert.equal(response.headers.get('access-control-allow-origin'), null);
    assert.deepEqual(await response.json(), { message: 'Origin not allowed' });
  }
});

test('oversized request body is rejected with 413 before reaching an upstream', async () => {
  const baseUrl = await listen();

  const response = await fetch(`${baseUrl}/api/v1/students`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: 'x'.repeat(2048), // exceeds GATEWAY_MAX_BODY_BYTES=1024
  });
  const payload = await response.json();

  assert.equal(response.status, 413);
  assert.deepEqual(payload, { message: 'Payload too large' });
});

test('cors helpers classify origins against the allowlist', () => {
  assert.equal(isOriginAllowed('https://app.custoking.com'), true);
  assert.equal(isOriginAllowed('https://evil.example.com'), false);
  assert.equal(isOriginAllowed(undefined), false);

  const setHeaders = {};
  const fakeRes = { setHeader: (k, v) => { setHeaders[k] = v; } };
  assert.equal(applyCors({ headers: {} }, fakeRes), 'none');
  assert.equal(applyCors({ headers: { origin: 'https://evil.example.com' } }, fakeRes), 'blocked');
  assert.equal(applyCors({ headers: { origin: 'https://app.custoking.com' } }, fakeRes), 'allowed');
  assert.equal(setHeaders['Access-Control-Allow-Origin'], 'https://app.custoking.com');
});

test('bodyTooLarge honours the configured content-length limit', () => {
  assert.equal(bodyTooLarge({ headers: { 'content-length': '512' } }), false);
  assert.equal(bodyTooLarge({ headers: { 'content-length': '4096' } }), true);
  assert.equal(bodyTooLarge({ headers: {} }), false);
});

test('bounded request body counts actual stream bytes without relying on content-length', async () => {
  const body = Readable.from([Buffer.alloc(600), Buffer.alloc(500)]);
  const received = [];

  await assert.rejects(async () => {
    for await (const chunk of boundedRequestBody(body, 1024)) received.push(chunk);
  }, (error) => isPayloadTooLargeError(error));
  assert.equal(Buffer.concat(received).length, 600);
});

test('bounded request body can be disabled explicitly', async () => {
  const received = [];
  for await (const chunk of boundedRequestBody(Readable.from([Buffer.alloc(2048)]), 0)) {
    received.push(chunk);
  }
  assert.equal(Buffer.concat(received).length, 2048);
});

test('proxy rejects a chunked upload when actual bytes exceed the configured limit', async () => {
  let upstreamBytes = 0;
  const upstream = http.createServer(async (req, res) => {
    try {
      for await (const chunk of req) upstreamBytes += chunk.length;
      res.end('ok');
    } catch {
      // The gateway deliberately aborts the incomplete upstream upload.
    }
  });
  await new Promise((resolve) => upstream.listen(0, '127.0.0.1', resolve));

  try {
    const req = Readable.from([Buffer.alloc(600), Buffer.alloc(500)]);
    req.method = 'POST';
    req.headers = { 'transfer-encoding': 'chunked' };
    req.socket = { remoteAddress: '127.0.0.1' };
    const res = { setHeader() {}, write() {}, end() {} };
    const address = upstream.address();

    await assert.rejects(
      proxyToUrl(
        req,
        res,
        new URL(`http://127.0.0.1:${address.port}/upload`),
        'chunked-request',
        null,
        null,
        { maxBodyBytes: 1024 },
      ),
      (error) => isPayloadTooLargeError(error),
    );
    assert.ok(upstreamBytes <= 1024);
  } finally {
    await new Promise((resolve) => upstream.close(resolve));
  }
});

test('bearer parsing is strict and deterministic for untrusted authorization headers', () => {
  assert.equal(parseBearerToken('Bearer abc.def-_~+/='), 'abc.def-_~+/=');
  assert.equal(parseBearerToken('bearer token'), 'token');
  assert.equal(parseBearerToken('Bearer'), null);
  assert.equal(parseBearerToken('Bearer  token'), 'token');
  assert.equal(parseBearerToken('Bearer\ttoken'), null);
  assert.equal(parseBearerToken(`Bearer ${' '.repeat(100_000)}`), null);
  assert.equal(parseBearerToken(`Bearer ${'a'.repeat(8193)}`), null);
  assert.equal(parseBearerToken(undefined), null);
});

test('proxy preserves the permanent-delete confirmation header and authenticated school context', async () => {
  let received = null;
  const upstream = http.createServer(async (req, res) => {
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    received = {
      method: req.method,
      path: req.url,
      confirmation: req.headers['x-student-delete-confirmation'],
      serviceToken: req.headers['x-student-service-token'],
      schoolId: req.headers['x-authenticated-school-id'],
      permissions: req.headers['x-authenticated-permissions'],
      body: Buffer.concat(chunks).toString('utf8'),
    };
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end('{"deleted":true}');
  });
  await new Promise((resolve) => upstream.listen(0, '127.0.0.1', resolve));

  try {
    const req = Readable.from([]);
    req.method = 'DELETE';
    req.headers = {
      'x-student-delete-confirmation': 'ADM-42',
    };
    req.socket = { remoteAddress: '127.0.0.1' };

    const responseChunks = [];
    const responseHeaders = {};
    const res = {
      statusCode: 0,
      setHeader(name, value) { responseHeaders[name.toLowerCase()] = value; },
      write(chunk) { responseChunks.push(Buffer.from(chunk)); },
      end() {},
    };
    const address = upstream.address();
    const target = new URL(`http://127.0.0.1:${address.port}/api/v1/students/42`);

    await proxyToUrl(req, res, target, 'delete-request', 'student', {
      userId: 7,
      email: 'admin@example.test',
      role: 'ADMIN',
      branchId: 10,
      zoneId: null,
      permissions: ['student:delete'],
      operatorSchools: [],
    });

    assert.equal(res.statusCode, 200);
    assert.equal(responseHeaders['content-type'], 'application/json');
    assert.deepEqual(JSON.parse(Buffer.concat(responseChunks).toString('utf8')), { deleted: true });
    assert.deepEqual(received, {
      method: 'DELETE',
      path: '/api/v1/students/42',
      confirmation: 'ADM-42',
      serviceToken: 'student_service_token-test',
      schoolId: '10',
      permissions: 'student:delete',
      body: '',
    });
  } finally {
    await new Promise((resolve) => upstream.close(resolve));
  }
});

test('proxy forwards the operator school and scope headers and ignores any the client sends', async () => {
  let received = null;
  const upstream = http.createServer((req, res) => {
    received = { schools: req.headers['x-authenticated-operator-schools'], scopes: req.headers['x-authenticated-operator-scopes'] };
    res.writeHead(200, { 'content-type': 'application/json' });
    res.end('{}');
  });
  await new Promise((resolve) => upstream.listen(0, '127.0.0.1', resolve));
  try {
    const req = Readable.from([]);
    req.method = 'GET';
    req.headers = { 'x-authenticated-operator-scopes': '1:FORGED', 'x-authenticated-operator-schools': '1' };
    req.socket = { remoteAddress: '127.0.0.1' };
    const res = { statusCode: 0, setHeader() {}, write() {}, end() {} };
    const target = new URL(`http://127.0.0.1:${upstream.address().port}/api/v1/workflows/notebook-orders/ORD-1`);
    await proxyToUrl(req, res, target, 'scope-request', 'workflow', {
      userId: 9, email: 'op@example.test', role: 'OPERATIONS', branchId: null, zoneId: null,
      permissions: ['workflow:read'], operatorSchools: [2], operatorScopes: ['4:NOTEBOOKS', '4:TIES'],
    });
    assert.deepEqual(received, { schools: '2', scopes: '4:NOTEBOOKS,4:TIES' });

    await proxyToUrl(req, res, target, 'scope-request-2', 'workflow', {
      userId: 9, email: 'op@example.test', role: 'OPERATIONS', branchId: null, zoneId: null, permissions: [], operatorSchools: [],
    });
    assert.deepEqual(received, { schools: '', scopes: '' });
  } finally {
    await new Promise((resolve) => upstream.close(resolve));
  }
});

test('proxy targets retain the configured upstream origin and canonicalize untrusted path/query data', () => {
  const upstream = new URL('https://school-core.example.test');
  const target = buildUpstreamTarget(
    upstream,
    '/api/v1/approvals/catalog:CK%201',
    '?schoolId=7&next=https%3A%2F%2Fevil.example%2Finternal',
  );

  assert.equal(target.origin, upstream.origin);
  assert.equal(target.pathname, '/api/v1/approvals/catalog%3ACK%201');
  assert.equal(target.searchParams.get('schoolId'), '7');
  assert.equal(target.searchParams.get('next'), 'https://evil.example/internal');

  const networkPath = buildUpstreamTarget(upstream, '//metadata.google.internal/computeMetadata/v1');
  assert.equal(networkPath.origin, upstream.origin);
  assert.equal(networkPath.pathname, '//metadata.google.internal/computeMetadata/v1');
});

test('proxy targets reject encoded traversal and path-separator segments', () => {
  const upstream = new URL('https://school-core.example.test');

  assert.throws(() => buildUpstreamTarget(upstream, '/api/%2e%2e/admin'), /forbidden segment/);
  assert.throws(() => buildUpstreamTarget(upstream, '/api/%2Fadmin'), /forbidden segment/);
  assert.throws(() => buildUpstreamTarget(upstream, '/api/%ZZ'), /invalid percent encoding/);
  assert.throws(() => buildUpstreamTarget(upstream, 'api/v1/students'), /must be absolute/);
});

test('token diagnostics are hashed; untrusted forwarded IPs do not identify clients', () => {
  const tokenKey = rateLimitKey({ headers: { authorization: 'Bearer abc.def' }, socket: {} });
  assert.match(tokenKey, /^tok-sha256:[A-Za-z0-9_-]{43}$/);
  assert.equal(tokenKey.includes('abc.def'), false);
  assert.equal(rateLimitKey({ headers: { authorization: 'Bearer  abc.def', 'x-forwarded-for': '10.0.0.6' }, socket: {} }), tokenKey);
  assert.equal(rateLimitKey({ headers: { 'x-forwarded-for': '10.0.0.5, 10.0.0.1' }, socket: {} }), 'ip:unknown');
  assert.equal(rateLimitKey({ headers: { authorization: `Bearer ${'a'.repeat(8193)}`, 'x-forwarded-for': '10.0.0.8' }, socket: {} }), 'ip:unknown');
  assert.equal(clientIp({ headers: {}, socket: { remoteAddress: '10.0.0.9' } }), '10.0.0.9');
});

test('token-bucket limiter allows up to burst, then denies, then refills', () => {
  const req = { headers: { authorization: 'Bearer rl-token' }, socket: {} };
  const buckets = new Map();
  const base = 1_000_000;

  assert.equal(checkRateLimit(req, { rps: 1, burst: 2, buckets, now: base }).allowed, true);
  assert.equal(checkRateLimit(req, { rps: 1, burst: 2, buckets, now: base }).allowed, true);

  const denied = checkRateLimit(req, { rps: 1, burst: 2, buckets, now: base });
  assert.equal(denied.allowed, false);
  assert.ok(denied.retryAfter >= 1);

  // One second later a single token has refilled.
  assert.equal(checkRateLimit(req, { rps: 1, burst: 2, buckets, now: base + 1000 }).allowed, true);
  assert.equal(checkRateLimit(req, { rps: 1, burst: 2, buckets, now: base + 1000 }).allowed, false);
});

test('rate limiter is disabled when rps is zero', () => {
  const req = { headers: {}, socket: { remoteAddress: '10.0.0.1' } };
  const buckets = new Map();
  for (let i = 0; i < 5; i += 1) {
    assert.equal(checkRateLimit(req, { rps: 0, burst: 0, buckets, now: 1 }).allowed, true);
  }
});

test('pre-auth rate limiter does not reset a budget under bearer/header churn', () => {
  const buckets = new Map();
  const request = (token) => ({ headers: { authorization: `Bearer ${token}`, 'x-forwarded-for': token }, socket: { remoteAddress: '127.0.0.1' } });

  checkRateLimit(request('one'), { rps: 1, burst: 2, buckets, maxKeys: 2, now: 1000 });
  checkRateLimit(request('two'), { rps: 1, burst: 2, buckets, maxKeys: 2, now: 1001 });
  assert.equal(checkRateLimit(request('three'), { rps: 1, burst: 2, buckets, maxKeys: 2, now: 1002 }).allowed, false);

  assert.equal(buckets.size, 1);
  assert.equal([...buckets.keys()].some((key) => key.includes('one') || key.includes('two') || key.includes('three')), false);
  assert.equal(buckets.has(rateLimitKey(request('one'))), false);
  assert.equal(buckets.has('ip:127.0.0.1'), true);
});

test('verified users sharing one socket receive independent budgets; valid token rotation preserves user budget', async () => {
  const { preAuthRateLimitKey, rememberVerifiedRatePrincipal, checkVerifiedUserRateLimit } = require('./server');
  const associations = new Map(); const buckets = new Map();
  const request = (token) => ({ headers: { authorization: `Bearer ${token}` }, socket: { remoteAddress: '127.0.0.1' } });
  const first = request('user-one-original'); const second = request('user-two-original');
  const options = { associations, buckets, now: 1000, rps: 1, burst: 1 };
  let introspections = 0;
  for (const [req, id] of [[first, 1], [second, 2]]) {
    const principal = await authenticate(req, 'association-proof', { localVerify: false, introspect: async () => { introspections++; return { userId: id }; } });
    assert.equal(rememberVerifiedRatePrincipal(req, principal, options), true);
  }
  assert.equal(introspections, 2);
  assert.equal(preAuthRateLimitKey(first, options), 'verified-user:1');
  assert.equal(preAuthRateLimitKey(second, options), 'verified-user:2');
  assert.equal(checkRateLimit(first, { ...options, key: preAuthRateLimitKey(first, options) }).allowed, true);
  assert.equal(checkRateLimit(first, { ...options, key: preAuthRateLimitKey(first, options) }).allowed, false);
  assert.equal(checkRateLimit(second, { ...options, key: preAuthRateLimitKey(second, options) }).allowed, true);
  const rotated = request('user-one-rotated');
  const unknownKey = preAuthRateLimitKey(rotated, options);
  assert.equal(unknownKey, 'ip:127.0.0.1');
  const principal = await authenticate(rotated, 'rotation-proof', { localVerify: false, introspect: async () => { introspections++; return { userId: 1 }; } });
  assert.equal(checkVerifiedUserRateLimit(rotated, principal, unknownKey, options).allowed, false);
  assert.equal(preAuthRateLimitKey(rotated, options), 'verified-user:1');
  assert.equal(introspections, 3);
  assert.equal([...associations.keys()].some((key) => key.includes('user-one')), false);
});

test('unknown token churn stays on shared-IP admission and association capacity never evicts active entries', () => {
  const { preAuthRateLimitKey, rememberVerifiedRatePrincipal } = require('./server');
  const associations = new Map(); const buckets = new Map();
  const req = (token) => ({ headers: { authorization: `Bearer ${token}` }, socket: { remoteAddress: '127.0.0.1' } });
  const options = { associations, buckets, now: 1000, rps: 1, burst: 2, maxAssociations: 2, ttlMs: 999999 };
  assert.equal(rememberVerifiedRatePrincipal(req('verified-one'), { userId: 1 }, options), true);
  assert.equal(rememberVerifiedRatePrincipal(req('verified-two'), { userId: 2 }, options), true);
  assert.equal(rememberVerifiedRatePrincipal(req('verified-three'), { userId: 3 }, options), false);
  assert.equal(preAuthRateLimitKey(req('verified-three'), options), 'ip:127.0.0.1');
  assert.equal(associations.size, 2);
  assert.equal([...associations.values()].every((value) => value.expiresAt <= 61000), true);
  for (let index = 0; index < 20; index++) {
    const unknown = req(`random-unverified-${index}`);
    assert.equal(checkRateLimit(unknown, { ...options, key: preAuthRateLimitKey(unknown, options) }).allowed, index < 2);
  }
  assert.equal(buckets.size, 1);
  assert.equal(preAuthRateLimitKey(req('verified-one'), { ...options, now: 61000 }), 'ip:127.0.0.1');
});

test('expired/revoked budget associations never authenticate or suppress authoritative introspection', async () => {
  const { preAuthRateLimitKey, rememberVerifiedRatePrincipal, forgetVerifiedRatePrincipal } = require('./server');
  const associations = new Map();
  const req = { headers: { authorization: 'Bearer previously-verified-token' }, socket: { remoteAddress: '127.0.0.1' } };
  const options = { associations, now: 1000 };
  rememberVerifiedRatePrincipal(req, { userId: 7 }, options);
  assert.equal(preAuthRateLimitKey(req, options), 'verified-user:7');
  let introspections = 0;
  assert.equal(await authenticate(req, 'revoked-proof', { localVerify: false, introspect: async () => { introspections++; return null; } }), null);
  forgetVerifiedRatePrincipal(req, options);
  assert.equal(preAuthRateLimitKey(req, options), 'ip:127.0.0.1');
  rememberVerifiedRatePrincipal(req, { userId: 7 }, options);
  assert.equal(preAuthRateLimitKey(req, { ...options, now: 61000 }), 'ip:127.0.0.1');
  assert.equal(await authenticate(req, 'expired-proof', { localVerify: false, introspect: async () => { introspections++; return null; } }), null);
  assert.equal(introspections, 2);
});

test('actual loopback routing learns budgets only after introspection and preserves a second shared-socket user', async () => {
  const baseUrl = await listen(); const originalFetch = global.fetch;
  const agent = new http.Agent({ keepAlive: true, maxSockets: 16 });
  let introspections = 0; let revoked = false;
  // Exercise a burst, not the host's ability to send 160 requests before refill.
  const originalNow = Date.now; const burstTime = originalNow();
  Date.now = () => burstTime;
  const request = (token) => new Promise((resolve, reject) => {
    const outgoing = http.get(`${baseUrl}/api/v1/students`, { agent, headers: { authorization: `Bearer ${token}` } }, (response) => {
      response.resume(); response.on('end', () => resolve(response.statusCode));
    });
    outgoing.on('error', reject);
  });
  try {
    global.fetch = async (url, init) => {
      if (String(url).includes('/auth/introspect')) {
        introspections++;
        const token = JSON.parse(init.body).token;
        const id = token === 'shared-valid-user-901' ? 901 : token === 'shared-valid-user-902' ? 902 : null;
        return new Response(JSON.stringify({ active: Boolean(id) && !revoked, principal: { userId: id, role: 'SCHOOL_ADMIN', branchId: 1 } }), { status: 200 });
      }
      return new Response('[]', { status: 200, headers: { 'content-type': 'application/json' } });
    };
    assert.equal(await request('shared-valid-user-901'), 200);
    assert.equal(await request('shared-valid-user-902'), 200);
    const firstUser = await Promise.all(Array.from({ length: 160 }, () => request('shared-valid-user-901')));
    assert.equal(firstUser.includes(429), true);
    assert.equal(await request('shared-valid-user-902'), 200);
    const beforeRevocation = introspections;
    revoked = true;
    assert.equal(await request('shared-valid-user-902'), 401);
    assert.equal(introspections, beforeRevocation + 1);
  } finally { Date.now = originalNow; global.fetch = originalFetch; agent.destroy(); }
});

test('outbound headers strip client-supplied authenticated and service-token headers', () => {
  const headers = outboundHeaders({
    headers: {
      'x-authenticated-school-id': '99',
      'x-authenticated-role': 'SUPERADMIN',
      'x-identity-service-token': 'forged',
      'x-student-service-token': 'forged',
      'content-type': 'application/json',
      authorization: 'Bearer user-token',
    },
    socket: { remoteAddress: '10.0.0.2' },
  }, 'req-1');

  assert.equal(headers['x-authenticated-school-id'], undefined);
  assert.equal(headers['x-authenticated-role'], undefined);
  assert.equal(headers['x-identity-service-token'], undefined);
  assert.equal(headers['x-student-service-token'], undefined);
  // non-spoofable headers are preserved:
  assert.equal(headers['content-type'], 'application/json');
  assert.equal(headers.authorization, 'Bearer user-token');
});

test('isClientSpoofableHeader flags gateway-only headers', () => {
  assert.equal(isClientSpoofableHeader('X-Authenticated-School-Id'), true);
  assert.equal(isClientSpoofableHeader('x-authenticated-role'), true);
  assert.equal(isClientSpoofableHeader('X-Identity-Service-Token'), true);
  assert.equal(isClientSpoofableHeader('x-billing-service-token'), true);
  assert.equal(isClientSpoofableHeader('x-authenticated-permissions'), true);
  assert.equal(isClientSpoofableHeader('x-authenticated-operator-schools'), true);
  assert.equal(isClientSpoofableHeader('x-authenticated-operator-scopes'), true);
  // The machine-only tokens of the notebook tracker and the operator directory can never come from a client.
  assert.equal(isClientSpoofableHeader('x-notebook-tracker-service-token'), true);
  assert.equal(isClientSpoofableHeader('x-operator-directory-service-token'), true);
  assert.equal(isClientSpoofableHeader('content-type'), false);
  assert.equal(isClientSpoofableHeader('x-request-id'), false);
});

// --- Local JWT verification (Task 2.3) ---

const TEST_HMAC_DIGESTS = {
  HS256: 'sha256',
  HS384: 'sha384',
  HS512: 'sha512',
};

function signJwt(payload, secret, header = { alg: 'HS256', typ: 'JWT' }) {
  const h = Buffer.from(JSON.stringify(header)).toString('base64url');
  const p = Buffer.from(JSON.stringify(payload)).toString('base64url');
  const sig = crypto
    .createHmac(TEST_HMAC_DIGESTS[header.alg] || 'sha512', secret)
    .update(`${h}.${p}`)
    .digest('base64url');
  return `${h}.${p}.${sig}`;
}

function signHS512(payload, secret, header = { alg: 'HS256', typ: 'JWT' }) {
  return signJwt(payload, secret, header);
}

const JWT_SECRET = 'test-jwt-secret-at-least-32-characters-long';
const NOW = 1_000_000;
const enrichedClaims = { sub: 'a@b.com', role: 'ADMIN', uid: 42, sid: 7, zid: 3, ver: 2, exp: NOW + 900, type: 'access', iss: 'ims-identity', aud: 'ims-api' };

test('verifyJwtLocally accepts the pinned enriched HS256 token', () => {
  const token = signHS512(enrichedClaims, JWT_SECRET);
  const claims = verifyJwtLocally(token, JWT_SECRET, NOW);
  assert.equal(claims.uid, 42);
  assert.equal(claims.ver, 2);
});

test('student photo import and assigned-school export routes go to student service', () => {
  const resolve = (p) => routes.find((r) => r.matches(p))?.service;
  assert.equal(resolve('/api/v1/student-photo-imports/context'), 'student');
  assert.equal(resolve('/api/v1/student-photo-imports/8c1f/scan'), 'student');
  assert.equal(resolve('/api/v1/students/export/context'), 'student');
  assert.equal(resolve('/api/v1/students/export/archive'), 'student');
  assert.equal(resolve('/api/v1/guardian-data-review/summary'), undefined);
});

test('verifyJwtLocally accepts a valid enriched HS256 token', () => {
  const token = signJwt(enrichedClaims, JWT_SECRET, { alg: 'HS256', typ: 'JWT' });
  const claims = verifyJwtLocally(token, JWT_SECRET, NOW);
  assert.equal(claims.uid, 42);
  assert.equal(claims.ver, 2);
});

test('verifyJwtLocally rejects a tampered signature', () => {
  const token = signHS512(enrichedClaims, JWT_SECRET);
  const tampered = `${token.slice(0, -2)}xx`;
  assert.equal(verifyJwtLocally(tampered, JWT_SECRET, NOW), null);
});

test('verifyJwtLocally rejects a token signed with a different secret', () => {
  const token = signHS512(enrichedClaims, 'some-other-secret-key-32-characters-x');
  assert.equal(verifyJwtLocally(token, JWT_SECRET, NOW), null);
});

test('verifyJwtLocally rejects an expired token', () => {
  const token = signHS512({ ...enrichedClaims, exp: NOW - 1 }, JWT_SECRET);
  assert.equal(verifyJwtLocally(token, JWT_SECRET, NOW), null);
});

test('verifyJwtLocally rejects alg none and alg RS256', () => {
  const none = signHS512(enrichedClaims, JWT_SECRET, { alg: 'none', typ: 'JWT' });
  const rs = signHS512(enrichedClaims, JWT_SECRET, { alg: 'RS256', typ: 'JWT' });
  assert.equal(verifyJwtLocally(none, JWT_SECRET, NOW), null);
  assert.equal(verifyJwtLocally(rs, JWT_SECRET, NOW), null);
});

test('verifyJwtLocally accepts the one-element audience array identity issues', () => {
  // Identity's tokens carry "aud":["ims-api"]; only comparing a plain string refused every real token.
  const token = signJwt({ ...enrichedClaims, aud: ['ims-api'] }, JWT_SECRET, { alg: 'HS256' });
  const claims = verifyJwtLocally(token, JWT_SECRET, NOW);
  assert.equal(claims?.uid, 42);
});

test('verifyJwtLocally rejects another audience, an extra audience or none', () => {
  for (const aud of [['ims-identity-refresh'], ['ims-api', 'other'], [], 'other', undefined]) {
    const detail = {};
    const token = signJwt({ ...enrichedClaims, aud }, JWT_SECRET, { alg: 'HS256' });
    assert.equal(verifyJwtLocally(token, JWT_SECRET, NOW, detail), null, JSON.stringify(aud));
    assert.equal(detail.reason, 'token_binding_rejected', JSON.stringify(aud));
  }
});

test('verifyJwtLocally rejects a malformed token', () => {
  assert.equal(verifyJwtLocally('a.b', JWT_SECRET, NOW), null);
  assert.equal(verifyJwtLocally('not-a-token', JWT_SECRET, NOW), null);
});

test('verifyJwtLocally rejects a 3-segment token whose payload is not valid JSON', () => {
  const header = Buffer.from(JSON.stringify({ alg: 'HS512', typ: 'JWT' })).toString('base64url');
  const payload = Buffer.from('not-json-at-all').toString('base64url');
  const sig = crypto.createHmac('sha512', JWT_SECRET).update(`${header}.${payload}`).digest('base64url');
  assert.equal(verifyJwtLocally(`${header}.${payload}.${sig}`, JWT_SECRET, NOW), null);
});

test('principalFromClaims maps an enriched claim set', () => {
  assert.deepEqual(principalFromClaims(enrichedClaims), {
    userId: 42, email: 'a@b.com', role: 'ADMIN', branchId: 7, zoneId: 3, permissions: [], operatorSchools: [], operatorScopes: [],
  });
});

test('principalFromClaims returns null for un-enriched (ver<2 / absent) claims', () => {
  assert.equal(principalFromClaims({ sub: 'a@b.com', role: 'ADMIN' }), null);
  assert.equal(principalFromClaims({ ...enrichedClaims, ver: 1 }), null);
});

test('principalFromClaims yields null branchId/zoneId when sid/zid absent', () => {
  const p = principalFromClaims({ sub: 's@b.com', role: 'SUPERADMIN', uid: 1, ver: 2 });
  assert.equal(p.branchId, null);
  assert.equal(p.zoneId, null);
});

test('principalFromClaims exposes permissions for ver>=3', () => {
  const p = principalFromClaims({ ver: 3, uid: 7, sub: 'a@x', role: 'ADMIN', perms: ['firefighting:approve'] });
  assert.deepEqual(p.permissions, ['firefighting:approve']);
});

test('principalFromClaims defaults permissions to [] for ver 2', () => {
  const p = principalFromClaims({ ver: 2, uid: 7, sub: 'a@x', role: 'ADMIN' });
  assert.deepEqual(p.permissions, []);
});

test('principalFromClaims exposes operatorSchools for ver>=3', () => {
  const p = principalFromClaims({ ver: 3, uid: 7, sub: 'a@x', role: 'OPERATIONS', ops_schools: [2, 3] });
  assert.deepEqual(p.operatorSchools, [2, 3]);
});

test('principalFromClaims exposes item-specific operator scopes separately from school-wide schools', () => {
  const p = principalFromClaims({ ver: 3, uid: 7, sub: 'a@x', role: 'OPERATIONS', ops_schools: [2], ops_scopes: ['4:NOTEBOOKS', '4:TIES'] });
  assert.deepEqual(p.operatorSchools, [2]);
  assert.deepEqual(p.operatorScopes, ['4:NOTEBOOKS', '4:TIES']);
});

test('principalFromClaims defaults operatorScopes to [] when ops_scopes is absent or malformed', () => {
  assert.deepEqual(principalFromClaims({ ver: 3, uid: 7, sub: 'a@x', role: 'OPERATIONS' }).operatorScopes, []);
  assert.deepEqual(principalFromClaims({ ver: 3, uid: 7, sub: 'a@x', role: 'OPERATIONS', ops_scopes: '4:NOTEBOOKS' }).operatorScopes, []);
});

test('principalFromClaims defaults operatorSchools to [] when ops_schools absent', () => {
  const p = principalFromClaims({ ver: 2, uid: 7, sub: 'a@x', role: 'ADMIN' });
  assert.deepEqual(p.operatorSchools, []);
});

// --- authenticate() dispatch (Task 2.3) ---

function reqWithToken(token) {
  return { headers: token ? { authorization: `Bearer ${token}` } : {} };
}

test('authenticate uses current identity scope even for a valid enriched token', async () => {
  let calls = 0;
  const introspectStub = async () => { calls += 1; return { userId: 42, branchId: 8, permissions: [], operatorSchools: [] }; };
  const token = signHS512(enrichedClaims, JWT_SECRET);
  const principal = await authenticate(reqWithToken(token), 'req-1', {
    localVerify: true, secret: JWT_SECRET, introspect: introspectStub, now: NOW,
  });
  assert.equal(calls, 1);
  assert.equal(principal.userId, 42);
  assert.equal(principal.branchId, 8);
  assert.deepEqual(principal.permissions, []);
  assert.deepEqual(principal.operatorSchools, []);
});

test('MSG91 callback is the only public provider-report path and spoofed service identity is stripped', () => {
  assert.equal(requiresUserAuth('/api/v1/notifications/provider-reports/msg91/email'), false);
  for (const path of ['/api/v1/notifications/provider-reports/msg91/email/extra', '/api/v1/notifications/provider-reports/msg91/sms', '/notification-api/v1/provider-reports/msg91/email']) {
    assert.equal(requiresUserAuth(path), true);
  }
  assert.equal(isClientSpoofableHeader('x-notification-service-token'), true);
  assert.equal(isClientSpoofableHeader('x-authenticated-role'), true);
  assert.equal(isClientSpoofableHeader('x-msg91-webhook-token'), false);
});

test('authenticate rejects revoked enriched access tokens and propagates identity outages', async () => {
  const req = reqWithToken(signHS512(enrichedClaims, JWT_SECRET));
  const opts = { localVerify: true, secret: JWT_SECRET, now: NOW };
  assert.equal(await authenticate(req, 'revoked', { ...opts, introspect: async () => null }), null);
  assert.equal(req.authFailureReason, 'introspection_rejected');
  await assert.rejects(authenticate(req, 'outage', {
    ...opts, introspect: async () => { throw new Error('identity unavailable'); },
  }), /identity unavailable/);
});

test('authenticate falls back to introspection for a valid un-enriched token', async () => {
  let calls = 0;
  const introspectStub = async () => { calls += 1; return { userId: 5, branchId: 8 }; };
  const legacy = signHS512({ sub: 'a@b.com', role: 'ADMIN', exp: NOW + 900, type: 'access', iss: 'ims-identity', aud: 'ims-api' }, JWT_SECRET);
  const principal = await authenticate(reqWithToken(legacy), 'req-2', {
    localVerify: true, secret: JWT_SECRET, introspect: introspectStub, now: NOW,
  });
  assert.equal(calls, 1);
  assert.equal(principal.userId, 5);
});

test('authenticate rejects a refresh token after mandatory introspection', async () => {
  let calls = 0;
  const introspectStub = async () => { calls += 1; return { userId: 5 }; };
  const refresh = signHS512({ sub: 'a@b.com', role: 'ADMIN', type: 'refresh', exp: NOW + 900 }, JWT_SECRET);
  const principal = await authenticate(reqWithToken(refresh), 'req-refresh', {
    localVerify: true, secret: JWT_SECRET, introspect: introspectStub, now: NOW,
  });
  assert.equal(calls, 1);
  assert.equal(principal, null);
});

test('authenticate rejects a bad-signature token after mandatory introspection', async () => {
  let calls = 0;
  const introspectStub = async () => { calls += 1; return { userId: 1 }; };
  const bad = `${signHS512(enrichedClaims, JWT_SECRET).slice(0, -2)}xx`;
  const principal = await authenticate(reqWithToken(bad), 'req-3', {
    localVerify: true, secret: JWT_SECRET, introspect: introspectStub, now: NOW,
  });
  assert.equal(calls, 1);
  assert.equal(principal, null);
});

test('authenticate always introspects when local verify is disabled', async () => {
  let calls = 0;
  const introspectStub = async () => { calls += 1; return { userId: 77 }; };
  const token = signHS512(enrichedClaims, JWT_SECRET);
  const principal = await authenticate(reqWithToken(token), 'req-4', {
    localVerify: false, secret: JWT_SECRET, introspect: introspectStub, now: NOW,
  });
  assert.equal(calls, 1);
  assert.equal(principal.userId, 77);
});

test('authenticate returns null and does not introspect when no bearer token is present', async () => {
  let calls = 0;
  const introspectStub = async () => { calls += 1; return { userId: 1 }; };
  const principal = await authenticate(reqWithToken(null), 'req-5', {
    localVerify: true, secret: JWT_SECRET, introspect: introspectStub, now: NOW,
  });
  assert.equal(calls, 0);
  assert.equal(principal, null);
});

// A 401 is logged with no reason at all, so a rejected request cannot be told apart from an
// expired token, a missing header, or a refresh token used as a bearer. On 2026-09-24 a dev
// session was rejected twelve seconds after a successful call and the logs could not say why.
test('authenticate records why it rejected the caller', async () => {
  const introspectStub = async () => null;
  const cases = [
    [null, 'missing_bearer'],
    [signHS512({ ...enrichedClaims, exp: NOW - 1 }, JWT_SECRET), 'token_expired'],
    [`${signHS512(enrichedClaims, JWT_SECRET).slice(0, -2)}xx`, 'token_invalid'],
    [signHS512({ ...enrichedClaims, type: 'refresh' }, JWT_SECRET), 'refresh_token_as_bearer'],
  ];
  for (const [token, expected] of cases) {
    const req = reqWithToken(token);
    const principal = await authenticate(req, 'req-reason', {
      localVerify: true, secret: JWT_SECRET, introspect: introspectStub, now: NOW,
    });
    assert.equal(principal, null);
    assert.equal(req.authFailureReason, expected);
  }
});

test('authenticate records an introspection rejection and leaves no reason on success', async () => {
  const legacy = signHS512({ sub: 'a@b.com', role: 'ADMIN', exp: NOW + 900, type: 'access', iss: 'ims-identity', aud: 'ims-api' }, JWT_SECRET);
  const rejected = reqWithToken(legacy);
  assert.equal(await authenticate(rejected, 'req-i1', {
    localVerify: true, secret: JWT_SECRET, introspect: async () => null, now: NOW,
  }), null);
  assert.equal(rejected.authFailureReason, 'introspection_rejected');

  const ok = reqWithToken(signHS512(enrichedClaims, JWT_SECRET));
  assert.ok(await authenticate(ok, 'req-i2', {
    localVerify: true, secret: JWT_SECRET, introspect: async () => ({ userId: 42 }), now: NOW,
  }));
  assert.equal(ok.authFailureReason, undefined);
});

async function listen() {
  if (!server.listening) {
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  }
  const address = server.address();
  return `http://${address.address}:${address.port}`;
}

test('password recovery is public only on its declared routes and canonical catalog/billing are routed', () => {
  for (const leaf of ['capabilities', 'request', 'confirm']) assert.equal(requiresUserAuth(`/api/v1/auth/password-reset/${leaf}`), false);
  assert.equal(requiresUserAuth('/api/v1/auth/password-reset/admin'), true);
  assert.equal(routes.find(route => route.matches('/api/v1/catalog/products', 'GET')).service, 'catalog');
  assert.equal(routes.find(route => route.matches('/api/v1/billing/invoices/statistics', 'GET')).service, 'billing');
});

test('introspection passes canonical decoded operation context and preserves shared quota retry hints', async () => {
  const originalFetch = global.fetch;
  let body;
  try {
    global.fetch = async (_url, init) => {
      body = JSON.parse(init.body);
      return new Response('{}', { status: 429, headers: { 'retry-after': '120' } });
    };
    await assert.rejects(() => introspect({ headers: { authorization: 'Bearer test-token' }, method: 'POST', url: '/api/v1/students/%69mports/confirm?secret=not-copied' }, 'quota-test'),
      error => error.code === 'IDENTITY_QUOTA_EXCEEDED' && error.retryAfter === 120);
    assert.deepEqual(body, { token: 'test-token', method: 'POST', path: '/api/v1/students/imports/confirm' });
  } finally { global.fetch = originalFetch; }
});

test('cookie authentication rejects originless and null-origin requests without proven same-origin metadata', () => {
  for (const headers of [{}, { origin: 'null' }, { 'sec-fetch-site': 'cross-site', referer: 'https://app.custoking.com/' },
    { 'sec-fetch-site': 'same-origin', referer: 'https://evil.example/' }]) {
    assert.equal(cookieAuthRequestAllowed({ headers }), false);
  }
  assert.equal(cookieAuthRequestAllowed({ headers: { 'sec-fetch-site': 'same-origin', referer: 'https://app.custoking.com/work' } }), true);
});

test('trusted forwarding selects the configured right-hand hop and ignores attacker prefixes', () => {
  const req = { socket: { remoteAddress: '127.0.0.1' }, headers: { 'x-forwarded-for': '6.6.6.6, 203.0.113.20, 192.0.2.1' } };
  assert.equal(clientIp(req, 0), '127.0.0.1');
  assert.equal(clientIp(req, 2), '203.0.113.20');
  req.headers['x-forwarded-for'] = 'attacker, invalid';
  assert.equal(clientIp(req, 1), '127.0.0.1');
});

test('JWT purpose, issuer, audience, expiration and algorithm are mandatory before authoritative introspection', async () => {
  let calls = 0;
  for (const change of [{ iss: 'foreign' }, { aud: 'foreign' }, { type: 'refresh' }, { exp: undefined }]) {
    assert.equal(await authenticate(reqWithToken(signJwt({ ...enrichedClaims, ...change }, JWT_SECRET)), 'binding', {
      localVerify: true, secret: JWT_SECRET, now: NOW, introspect: async () => { calls++; return {}; },
    }), null);
  }
  for (const alg of ['HS384', 'HS512']) assert.equal(verifyJwtLocally(signJwt(enrichedClaims, JWT_SECRET, { alg }), JWT_SECRET, NOW), null);
  assert.equal(calls, 4);
  const principal = { userId: 42, sessionId: 'authoritative-session' };
  assert.deepEqual(await authenticate(reqWithToken(signJwt(enrichedClaims, 'previous-secret')), 'rotation', {
    localVerify: true, secret: JWT_SECRET, previousSecret: 'previous-secret', now: NOW, introspect: async () => principal,
  }), principal);
});

// Sends the request target byte for byte (http.request does no client-side normalisation), so tests can
// replace global.fetch for the gateway's own upstream calls.
function sendToGateway(baseUrl, method, path, headers = {}) {
  return new Promise((resolve, reject) => {
    const outgoing = http.request({ host: baseUrl.hostname, port: baseUrl.port, method, path,
      headers: { 'content-length': '0', ...headers } }, (response) => {
      const chunks = [];
      response.on('data', (chunk) => chunks.push(chunk));
      response.on('end', () => resolve({ status: response.statusCode, body: Buffer.concat(chunks).toString('utf8') }));
    });
    outgoing.on('error', reject);
    outgoing.end();
  });
}

// Stands in for identity and every upstream; records what the gateway sends to each.
function recordingUpstreams(principalFor) {
  const calls = { introspected: [], forwarded: [] };
  const fake = async (url, init) => {
    const target = new URL(String(url));
    if (target.pathname === '/api/v1/auth/introspect') {
      const body = JSON.parse(init.body);
      calls.introspected.push(body);
      return new Response(JSON.stringify({ active: true, principal: principalFor(body) }), { status: 200 });
    }
    if (init.body) for await (const _chunk of init.body) { /* drain */ }
    calls.forwarded.push({ line: `${init.method} ${target.pathname}`, origin: target.origin, headers: init.headers });
    return new Response('{}', { status: 200, headers: { 'content-type': 'application/json' } });
  };
  return { calls, fake };
}

test('introspection treats any 403 as a refusal and never relays a step-up demand', async () => {
  const originalFetch = global.fetch;
  try {
    // An identity revision released before step-up was removed can still answer like this while a release rolls out.
    global.fetch = async () => new Response(JSON.stringify({ code: 'STEP_UP_REQUIRED', message: 'Passkey verification required' }), { status: 403 });
    assert.equal(await introspect({ headers: { authorization: 'Bearer token' }, method: 'POST', url: '/api/v1/billing-payments' }, 'old-identity'), null);

    const baseUrl = new URL(await listen());
    const response = await sendToGateway(baseUrl, 'POST', '/api/v1/catalog/orders/CK-7/approve', { authorization: 'Bearer old-identity-403' });
    assert.equal(response.status, 401);
    assert.deepEqual(JSON.parse(response.body), { message: 'Unauthorized' });
  } finally { global.fetch = originalFetch; }
});

test('Operator Superadmin administration is forwarded without the retired step-up gate', async () => {
  const baseUrl = new URL(await listen());
  const originalFetch = global.fetch;
  let principal = null;
  // No stepUpExpiresAt anywhere: nothing on these paths may depend on one.
  const { calls, fake } = recordingUpstreams(() => principal);
  global.fetch = fake;
  const expectForwarded = async (method, path, service) => {
    calls.forwarded.length = 0;
    const response = await sendToGateway(baseUrl, method, path, { authorization: 'Bearer no-step-up' });
    const label = `${principal.role} ${method} ${path}`;
    assert.equal(response.status, 200, `${label}: ${response.body}`);
    assert.equal(response.body.includes('STEP_UP_REQUIRED'), false, label);
    assert.deepEqual(calls.forwarded.map((entry) => entry.line), [`${method} ${path}`], label);
    assert.equal(calls.forwarded[0].origin, new URL(`http://${service}:8080`).origin, label);
    // The introspection request keeps its shape, so identity revisions on either side of this release accept it.
    assert.deepEqual(calls.introspected.at(-1), { token: 'no-step-up', method, path }, label);
  };
  try {
    principal = { userId: 4242, role: 'OPERATOR_SUPERADMIN', branchId: null, sessionId: 'ops-sa-session', permissions: [] };
    await expectForwarded('POST', '/api/v1/catalog/orders/CK-7/approve', 'school-core-service');
    await expectForwarded('POST', '/api/v1/catalog/orders/CK-7/superadmin-approve', 'school-core-service');
    await expectForwarded('PATCH', '/api/v1/catalog/orders/CK-7/status', 'school-core-service');
    await expectForwarded('DELETE', '/api/v1/supply/orders/CK-7/assets/12', 'school-core-service');
    await expectForwarded('POST', '/api/v1/rbac/users/9/roles/school', 'identity-service');
    await expectForwarded('DELETE', '/api/v1/rbac/users/9/roles/31', 'identity-service');
    await expectForwarded('PUT', '/api/v1/rbac/roles/3', 'identity-service');
    await expectForwarded('POST', '/api/v1/billing-payments', 'billing-service');

    principal = { userId: 77, role: 'SCHOOL_ADMIN', branchId: 3, sessionId: 'admin-session', permissions: [] };
    await expectForwarded('DELETE', '/api/v1/students/5', 'school-core-service');
    await expectForwarded('GET', '/api/v1/students/export', 'school-core-service');
    await expectForwarded('POST', '/api/v1/payments', 'school-core-service');
    await expectForwarded('POST', '/api/v1/invoices', 'billing-service');
  } finally { global.fetch = originalFetch; }
});

test('a client-supplied step-up expiry header is stripped and the gateway no longer forwards one', async () => {
  assert.equal(isClientSpoofableHeader('x-authenticated-step-up-expires-at'), true);
  assert.equal(isClientSpoofableHeader('X-Authenticated-Step-Up-Expires-At'), true);
  const stripped = outboundHeaders({
    headers: { 'x-authenticated-step-up-expires-at': '2999-01-01T00:00:00Z', 'content-type': 'application/json' },
    socket: { remoteAddress: '10.0.0.2' },
  }, 'strip-step-up');
  assert.equal(stripped['x-authenticated-step-up-expires-at'], undefined);
  assert.equal(stripped['content-type'], 'application/json');

  const baseUrl = new URL(await listen());
  const originalFetch = global.fetch;
  // An identity revision released before step-up was removed still reports an expiry on the principal.
  const { calls, fake } = recordingUpstreams(() => ({
    userId: 4242, role: 'SUPERADMIN', branchId: null, sessionId: 'sa-session', permissions: [], stepUpExpiresAt: '2999-01-01T00:00:00Z',
  }));
  global.fetch = fake;
  try {
    const response = await sendToGateway(baseUrl, 'POST', '/api/v1/catalog/orders/CK-7/superadmin-approve', {
      authorization: 'Bearer forged-step-up',
      'x-authenticated-step-up-expires-at': '2999-01-01T00:00:00Z',
      'X-Authenticated-Role': 'FORGED',
    });
    assert.equal(response.status, 200, response.body);
    assert.equal(calls.forwarded.length, 1);
    const { headers } = calls.forwarded[0];
    assert.deepEqual(Object.keys(headers).filter((name) => /step-up/i.test(name)), []);
    assert.equal(headers['x-authenticated-user-id'], '4242');
    assert.equal(headers['x-authenticated-session-id'], 'sa-session');
    assert.equal(headers['x-authenticated-role'], 'SUPERADMIN');
  } finally { global.fetch = originalFetch; }
});

test('passkey routes are no longer routed: they answer as an unknown API path, before authentication', async () => {
  for (const path of ['/api/v1/auth/passkeys', '/api/v1/auth/passkeys/status', '/api/v1/auth/passkeys/assertion/verify',
    '/api/v1/auth/%70asskeys/status', '/api/v1/auth/passkeys%2Fstatus']) {
    assert.equal(isRetiredUpstreamPath(path), true, path);
  }
  for (const path of ['/api/v1/auth/login', '/api/v1/auth/passkeysx', '/api/v1/auth/sessions', '/api/v1/auth/%zz']) {
    assert.equal(isRetiredUpstreamPath(path), false, path);
  }

  const baseUrl = new URL(await listen());
  const originalFetch = global.fetch;
  const upstreamCalls = [];
  global.fetch = async (url) => { upstreamCalls.push(String(url)); return new Response('{}', { status: 200 }); };
  try {
    const unknown = await sendToGateway(baseUrl, 'GET', '/api/v1/unknown-resource');
    assert.equal(unknown.status, 404);
    for (const [method, path] of [
      ['GET', '/api/v1/auth/passkeys/status'],
      ['GET', '/api/v1/auth/passkeys'],
      ['POST', '/api/v1/auth/passkeys/registration/options'],
      ['POST', '/api/v1/auth/passkeys/registration/verify'],
      ['POST', '/api/v1/auth/passkeys/assertion/options'],
      ['POST', '/api/v1/auth/passkeys/assertion/verify'],
      ['POST', '/api/v1/auth/passkeys/recovery/request'],
      ['POST', '/api/v1/auth/passkeys/recovery/approve'],
      ['GET', '/identity-api/v1/auth/passkeys/status'],
      ['GET', '/api/v1/auth/%70asskeys/status'],
    ]) {
      for (const headers of [{}, { authorization: 'Bearer signed-in-user' }]) {
        const response = await sendToGateway(baseUrl, method, path, headers);
        assert.equal(response.status, unknown.status, `${method} ${path}`);
        assert.deepEqual(JSON.parse(response.body), JSON.parse(unknown.body), `${method} ${path}`);
      }
    }
    // Neither identity introspection nor any upstream is consulted.
    assert.deepEqual(upstreamCalls, []);
  } finally { global.fetch = originalFetch; }
});

test('an id segment carrying a matrix parameter or escaped separator is forwarded as one literal segment, so Spring cannot strip or split it', () => {
  const upstream = new URL('https://school-core.example.test');
  assert.equal(buildUpstreamTarget(upstream, '/api/v1/catalog/orders/CK-7;status/place').pathname, '/api/v1/catalog/orders/CK-7%3Bstatus/place');
  assert.equal(buildUpstreamTarget(upstream, '/api/v1/catalog/orders/..%3B/assets').pathname, '/api/v1/catalog/orders/..%3B/assets');
  assert.throws(() => buildUpstreamTarget(upstream, '/api/v1/catalog/orders/CK-7%2Fstatus'), /forbidden segment/);
  assert.throws(() => buildUpstreamTarget(upstream, '/api/v1/catalog/orders/CK-7%5Cstatus'), /forbidden segment/);
});

test('proxy whole-body deadline stops a slow body even while bytes continue arriving', async () => {
  let disconnected = false;
  const upstream = http.createServer((_req, res) => {
    res.writeHead(200); res.write('first');
    const timer = setInterval(() => res.write('slow'), 25);
    res.on('close', () => { disconnected = true; clearInterval(timer); });
  });
  await new Promise(resolve => upstream.listen(0, '127.0.0.1', resolve));
  const req = new EventEmitter(); Object.assign(req, { method: 'GET', headers: {}, socket: { remoteAddress: '127.0.0.1' } });
  const res = new EventEmitter(); Object.assign(res, { setHeader() {}, write() { return true; }, end() {} });
  const started = Date.now();
  try {
    await assert.rejects(() => proxyToUrl(req, res, new URL(`http://127.0.0.1:${upstream.address().port}/slow`), 'slow', null, null, { timeoutMs: 150 }));
    assert.ok(Date.now() - started < 1500);
    await new Promise(resolve => setTimeout(resolve, 50));
    assert.equal(disconnected, true);
  } finally { upstream.closeAllConnections(); await new Promise(resolve => upstream.close(resolve)); }
});

test('proxy backpressure waits for drain and client close cancels the pending body', async () => {
  const originalFetch = global.fetch;
  const req = new EventEmitter(); Object.assign(req, { method: 'GET', headers: {}, socket: { remoteAddress: '127.0.0.1' } });
  let signal; let writes = 0;
  const res = new EventEmitter(); Object.assign(res, { setHeader() {}, write() { writes++; return false; }, end() {} });
  try {
    global.fetch = async (_url, init) => {
      signal = init.signal;
      return { status: 200, headers: new Headers(), body: (async function* () { yield Buffer.from('one'); yield Buffer.from('two'); })() };
    };
    const pending = proxyToUrl(req, res, new URL('http://upstream.local/body'), 'drain', null, null, { timeoutMs: 1000 });
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(writes, 1);
    res.emit('close');
    await assert.rejects(() => pending);
    assert.equal(signal.aborted, true);
    assert.equal(writes, 1);
    assert.equal(res.listenerCount('drain'), 0);
  } finally { global.fetch = originalFetch; }
});
