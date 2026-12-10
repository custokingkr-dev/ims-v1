'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { once } = require('node:events');

// This runs inside the built image too: only packaged files and production dependencies exist.
for (const domain of ['IDENTITY', 'TENANT_SCHOOL', 'STUDENT', 'ATTENDANCE', 'FEE', 'CATALOG',
  'WORKFLOW', 'FIREFIGHTING', 'REPORTING', 'BILLING', 'AUDIT', 'NOTIFICATION']) {
  process.env[`${domain}_SERVICE_TOKEN`] = 'image-smoke-fixture-only';
}
process.env.NODE_ENV = 'production';
process.env.GATEWAY_AUTH_MODE = 'enforce';
process.env.GATEWAY_CLOUD_RUN_AUTH = 'never';
process.env.OTEL_SDK_DISABLED = 'true';

test('packaged gateway starts and answers its health probe without an upstream', async () => {
  const { server } = require('./server');
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  try {
    const response = await fetch(`http://127.0.0.1:${server.address().port}/gateway-health`, {
      signal: AbortSignal.timeout(5000),
    });
    assert.equal(response.status, 200);
    assert.equal((await response.json()).status, 'UP');
  } finally {
    server.closeAllConnections();
    await new Promise((resolve, reject) => server.close(error => error ? reject(error) : resolve()));
  }
});
