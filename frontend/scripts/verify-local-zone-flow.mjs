// Add --with-audit to include the Platform jar and authenticated audit telemetry.
import assert from 'node:assert/strict';
import { spawn, spawnSync } from 'node:child_process';
import { randomBytes, randomUUID } from 'node:crypto';
import { mkdtemp, readFile, readdir, rm } from 'node:fs/promises';
import { createServer } from 'node:net';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { setTimeout as delay } from 'node:timers/promises';
import { chromium, expect } from '@playwright/test';
import { build } from 'vite';

const frontend = fileURLToPath(new URL('../', import.meta.url));
const args = process.argv.slice(2);
assert.ok(args.every(arg => arg === '--with-audit'), 'Usage: node verify-local-zone-flow.mjs [--with-audit]');
const withAudit = args.includes('--with-audit');
const repo = path.resolve(frontend, '..');
const loopback = '127.0.0.1';
const runId = randomUUID().replaceAll('-', '');
const containerName = 'ims-browser-zone-' + runId;
const password = randomBytes(24).toString('hex');
const adminPassword = randomBytes(18).toString('hex');
const email = 'operator-' + runId + '@example.invalid';
const zoneCode = 'E2E' + runId.slice(0, 8).toUpperCase();
const zoneName = 'Local browser proof ' + runId.slice(0, 8);
const origin = port => 'http://' + loopback + ':' + port;
const processes = [];
const stop = new AbortController();
let containerId;
let browser;

function interrupt(signal) {
  if (stop.signal.aborted) return;
  process.exitCode = signal === 'SIGINT' ? 130 : 143;
  stop.abort(new Error('Interrupted by ' + signal));
  console.error(signal + ' received. Cleaning up this browser run.');
  // Release Playwright actions waiting for a browser event so the outer finally can run.
  if (browser) void browser.close().catch(() => {});
}

process.on('SIGINT', () => interrupt('SIGINT'));
process.on('SIGTERM', () => interrupt('SIGTERM'));
const temp = await mkdtemp(path.join(tmpdir(), 'ims-browser-zone-'));

function docker(args, { input, quiet = false } = {}) {
  const call = spawnSync('docker', args, { input, encoding: 'utf8', windowsHide: true, timeout: 60000 });
  if (call.status !== 0) {
    if (quiet) return '';
    throw new Error('Docker ' + args[0] + ' failed: ' + (call.error?.message || call.stderr.trim()));
  }
  return call.stdout.trim();
}

function sql(statement) {
  return docker(['exec', '-i', containerId, 'psql', '-qAtX', '-v', 'ON_ERROR_STOP=1',
    '-U', 'postgres', '-d', 'postgres'], { input: statement });
}

async function freePort() {
  const socket = createServer();
  await new Promise((resolve, reject) => socket.once('error', reject).listen(0, loopback, resolve));
  const port = socket.address().port;
  await new Promise(resolve => socket.close(resolve));
  return port;
}

const systemEnv = Object.fromEntries(Object.entries(process.env).filter(([key]) =>
  /^(path|systemroot|windir|home|userprofile|temp|tmp|tmpdir|lang|java_home)$/i.test(key)));

function start(name, binary, args, env, cwd = repo) {
  const proc = spawn(binary, args, { cwd, env: { ...systemEnv, ...env }, windowsHide: true,
    stdio: ['ignore', 'pipe', 'pipe'] });
  const state = { name, proc, tail: '', closed: new Promise(resolve => proc.once('close', resolve)) };
  const collect = data => { state.tail = (state.tail + data.toString()).slice(-6000); };
  proc.stdout.on('data', collect);
  proc.stderr.on('data', collect);
  proc.on('error', err => collect(err.message));
  processes.push(state);
}

async function until(label, check, timeout = 120000) {
  const deadline = Date.now() + timeout;
  do {
    stop.signal.throwIfAborted();
    const failed = processes.find(state => state.proc.exitCode != null || state.proc.signalCode != null || !state.proc.pid);
    if (failed) throw new Error(failed.name + ' stopped while waiting for ' + label + '\n' + failed.tail);
    if (await check()) return;
    await delay(700);
  } while (Date.now() < deadline);
  throw new Error('Timed out waiting for ' + label + '\n' + processes.map(p => p.name + '\n' + p.tail).join('\n'));
}

async function healthy(url) {
  try { return (await fetch(url, { signal: AbortSignal.timeout(3000) })).ok; }
  catch { return false; }
}

async function signIn(browser, base, email, password) {
  const page = await browser.newPage();
  page.setDefaultTimeout(15000);
  page.setDefaultNavigationTimeout(25000);
  await page.route(url => url.origin !== base, route => route.abort());
  await page.goto(base + '/login');
  await page.getByLabel('Email', { exact: false }).fill(email);
  await page.locator('#pw-input').fill(password);
  const [response] = await Promise.all([
    page.waitForResponse(res => res.url() === base + '/api/v1/auth/login' && res.request().method() === 'POST'),
    page.getByRole('button', { name: 'Sign in' }).click(),
  ]);
  assert.equal(response.status(), 200, 'Identity must accept the synthetic operator');
  await page.waitForURL('**/dashboard**');
  return { page, user: await response.json() };
}

async function verifyTenantReads(page, authenticatedRequest) {
  // The two public successors have no screen controls. Use the same session as the zone screen.
  const authorization = await authenticatedRequest.headerValue('authorization');
  assert.ok(authorization?.startsWith('Bearer '), 'The restored browser session must authenticate its zone read');
  const classId = 'class-' + runId;
  const shortCode = 'E2E' + runId.slice(0, 6).toUpperCase();
  const fixture = JSON.parse(sql(`
INSERT INTO tenant_school.schools(name, short_code, city, active, created_at)
VALUES ('Fixture School', '${shortCode}', 'Fixture City', true, now());
INSERT INTO tenant_school.school_classes(id, name, sort_order) VALUES ('${classId}', 'Fixture Class', 1);
INSERT INTO tenant_school.school_sections(id, name, active, school_class_id, school_id)
SELECT '${classId}-' || section.name, section.name, section.active, '${classId}', school.id
FROM tenant_school.schools school CROSS JOIN (VALUES ('A', true), ('B', false)) AS section(name, active)
WHERE school.short_code='${shortCode}';
SELECT json_build_object('id', id, 'schoolUid', school_uid, 'name', name, 'shortCode', short_code)
FROM tenant_school.schools WHERE short_code='${shortCode}';`));

  async function directAndAlias(suffix, query = '') {
    const direct = '/api/v1/' + suffix;
    const [current, alias] = await page.evaluate(async ({ authorization, paths }) => Promise.all(paths.map(async path => {
      const response = await fetch(path, { headers: { Authorization: authorization } });
      return { status: response.status, link: response.headers.get('Link'), body: await response.json() };
    })), { authorization, paths: [direct + query, '/tenant-api/v1/' + suffix + query] });
    assert.equal(current.status, 200, 'Direct ' + direct);
    assert.equal(alias.status, 200, 'Diagnostic alias for ' + direct);
    assert.deepEqual(alias.body, current.body, 'Both paths must return the same owner data');
    assert.ok(alias.link?.includes('<' + direct + '>; rel="successor-version"'));
    return current.body;
  }

  const query = '?' + new URLSearchParams({ schoolId: String(fixture.id), classId });
  for (const [active, sectionName, filter] of [[true, 'A', ''], [false, 'B', '&active=false']]) {
    const sections = await directAndAlias('sections', query + filter);
    assert.equal(sections.length, 1);
    const [section] = sections;
    assert.deepEqual([section.id, section.name, section.active, section.schoolId, section.schoolClassId],
      [classId + '-' + sectionName, sectionName, active, fixture.id, classId]);
  }
  const stats = await directAndAlias('superadmin/schools/stats');
  const school = stats.find(row => row.id === fixture.id);
  assert.ok(school, 'Stats must include the persisted school');
  assert.deepEqual({ id: school.id, schoolUid: school.schoolUid, name: school.name, shortCode: school.shortCode }, fixture);
  console.log('PASS: direct and diagnostic GETs returned 200 with matching section filters and persisted school stats; both aliases linked their successors.');
  return fixture;
}

try {
  const endpoint = docker(['context', 'inspect', '--format', '{{ .Endpoints.docker.Host }}']);
  for (const host of [endpoint, process.env.DOCKER_HOST].filter(Boolean)) {
    assert.match(host, /^(npipe:|unix:)/, 'Use a local Docker engine');
  }
  const jars = {};
  const services = ['identity', 'school-core'];
  if (withAudit) services.push('platform');
  for (const service of services) {
    const dir = path.join(repo, 'services', service + '-service', 'target');
    const matches = (await readdir(dir)).filter(f => /^custoking-.*-service-[\d.]+(?:-SNAPSHOT)?\.jar$/.test(f));
    assert.equal(matches.length, 1, 'Package the current ' + service + ' Boot jar before running');
    jars[service] = path.join(dir, matches[0]);
  }
  const outDir = path.join(temp, 'dist');
  await build({ root: frontend, mode: 'production', logLevel: 'warn', build: { outDir, emptyOutDir: false } });
  stop.signal.throwIfAborted();
  containerId = docker(['run', '--pull=never', '-d', '--name', containerName,
    '--tmpfs', '/var/lib/postgresql/data:rw', '-e', 'POSTGRES_PASSWORD=' + password,
    '-p', loopback + '::5432', 'postgres:16']);
  assert.match(containerId, /^[a-f0-9]{64}$/);
  const dbPort = docker(['port', containerId, '5432/tcp']).split(':').at(-1);
  await until('PostgreSQL', () => docker(['exec', containerId, 'pg_isready', '-h', loopback, '-U', 'postgres'], { quiet: true }).includes('accepting connections'));
  sql(await readFile(path.join(repo, 'deploy/local/initdb/00-app-rt.sql'), 'utf8'));
  const schemas = ['identity', 'tenant_school', 'student', 'attendance', 'fee', 'catalog'];
  if (withAudit) schemas.push('reporting', 'notification', 'audit');
  for (const schema of schemas) sql('CREATE SCHEMA ' + schema + '; GRANT USAGE ON SCHEMA ' + schema + ' TO app_rt;');
  sql("ALTER ROLE app_rt PASSWORD '" + password + "';");
  const jdbc = 'jdbc:postgresql://' + loopback + ':' + dbPort + '/postgres';
  const ports = {};
  for (const key of [...services, 'frontend', 'gateway']) ports[key] = await freePort();
  const serviceToken = randomBytes(32).toString('hex');
  const javaEnv = {
    SERVER_ADDRESS: loopback, SPRING_PROFILES_ACTIVE: 'local', MACHINE_CALLER_LOCAL_TRUST: 'true',
    SPRING_DATASOURCE_URL: jdbc, SPRING_DATASOURCE_USERNAME: 'app_rt', SPRING_DATASOURCE_PASSWORD: password,
    FLYWAY_URL: jdbc, FLYWAY_USERNAME: 'postgres', FLYWAY_PASSWORD: password,
    OTEL_TRACES_EXPORTER: 'none', MANAGEMENT_TRACING_EXPORT_OTLP_ENABLED: 'false',
    APP_JWT_SECRET: randomBytes(32).toString('hex'), APP_COOKIE_SECURE: 'false',
    IDENTITY_COOKIE_ALLOWED_ORIGINS: origin(ports.gateway),
    TENANT_SCHOOL_BASE_URL: origin(ports['school-core']), TENANT_SCHOOL_CLOUD_RUN_AUTH: 'never',
    TENANT_SCHOOL_READ_TOKEN: serviceToken, IDENTITY_INTROSPECTION_TOKEN: serviceToken,
    CATALOG_READ_TOKEN: serviceToken, STUDENT_READ_TOKEN: serviceToken, ATTENDANCE_READ_TOKEN: serviceToken, FEE_READ_TOKEN: serviceToken,
  };
  const java = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', process.platform === 'win32' ? 'java.exe' : 'java') : 'java';
  if (withAudit) Object.assign(javaEnv, { AUDIT_INGEST_TOKEN: serviceToken, BROADCAST_DISPATCH_MODE: 'OFF', NOTIFICATION_DELIVERY_PROVIDER: 'logging' });
  for (const service of services) {
    start(service, java, ['-Duser.timezone=UTC', '-XX:ActiveProcessorCount=2', '-Xmx256m', '-jar', jars[service]], { ...javaEnv, SERVER_PORT: String(ports[service]) });
  }
  await Promise.all(Object.keys(jars).map(name => until(name, () => healthy(origin(ports[name]) + '/actuator/health'))));
  console.log('PostgreSQL initialized; healthy services: ' + services.join(', ') + '.');
  sql(`SET search_path TO tenant_school, public;
INSERT INTO identity.app_users(full_name,email,password_hash,role,created_at)
VALUES ('Local test operator','${email}',crypt('${adminPassword}',gen_salt('bf', 10)),'SUPERADMIN',now());
INSERT INTO identity.user_role_assignments(user_id,role_id)
SELECT u.id,r.id FROM identity.app_users u CROSS JOIN identity.roles r WHERE u.email='${email}' AND r.name='SUPERADMIN';`);
  // Vite preview owns SIGTERM in its process. Keep the harness in charge of its own signals.
  start('frontend', process.execPath, [path.join(frontend, 'node_modules/vite/bin/vite.js'), 'preview',
    '--host', loopback, '--port', String(ports.frontend), '--strictPort', '--outDir', outDir], {}, frontend);
  const base = origin(ports.gateway);
  const gatewayEnv = { NODE_ENV: 'production', GATEWAY_AUTH_MODE: 'enforce', GATEWAY_CLOUD_RUN_AUTH: 'never', GATEWAY_CORS_ALLOWED_ORIGINS: base,
    FRONTEND_UPSTREAM: origin(ports.frontend), IDENTITY_UPSTREAM: origin(ports.identity) };
  for (const domain of ['IDENTITY', 'TENANT_SCHOOL', 'STUDENT', 'ATTENDANCE', 'FEE', 'CATALOG']) {
    gatewayEnv[domain + '_SERVICE_TOKEN'] = serviceToken;
    if (domain !== 'IDENTITY') gatewayEnv[domain + '_UPSTREAM'] = origin(ports['school-core']);
  }
  for (const domain of ['WORKFLOW', 'FIREFIGHTING', 'REPORTING', 'BILLING', 'AUDIT', 'NOTIFICATION']) {
    gatewayEnv[domain + '_SERVICE_TOKEN'] = serviceToken;
    gatewayEnv[domain + '_UPSTREAM'] = origin(0);
  }
  if (withAudit) gatewayEnv.AUDIT_UPSTREAM = origin(ports.platform);
  start('gateway', process.execPath, ['-e', "require('./server.js').server.listen(Number(process.argv[1]),'127.0.0.1')", String(ports.gateway)],
    gatewayEnv, path.join(repo, 'services/api-gateway'));
  await until('gateway and frontend', () => healthy(base + '/login'));

  browser = await chromium.launch({ handleSIGINT: false, handleSIGTERM: false,
    args: ['--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1'] });
  stop.signal.throwIfAborted();
  const { page } = await signIn(browser, base, email, adminPassword);
  await page.goto(base + '/zones');
  await page.getByRole('button', { name: 'New zone' }).click();
  const form = page.locator('form').filter({ has: page.getByRole('heading', { name: 'Create zone' }) });
  await form.getByPlaceholder('Name', { exact: true }).fill(zoneName);
  await form.getByPlaceholder('Code', { exact: true }).fill(zoneCode);
  await form.getByPlaceholder('City', { exact: true }).fill('Fixture City');
  const [response] = await Promise.all([
    page.waitForResponse(res => res.url() === base + '/api/v1/zones' && res.request().method() === 'POST'),
    form.getByRole('button', { name: 'Create zone' }).click(),
  ]);
  assert.ok(response.ok(), 'Create zone returned HTTP ' + response.status());
  const row = await response.json();
  await expect(page.getByRole('cell', { name: zoneCode, exact: true })).toBeVisible();
  const [refreshed] = await Promise.all([
    page.waitForResponse(res => res.url() === base + '/api/v1/zones' && res.request().method() === 'GET'),
    page.reload(),
  ]);
  assert.equal(refreshed.status(), 200, 'Reload must fetch the zone list');
  assert.ok((await refreshed.json()).some(zone => zone.id === row.id && zone.code === zoneCode));
  await expect(page.getByRole('cell', { name: zoneCode, exact: true })).toBeVisible();
  const persisted = JSON.parse(sql(`SELECT json_build_object('id', id, 'name', name, 'city', city, 'active', active) FROM tenant_school.zones WHERE code='${zoneCode}'`));
  assert.deepEqual(persisted, { id: row.id, name: zoneName, city: 'Fixture City', active: true });
  console.log('PASS: real login 200, zone POST ' + response.status() + ', reload GET 200, row visible, SQL matched id/name/city/active.');
  const school = await verifyTenantReads(page, refreshed.request());
  if (withAudit) {
    const { verifyAuditEvents } = await import('./verify-local-audit-events.mjs');
    await verifyAuditEvents({ sql, school, runId, signIn: (email, password) => signIn(browser, base, email, password) });
  }
} catch (error) {
  if (!stop.signal.aborted) throw error;
} finally {
  try {
    if (browser) await browser.close();
  } finally {
    for (const { proc } of processes) if (proc.pid && proc.exitCode == null) proc.kill();
    await Promise.all(processes.map(p => p.closed));
    try {
      if (containerId) docker(['rm', '-f', containerId]);
    } finally {
      if (path.dirname(temp) === path.resolve(tmpdir()) && path.basename(temp).startsWith('ims-browser-zone-')) await rm(temp, { recursive: true, force: true });
    }
  }
}
