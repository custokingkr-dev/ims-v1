'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { validateContract, operations } = require('../../scripts/generate-openapi-typescript-client');
const { routes, isInternalUpstreamPath } = require('./routing');
const { createAuthentication } = require('./authentication');

const {
  inventory,
  compatibilityRoutes,
  classifyCompatibilityRequest,
  applyDeprecationHeaders,
  pathTemplateMatcher,
  parseHttpDate,
  parseDeprecationDate,
} = require('./api-contract');

test('generated contract inventories all service and compatibility surfaces', () => {
  assert.equal(inventory.kind, 'ims-api-route-inventory');
  assert.equal(inventory.summary.services, 5);
  assert.ok(inventory.summary.endpoints > 300);
  assert.equal(compatibilityRoutes.length, inventory.summary.compatibilityEndpoints);
  assert.equal(inventory.summary.diagnosticAliases, 12);
  assert.ok(inventory.summary.gatewayRoutes > 60);
  assert.equal(inventory.summary.gatewayRoutes, inventory.gatewayRoutes.length);
  assert.equal(inventory.summary.frontendCompatibilityCalls, 0, 'browser compatibility routes must not be reintroduced');
  assert.deepEqual(inventory.clientMigrationReferences, []);
});

test('every typed browser operation resolves to its canonical controller and gateway owner', () => {
  const directory = path.resolve(__dirname, '../../contracts/openapi');
  let covered = 0;
  for (const filename of fs.readdirSync(directory).filter((name) => name.endsWith('.openapi.json'))) {
    const spec = JSON.parse(fs.readFileSync(path.join(directory, filename), 'utf8'));
    validateContract(spec, inventory);
    for (const operation of operations(spec)) {
      const samplePath = operation.url.replace(/\{[^}]+\}/g, 'sample');
      const runtimeRoute = routes.find((candidate) => candidate.matches(samplePath, operation.method));
      assert.equal(runtimeRoute?.service, spec['x-ims-gateway-service'],
        `${operation.operationId} must resolve to its declared owner in the running gateway`);
      assert.equal(isInternalUpstreamPath(runtimeRoute.rewrite(samplePath)), false,
        `${operation.operationId} must resolve to a browser-accessible route`);
      assert.equal(classifyCompatibilityRequest(samplePath, operation.method), null,
        `${operation.operationId} must not route through a deprecated alias`);
      assert.ok(!operation.parameters.some((parameter) => /Service-Token/i.test(parameter.name)));
      covered += 1;
    }
  }
  assert.ok(covered >= 52);
});

test('path template matcher treats variables as one safe path segment', () => {
  const matcher = pathTemplateMatcher('/api/v1/schools/{schoolId}/admin');
  assert.equal(matcher.test('/api/v1/schools/school-1/admin'), true);
  assert.equal(matcher.test('/api/v1/schools/school/1/admin'), false);
  assert.equal(matcher.test('/api/v1/schools/school-1/admin/extra'), false);
});

test('compatibility classifier is method-aware and ignores canonical siblings', () => {
  const alias = classifyCompatibilityRequest('/api/v1/schools/school-1/admin', 'POST');
  assert.equal(alias.kind, 'controller-alias');
  assert.match(alias.id, /identity-service:POST/);
  assert.equal(classifyCompatibilityRequest('/api/v1/schools/school-1/admin', 'GET'), null);
  assert.equal(classifyCompatibilityRequest('/api/v1/billing/sa/invoices', 'GET'), null);
});

test('diagnostic alias reports its rewritten public successor', () => {
  assert.deepEqual(classifyCompatibilityRequest('/reporting-api/v1/dashboard', 'GET'), {
    id: 'diagnostic:reporting',
    kind: 'diagnostic-alias',
    template: '/reporting-api/v1/{remainder}',
    successor: '/api/v1/dashboard',
  });
});

test('tenant and audit diagnostic successors resolve to the same authenticated operations', () => {
  const { requiresUserAuth } = createAuthentication({});
  for (const [service, method, suffix] of [
    ['tenant', 'GET', 'sections'],
    ['tenant', 'GET', 'superadmin/schools/stats'],
    ['audit', 'GET', 'audit/events'],
    ['audit', 'POST', 'audit/events'],
  ]) {
    const alias = `/${service}-api/v1/${suffix}`;
    const successor = `/api/v1/${suffix}`;
    assert.equal(classifyCompatibilityRequest(alias, method).successor, successor);
    assert.equal(classifyCompatibilityRequest(successor, method), null);
    for (const pathname of [alias, successor]) {
      const match = routes.find((candidate) => candidate.matches(pathname, method));
      assert.equal(match?.service, service, `${method} ${pathname}`);
      assert.equal(match.rewrite(pathname), successor);
      assert.equal(requiresUserAuth(pathname), true);
    }
  }
});

test('tenant and audit successor routes accept only the registered paths and methods', () => {
  for (const [method, pathname] of [
    ['POST', '/api/v1/sections'],
    ['POST', '/api/v1/superadmin/schools/stats'],
    ['PUT', '/api/v1/audit/events'],
    ['GET', '/api/v1/sections/summary'],
    ['GET', '/api/v1/superadmin/schools/stats/summary'],
    ['GET', '/api/v1/audit/events/summary'],
  ]) {
    assert.equal(routes.some((candidate) => candidate.matches(pathname, method)), false,
      `${method} ${pathname}`);
  }
});

test('deprecation headers include a successor only where one is known', () => {
  const headers = new Map();
  const response = { setHeader: (name, value) => headers.set(name, value) };
  const alias = classifyCompatibilityRequest('/api/v1/sa/invoices/invoice-1', 'GET');
  applyDeprecationHeaders(response, alias);
  assert.equal(headers.get('Deprecation'), '@1787616000');
  assert.equal(headers.get('Link'), '</api/v1/billing/sa/invoices/invoice-1>; rel="successor-version"');
  assert.equal(headers.has('Sunset'), false);
});

test('sunset configuration accepts dates and rejects invalid values', () => {
  assert.equal(parseHttpDate('Wed, 31 Dec 2026 23:59:59 GMT'), 'Thu, 31 Dec 2026 23:59:59 GMT');
  assert.equal(parseHttpDate(''), null);
  assert.throws(() => parseHttpDate('not-a-date'), /valid HTTP date/);
});

test('deprecation configuration serializes an RFC 9745 Structured Field date', () => {
  assert.deepEqual(parseDeprecationDate('2026-08-25T00:00:00Z'), {
    timestamp: 1787616000000,
    header: '@1787616000',
  });
  assert.throws(() => parseDeprecationDate('not-a-date'), /valid date/);
});
