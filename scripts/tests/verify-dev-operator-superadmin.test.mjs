import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { hostname, tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawnSync } from 'node:child_process';
import { Journal } from '../run-dev-workflow-acceptance.mjs';
import { verifyRoleSplit, runRoleAcceptance } from '../verify-dev-operator-superadmin.mjs';
const run = 'role-20261211-a1';
function durable(t) {
  const directory = mkdtempSync(join(tmpdir(), 'role-review-'));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const path = join(directory, run + '.json');
  return { directory, path, journal: new Journal(path, run) };
}
function fixture(t, { createStatus = 201, wrongDenial = false, lostCreate = false,
  lostDisable = false, logoutFails = false, wrongOwner = false } = {}) {
  const { directory, path, journal } = durable(t);
  const calls = []; let user;
  const root = { journal, async request(method, endpoint, body) {
    calls.push({ actor: 'SUPERADMIN', method, path: endpoint });
    if (endpoint === '/users/provisioning/platform/operator-superadmin') {
      assert.equal(JSON.parse(readFileSync(path)).operations.fixture.state, 'uncertain');
      if (createStatus >= 400) return { status: createStatus };
      user = { id: 42, email: body.email, fullName: body.fullName, role: 'OPERATOR_SUPERADMIN', active: true };
      if (lostCreate) { journal.cleanupMode = false; throw Error('HTTP_RESULT_UNCONFIRMED'); }
      return { status: 201, data: { ...user, userId: 42 } };
    }
    const allowed = ['/catalog/orders/page?size=1', '/workflows/item-orders?limit=1', '/sa/schools'].includes(endpoint);
    return { status: allowed || wrongDenial ? 200 : 403, data: endpoint === '/sa/schools' ? [{id:1,name:'Local Demo School',city:'City'}] : {} };
  } };
  const session = { loggedIn: false,
    async login(email, password, role) {
      assert.equal(email, user.email); assert.equal(role, 'OPERATOR_SUPERADMIN'); assert.ok(password.length >= 12);
      this.loggedIn = true;
      return { ...user, userId: 42, fullName: wrongOwner ? 'Foreign name' : user.fullName };
    },
    async get(endpoint) { calls.push({actor:'OPERATOR_SUPERADMIN',method:'GET',path:endpoint}); assert.equal(endpoint, '/users/42'); return {...user}; },
    async request(method, endpoint) {
      calls.push({ actor:'OPERATOR_SUPERADMIN',method,path:endpoint });
      if (endpoint === '/users/42/disable') { user.active=false; if(lostDisable) throw Error('HTTP_RESULT_UNCONFIRMED'); return {status:204}; }
      if (endpoint === '/auth/login') return {status:user.active ? 200 : 401};
      if (endpoint.startsWith('/rbac/') || endpoint === '/users/provisioning/platform/operator-superadmin') return {status:403};
      return {status:200};
    },
    async logout() { if(logoutFails) throw Error('FIXTURE_LOGOUT_FAILED'); this.loggedIn=false; return true; }
  };
  let sessions=0;
  const options = { creatorId:1, createSession:() => ++sessions===1 ? session : {...session,loggedIn:false}, temporaryPassword:'TEST-ephemeral-A9!do-not-save' };
  return { directory,path,journal,root,session,options,calls,get user(){return user;} };
}

test('Superadmin creates an independent Operator Superadmin without any role conversion or password reset', async t => {
  const f=fixture(t); await verifyRoleSplit(f.root,f.journal,run,f.options);
  assert.equal(f.user.role,'OPERATOR_SUPERADMIN'); assert.equal(f.user.active,false);
  assert.equal(f.session.loggedIn,false); assert.equal(f.journal.data.results.roleSplit.separateAccounts,true);
  assert.equal(JSON.stringify(f.journal.data).includes(f.options.temporaryPassword),false);
  assert.equal(f.calls.filter(c=>c.actor==='SUPERADMIN'&&c.path==='/users/provisioning/platform/operator-superadmin').length,1);
  assert.equal(f.calls.filter(c=>c.path.includes('password-reset')).length,0);
  assert.equal(f.calls.filter(c=>c.actor==='SUPERADMIN'&&c.path.startsWith('/rbac/')).length,0);
});
test('root boundary failure stops before creating an account', async t=>{
  const f=fixture(t,{wrongDenial:true});
  await assert.rejects(verifyRoleSplit(f.root,f.journal,run,f.options),/SUPERADMIN_BOUNDARY/);
  assert.equal(f.user,undefined);
});
for(const createStatus of [403,409]) test('a refused create never signs in or mutates a foreign account '+createStatus,async t=>{
  const f=fixture(t,{createStatus}); await assert.rejects(verifyRoleSplit(f.root,f.journal,run,f.options),/ROLE_HTTP/);
  assert.equal(f.session.loggedIn,false); assert.equal(f.journal.data.operations.fixture.state,'refused');
  assert.equal(f.calls.some(c=>c.path.endsWith('/disable')),false);
});
test('lost create is reconciled with the in-memory unique password and exact nonce, without another create',async t=>{
  const f=fixture(t,{lostCreate:true}); await assert.rejects(verifyRoleSplit(f.root,f.journal,run,f.options),/HTTP_RESULT_UNCONFIRMED/);
  assert.equal(f.user.active,false); assert.equal(f.journal.data.results.cleanup.fixtureDisabled,true);
  assert.equal(f.calls.filter(c=>c.path==='/users/provisioning/platform/operator-superadmin').length,1);
});
test('lost disable response is proved by a fresh rejected login',async t=>{
  const f=fixture(t,{lostDisable:true}); await verifyRoleSplit(f.root,f.journal,run,f.options);
  assert.equal(f.journal.data.results.cleanup.fixtureDisabled,true);
});
test('failed logout is reported after disabling the owned fixture',async t=>{
  const f=fixture(t,{logoutFails:true}); await assert.rejects(verifyRoleSplit(f.root,f.journal,run,f.options),/FIXTURE_LOGOUT_FAILED/);
  assert.equal(f.user.active,false); assert.equal(f.journal.data.results.cleanup.fixtureLogoutConfirmed,false);
});
test('unexpected principal never authorizes a directory mutation',async t=>{
  const f=fixture(t,{wrongOwner:true}); await assert.rejects(verifyRoleSplit(f.root,f.journal,run,f.options),/UNOWNED_ROLE_FIXTURE/);
  assert.equal(f.calls.some(c=>c.path.endsWith('/disable')),false);
});
test('interrupted run requires cleanup-only recovery rather than credential reset or business replay',async t=>{
  const f=fixture(t); f.journal.data.roleScenario='SEPARATE_PLATFORM_ACCOUNTS';
  f.journal.data.operations.fixture={state:'uncertain'}; f.journal.save();
  await assert.rejects(runRoleAcceptance(run,{directory:f.directory,withSuperadmin:()=>{throw Error('NO_NETWORK');}}),/OWNED_FIXTURE_RECOVERY_REQUIRED/);
});
test('legacy completed evidence cannot satisfy the corrected account model',async t=>{
  const f=fixture(t); f.journal.data.results={cleanup:{fixtureDisabled:true},roleSplit:{passed:true}};f.journal.save();
  await assert.rejects(runRoleAcceptance(run,{directory:f.directory}),/LEGACY_ROLE_JOURNAL_REQUIRES_NEW_RUN_ID/);
});
test('cleanup-only uses exact recorded nonce and bounded operator directory without creating or resetting',async t=>{
  const f=fixture(t); await verifyRoleSplit(f.root,f.journal,run,f.options);
  let active=true;
  const recovery={journal:f.journal,async get(endpoint){assert.equal(endpoint,'/users/42');return {...f.user,active};},
    async request(method,endpoint){assert.equal(method,'POST');assert.equal(endpoint,'/users/42/disable');active=false;return {status:204};}};
  const result=await runRoleAcceptance(run,{directory:f.directory,cleanupOnly:true,withSchool:fn=>fn(recovery)});
  assert.equal(result.cleanup.fixtureDisabled,true);assert.equal(active,false);
});

test('notebook evidence correlates aliases, owner, source pages/books and the computed cards', async () => {
  const { verifyKnownNotebook } = await import('../verify-dev-operator-superadmin.mjs');
  const journal = {data:{results:{}},result(name,value){this.data.results[name]=value;}};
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
