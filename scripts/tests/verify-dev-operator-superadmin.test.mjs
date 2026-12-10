import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { hostname, tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';
import { Api, Journal } from '../run-dev-workflow-acceptance.mjs';

const run = 'role-20261210-a1';
function fixture({ wrongDenial = false, foreign = false, logoutFails = false } = {}) {
  const calls = []; let user;
  const journal = { data: { operations: {}, results: {}, attempts: 1 }, save() {},
    result(name, value) { this.data.results[name] = value; },
    async mutate(name, { intent, send, prove, reconcile }) {
      if (this.data.operations[name]?.proof) return this.data.operations[name].proof;
      const recovered = reconcile ? await reconcile() : null;
      const proof = recovered || await prove(await send());
      this.data.operations[name] = { intent, proof }; return proof;
    } };
  const root = { journal, async request(method, path, body) {
    calls.push({ actor: 'operator-admin', method, path });
    if (method === 'POST' && path === '/users/provisioning/platform/operator-superadmin') {
      user = { id: 42, email: body.email, fullName: body.fullName, role: 'OPERATOR_SUPERADMIN', active: true, branchId: null, zoneId: null };
      return { status: 201, data: { ...user, userId: user.id } };
    }
    if (path === '/rbac/users/42/roles/platform') { user.role = body.role; return { status: 200, data: {} }; }
    if (path === '/users/42/disable') { user.active = false; return { status: 204 }; }
    return { status: path.endsWith('/password-reset') ? 204 : 200, data: {} };
  }, async get(path) {
    calls.push({ actor: 'operator-admin', method: 'GET', path });
    if (path.startsWith('/users?')) {
      const candidate = foreign ? { id: 3, email: `operator-${run}@synthetic.invalid`, fullName: 'Someone else', role: 'SUPERADMIN', active: true } : user;
      return candidate && path.includes('role=' + candidate.role + '&') ? [candidate] : [];
    }
    if (path === '/users/42') return { ...user };
    return [];
  } };
  const session = { loggedIn: false,
    async login(_email, password, role) { assert.equal(role, 'SUPERADMIN'); assert.ok(password.length >= 12); this.loggedIn = true; },
    async logout() { if (logoutFails) throw new Error('FIXTURE_LOGOUT_FAILED'); this.loggedIn = false; return true; },
    async request(method, path) {
      calls.push({ actor: 'superadmin', method, path });
      const allowed = path === '/catalog/orders/page?size=1' || path === '/workflows/item-orders?limit=1' || path === '/sa/schools';
      return { status: allowed || wrongDenial ? 200 : 403, data: path === '/sa/schools' ? [{ id: 1, name: 'Demo', city: 'City' }] : {} };
    } };
  return { root, journal, session, calls, get user() { return user; } };
}

test('hosted role verification closes only its owned fixture and keeps credentials out of evidence', async () => {
  const { verifyRoleSplit } = await import('../verify-dev-operator-superadmin.mjs');
  const f = fixture();
  await verifyRoleSplit(f.root, f.journal, run, { createSession: () => f.session, temporaryPassword: 'TEST-EPHEMERAL-DO-NOT-SAVE' });
  assert.equal(f.user.active, false);
  assert.equal(f.session.loggedIn, false);
  assert.equal(f.journal.data.results.roleSplit.passed, true);
  assert.equal(JSON.stringify(f.journal.data).includes('TEST-EPHEMERAL-DO-NOT-SAVE'), false);
  assert.equal(f.calls.filter(x => x.path === '/users/provisioning/platform/operator-superadmin').length, 1);
});

test('an unexpected allowed API fails verification and still disables the synthetic principal', async () => {
  const { verifyRoleSplit } = await import('../verify-dev-operator-superadmin.mjs');
  const f = fixture({ wrongDenial: true });
  await assert.rejects(verifyRoleSplit(f.root, f.journal, run, { createSession: () => f.session }), /SUPERADMIN_BOUNDARY/);
  assert.equal(f.user.active, false);
  assert.equal(f.session.loggedIn, false);
});

test('an existing unowned email stops before any account mutation', async () => {
  const { verifyRoleSplit } = await import('../verify-dev-operator-superadmin.mjs');
  const f = fixture({ foreign: true });
  await assert.rejects(verifyRoleSplit(f.root, f.journal, run, { createSession: () => f.session }), /ROLE_FIXTURE_ALREADY_EXISTS/);
  assert.equal(f.calls.filter(x => x.method !== 'GET').length, 0);
});

test('logout failure still closes the owned account and records that logout was unconfirmed', async () => {
  const { verifyRoleSplit } = await import('../verify-dev-operator-superadmin.mjs');
  const f = fixture({ logoutFails: true });
  await assert.rejects(verifyRoleSplit(f.root, f.journal, run, { createSession: () => f.session }), /FIXTURE_LOGOUT_FAILED/);
  assert.equal(f.user.active, false);
  assert.equal(f.journal.data.results.cleanup.fixtureLogoutConfirmed, false);
});

test('notebook evidence correlates aliases, owner, source pages/books and the computed cards', async () => {
  const { verifyKnownNotebook } = await import('../verify-dev-operator-superadmin.mjs');
  const journal = fixture().journal;
  const summary = { orderId: 'CK-1025', schoolId: 1, orderNumber: 'NB-LDS_BEN-2612100013', orderedCount: 80,
    quantities: { total: 80 }, lines: [{ lineNo: 1, bookCount: 80, pageCount: 198, selections: { SIZE: { code: 'LONG' }, RULING: { code: 'PLAIN' } } }],
    titleCards: { counts: { long: 80 }, rows: [{ type: 'LONG', notebooks: 80, sheets: 23 }] } };
  const api = { async get(path) {
    if (path.endsWith('/form')) return { order: { id: 'CK-1025', schoolId: 1 }, lines: [{ lineNo: 1,
      bookCount: 80, pageCount: 198, optionSelections: { SIZE: { code: 'LONG' }, RULING: { code: 'PLAIN' } } }] };
    if (path.endsWith('/tracker-summary')) return summary;
    if (path.includes('/by-number/')) return { id: 'CK-1025', orderNumber: summary.orderNumber };
    return { schoolId: 1, notes: 'Synthetic acceptance feature-20261210-a1 NOTEBOOKS' };
  } };
  await verifyKnownNotebook(api, journal);
  assert.equal(journal.data.results.notebook.orderedBooks, 80);
  summary.lines[0].pageCount = 40;
  await assert.rejects(verifyKnownNotebook(api, journal), /NOTEBOOK_SOURCE_LINE/);
  summary.lines[0].pageCount = 198;
  summary.titleCards.rows[0].notebooks = 70;
  await assert.rejects(verifyKnownNotebook(api, journal), /NOTEBOOK_TITLE_CARD_SOURCE_MISMATCH/);
  summary.orderId = 'CK-OTHER';
  await assert.rejects(verifyKnownNotebook(api, journal), /NOTEBOOK_SUMMARY_LINEAGE/);
});

function durable(t) {
  const directory = mkdtempSync(join(tmpdir(), 'role-review-'));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const path = join(directory, run + '.json');
  return { directory, path, journal: new Journal(path, run) };
}

test('create lost at business limit is reconciled, and a lost disable response is read back under cleanup reserve', async t => {
  const { verifyRoleSplit } = await import('../verify-dev-operator-superadmin.mjs');
  const { path, journal } = durable(t);
  let user, disables = 0, creates = 0;
  Object.assign(journal, { deadline: Date.now() + 10000, requestCount: 0, fetchImpl: async (url, init) => {
    const target = new URL(url), route = target.pathname.slice('/api/v1'.length);
    if (route === '/users') {
      assert.ok(['SUPERADMIN', 'OPERATOR_SUPERADMIN'].includes(target.searchParams.get('role')));
      return Response.json(user && target.searchParams.get('role') === user.role ? [user] : []);
    }
    if (route === '/users/provisioning/platform/operator-superadmin') {
      creates++;
      const body = JSON.parse(init.body);
      const persisted = JSON.parse(readFileSync(path));
      assert.equal(persisted.operations.fixture.state, 'uncertain');
      assert.match(body.fullName, /[a-f0-9]{32}/);
      user = { id: 44, fullName: body.fullName, email: body.email, role: 'OPERATOR_SUPERADMIN', active: true };
      journal.deadline = Date.now() - 1000; journal.requestCount = 145;
      throw Error('lost after commit');
    }
    if (route === '/users/44/disable') { disables++; user.active = false; throw Error('lost after commit'); }
    if (route === '/users/44') return Response.json(user);
    return Response.json({});
  } });
  const root = new Api(journal, 'TEST');
  await assert.rejects(verifyRoleSplit(root, journal, run), /HTTP_RESULT_UNCONFIRMED/);
  assert.equal(creates, 1); assert.equal(disables, 1);
  assert.equal(journal.data.results.cleanup.fixtureDisabled, true);
  assert.ok(journal.requestCount > 145 && journal.requestCount < 160);
});

test('fresh provision refuses even an exactly matching pre-existing identity', async t => {
  const { verifyRoleSplit } = await import('../verify-dev-operator-superadmin.mjs');
  const { journal } = durable(t);
  const f = fixture();
  f.root.get = async path => path.includes('role=SUPERADMIN&') || !path.includes('role=') ? [{
    id: 42, role: 'SUPERADMIN', fullName: 'Synthetic role acceptance ' + run + (journal.data.fixtureNonce ? ' ' + journal.data.fixtureNonce : ''),
    email: 'operator-' + run + '@synthetic.invalid', active: true }] : [];
  await assert.rejects(verifyRoleSplit(f.root, journal, run, { createSession: () => f.session }), /ROLE_FIXTURE_ALREADY_EXISTS/);
  assert.equal(f.calls.filter(x => x.method !== 'GET').length, 0);
  assert.equal(journal.data.operations.fixture, undefined);
});

test('fresh provision reserves room for recovery in the platform role listing', async t => {
  const { verifyRoleSplit } = await import('../verify-dev-operator-superadmin.mjs');
  const { journal } = durable(t);
  const f = fixture();
  f.root.get = async path => path.includes('role=OPERATOR_SUPERADMIN&') ? Array.from({length: 499}, () => ({})) : [];
  await assert.rejects(verifyRoleSplit(f.root, journal, run, { createSession: () => f.session }), /ROLE_DIRECTORY_NOT_BOUNDED/);
  assert.equal(journal.data.operations.fixture, undefined);
  assert.equal(f.calls.filter(x => x.method !== 'GET').length, 0);
});

test('cleanup-only bypasses exhausted business attempts and never provisions or resets', async t => {
  const { runRoleAcceptance } = await import('../verify-dev-operator-superadmin.mjs');
  const { directory, journal } = durable(t);
  journal.data.attempts = 3;
  journal.data.fixtureNonce = 'a'.repeat(32);
  const fullName = 'Synthetic role acceptance ' + run + ' ' + journal.data.fixtureNonce;
  const email = 'operator-' + run + '@synthetic.invalid';
  const intent = { method: 'POST', endpoint: '/users/provisioning/platform/operator-superadmin', email, fullName };
  await assert.rejects(journal.mutate('fixture', { intent, send() { throw Error('lost'); } }));
  const f = fixture(); let active = true;
  const user = () => ({ id: 42, email, fullName, active, role: 'OPERATOR_SUPERADMIN' });
  f.root.get = async path => path.startsWith('/users?') ? path.includes('role=OPERATOR_SUPERADMIN&') ? [user()] : [] : user();
  f.root.request = async (method, path) => { assert.equal(path, '/users/42/disable'); assert.equal(method, 'POST'); active = false; return { status: 204 }; };
  const result = await runRoleAcceptance(run, { directory, cleanupOnly: true, withSchool: fn => fn(f.root) });
  assert.equal(result.cleanup.fixtureDisabled, true); assert.equal(active, false);
  assert.equal(result.cleanup.fixtureLogoutConfirmed, null);
  const f2 = fixture(); f2.root.get = async () => [];
  await assert.rejects(runRoleAcceptance(run, { directory, cleanupOnly: true, withSchool: fn => fn(f2.root) }), /ROLE_UNCERTAIN_CREATE_NOT_FOUND/);
  assert.equal(f2.calls.filter(x => x.method !== 'GET').length, 0);
});

test('local run lock refuses a live peer, ignores verified dead process and refuses foreign host', async t => {
  const { acquireRoleLock } = await import('../verify-dev-operator-superadmin.mjs');
  const { path } = durable(t);
  const release = acquireRoleLock(path);
  assert.throws(() => acquireRoleLock(path), /ROLE_RUN_LOCKED/); release();
  const dead = spawnSync(process.execPath, ['-e', ''], { windowsHide: true });
  const key = Buffer.from(hostname()).toString('hex');
  writeFileSync(path + '.lock.' + key + '.' + dead.pid + '.' + 'a'.repeat(32), '');
  acquireRoleLock(path)();
  writeFileSync(path + '.lock.' + Buffer.from(hostname() + '-other').toString('hex') + '.12.' + 'a'.repeat(32), '');
  assert.throws(() => acquireRoleLock(path), /ROLE_RUN_LOCK/);
});
