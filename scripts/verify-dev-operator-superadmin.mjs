import { randomBytes } from 'node:crypto';
import { mkdirSync, readdirSync, writeFileSync, unlinkSync, existsSync } from 'node:fs';
import { resolve, dirname, basename } from 'node:path';
import { hostname } from 'node:os';
import { isDeepStrictEqual } from 'node:util';
import { pathToFileURL } from 'node:url';
import { Api, Journal, check, withDevDemoSchool, withDevSuperadmin } from './run-dev-workflow-acceptance.mjs';

const successful = response => check(response.status >= 200 && response.status < 300, 'ROLE_HTTP_' + response.status);
const reads = ['/zones', '/student-photo-imports/context', '/students/export/context',
  '/workflows/vendors', '/workflows/settings/internal-approval-group', '/billing/sa/invoices'];
const denied = [['GET', '/schools'], ['GET', '/zones'], ['GET', '/student-photo-imports/context'],
  ['GET', '/students/export/context'], ['GET', '/billing/sa/invoices'],
  ['GET', '/reporting/vendor-dues?schoolId=1'], ['GET', '/workflows/settings/internal-approval-group'],
  ['GET', '/workflows/school-whatsapp-groups/1'], ['GET', '/workflows/time-slots/1'],
  ['POST', '/workflows/vendors'], ['POST', '/catalog/orders'],
  ['PUT', '/workflows/item-orders/templates/NOTEBOOK_ORDER_TRACKER/steps/5/sla']];

const SCENARIO = 'SEPARATE_PLATFORM_ACCOUNTS';
function scenario(journal) {
  if (!journal.data.roleScenario) {
    check(Object.keys(journal.data.operations).length === 0 && Object.keys(journal.data.results).length === 0,
      'LEGACY_ROLE_JOURNAL_REQUIRES_NEW_RUN_ID');
    journal.data.roleScenario = SCENARIO; journal.save();
  }
  check(journal.data.roleScenario === SCENARIO, 'LEGACY_ROLE_JOURNAL_REQUIRES_NEW_RUN_ID');
}
function fixtureIdentity(journal, run) {
  check(/^role-[0-9]{8}-[a-z0-9]{2,12}$/.test(run || ''), 'ROLE_RUN_ID_REQUIRED');
  if (!journal.data.fixtureNonce) {
    check(!journal.data.operations.fixture, 'ROLE_FIXTURE_OWNERSHIP_MARKER_MISSING');
    journal.data.fixtureNonce = randomBytes(16).toString('hex'); journal.save();
  }
  check(/^[0-9a-f]{32}$/.test(journal.data.fixtureNonce), 'ROLE_FIXTURE_OWNERSHIP_MARKER_INVALID');
  const email = `operator-${run}@synthetic.invalid`;
  const fullName = 'Synthetic role acceptance ' + run + ' ' + journal.data.fixtureNonce;
  const intent = { method:'POST', endpoint:'/users/provisioning/platform/operator-superadmin', email, fullName };
  const owned = user => {
    check(user && Number.isSafeInteger(user.id) && user.id > 1 && user.email === email && user.fullName === fullName
      && !user.branchId && !user.zoneId && user.role === 'OPERATOR_SUPERADMIN', 'UNOWNED_ROLE_FIXTURE');
    return user;
  };
  return { email, fullName, intent, owned };
}
async function closeOwned(journal, session, fixture, { temporaryPassword, createSession, scope, creatorId }) {
  const operation = journal.data.operations.fixture;
  if (!operation || operation.state === 'refused') return;
  check(isDeepStrictEqual(operation.intent,fixture.intent), 'JOURNAL_INTENT_CHANGED');
  scope.cleanupMode = true;
  try {
    // An in-memory password can reconcile this process's lost create response. Never reset it.
    const principal = await session.login(fixture.email, temporaryPassword, 'OPERATOR_SUPERADMIN');
    const id = fixture.owned({...principal,id:principal.userId}).id;
    check(id !== creatorId && (!operation.proof?.id || operation.proof.id === id), 'UNOWNED_ROLE_FIXTURE');
    // The login above supersedes an existing fixture session only for this verification client;
    // do not lose its first refresh cookie. Callers log it out before entering cleanup.
    operation.proof = {id}; operation.state='confirmed'; journal.save();
    const user = fixture.owned(await session.get('/users/'+id));
    check(user.id === id && typeof user.active === 'boolean', 'UNOWNED_ROLE_FIXTURE');
    if(user.active) {
      try { successful(await session.request('POST',`/users/${id}/disable`,{})); }
      catch(error) { if(error.message !== 'HTTP_RESULT_UNCONFIRMED') throw error; }
    }
    const probe = createSession(scope);
    try {
      const response = await probe.request('POST','/auth/login',{email:fixture.email,password:temporaryPassword});
      probe.token = response.data?.accessToken || '';
      check(response.status === 401, 'ROLE_FIXTURE_DISABLE_UNCONFIRMED');
    } finally { if(probe.loggedIn) await probe.logout(); }
    journal.result('cleanup',{fixtureUserId:id,fixtureDisabled:true,fixtureLogoutConfirmed:false});
  } finally {
    if(session.loggedIn) {
      try {
        check(await session.logout() === true,'FIXTURE_LOGOUT_UNCONFIRMED');
        if(journal.data.results.cleanup) journal.result('cleanup',{...journal.data.results.cleanup,fixtureLogoutConfirmed:true});
      } catch(error) {
        if(journal.data.results.cleanup) journal.result('cleanup',{...journal.data.results.cleanup,fixtureLogoutConfirmed:false});
        throw error;
      }
    }
  }
}
async function recoverOwned(journal, operator, fixture) {
  operator.journal.cleanupMode = true;
  const operation = journal.data.operations.fixture;
  check(operation && operation.state !== 'refused','ROLE_CLEANUP_HAS_NO_PROVISION_INTENT');
  check(isDeepStrictEqual(operation.intent,fixture.intent),'JOURNAL_INTENT_CHANGED');
  let id=operation.proof?.id;
  if(!id) {
    const users=await operator.get('/users?role=OPERATOR_SUPERADMIN&limit=500');
    check(Array.isArray(users) && users.length < 500,'ROLE_DIRECTORY_NOT_BOUNDED');
    const matches=users.filter(user=>user.email===fixture.email);
    check(matches.length===1,'ROLE_UNCERTAIN_CREATE_NOT_FOUND'); id=fixture.owned(matches[0]).id;
  }
  const read=async()=>{const user=fixture.owned(await operator.get('/users/'+id));check(user.id===id,'UNOWNED_ROLE_FIXTURE');return user;};
  const user=await read();check(typeof user.active==='boolean','ROLE_FIXTURE_ACTIVITY_UNKNOWN');
  if(user.active) {
    try { successful(await operator.request('POST',`/users/${id}/disable`,{})); }
    catch(error) {if(error.message!=='HTTP_RESULT_UNCONFIRMED')throw error;}
  }
  check((await read()).active===false,'ROLE_FIXTURE_DISABLE_UNCONFIRMED');
  journal.result('cleanup',{fixtureUserId:id,fixtureDisabled:true,fixtureLogoutConfirmed:null});
}

/** Fixed dev destination; ephemeral fixture secret is never persisted or reused as root credentials. */
export async function verifyRoleSplit(root,journal,run,{
  createSession=scope=>new Api(scope,'OPERATOR_SUPERADMIN'),
  temporaryPassword=randomBytes(24).toString('base64url')+'aA9!',creatorId=1,
}={}) {
  scenario(journal);
  check(!journal.data.operations.fixture,'OWNED_FIXTURE_RECOVERY_REQUIRED');
  const fixture=fixtureIdentity(journal,run), session=createSession(root.journal);
  let originalLogout=true;
  try {
    for(const path of ['/catalog/orders/page?size=1','/workflows/item-orders?limit=1','/sa/schools']) {
      const response=await root.request('GET',path);successful(response);
      if(path==='/sa/schools') check(Array.isArray(response.data) && response.data.some(school=>school.id===1&&school.name==='Local Demo School')
        && response.data.every(school=>Object.keys(school).every(key=>['id','name','city'].includes(key))),'ORDER_LOOKUP_EXPOSES_ADMIN_DATA');
    }
    for(const [method,path] of denied) {
      const response=await root.request(method,path,method==='GET'?undefined:{});
      check(response.status===403,'SUPERADMIN_BOUNDARY_HTTP_'+response.status);
    }
    const provisioned=await journal.mutate('fixture',{
      intent:fixture.intent,
      send:async()=>{
        const response=await root.request('POST',fixture.intent.endpoint,{email:fixture.email,fullName:fixture.fullName,
          temporaryPassword,reason:'Synthetic separate-account acceptance '+run});
        if(response.status>=400&&response.status<500) {journal.data.operations.fixture.state='refused';journal.save();}
        return response;
      },
      prove:response=>{successful(response);return {id:fixture.owned({...response.data,id:response.data?.userId}).id};},
    });
    const principal=await session.login(fixture.email,temporaryPassword,'OPERATOR_SUPERADMIN');
    const user=fixture.owned({...principal,id:principal.userId});
    check(user.id===provisioned.id && user.id!==creatorId,'UNOWNED_ROLE_FIXTURE');
    for(const path of reads)successful(await session.request('GET',path));
    // Empty body / same assigned role exercise the gates without risking a peer or a role change if broken.
    check((await session.request('POST',fixture.intent.endpoint,{})).status===403,'OPERATOR_PEER_CREATION_ALLOWED');
    check((await session.request('POST',`/rbac/users/${user.id}/roles/platform`,{role:'OPERATOR_SUPERADMIN'})).status===403,'OPERATOR_RESERVED_ROLE_MUTATION_ALLOWED');
    successful(await root.request('GET','/catalog/orders/page?size=1'));
    journal.result('roleSplit',{passed:true,separateAccounts:true,creatorId,fixtureUserId:user.id,operatorAdminReads:reads.length,
      retainedSuperadminReads:3,removedSuperadminRequestsDenied:denied.length,schoolLookupMinimal:true,operatorPeerCreationDenied:true,
      reservedRoleMutationDenied:true,creatorSessionRetained:true});
  } finally {
    // Revoke the original fixture session before using a fresh login for cleanup.
    try {if(session.loggedIn){originalLogout=false;check(await session.logout()===true,'FIXTURE_LOGOUT_UNCONFIRMED');originalLogout=true;}}
    finally {
      await closeOwned(journal,session,fixture,{temporaryPassword,createSession,scope:root.journal,creatorId});
      if(!originalLogout && journal.data.results.cleanup)journal.result('cleanup',{...journal.data.results.cleanup,fixtureLogoutConfirmed:false});
    }
  }
}

export async function verifyKnownNotebook(api, journal) {
  const order = await api.get('/supply/orders/CK-1025');
  check(order.schoolId === 1 && order.notes === 'Synthetic acceptance feature-20261210-a1 NOTEBOOKS', 'NOTEBOOK_FIXTURE_OWNERSHIP');
  for (const number of ['NB-LDS_BEN-26-12-10-0013', 'NB-LDS_BEN-2612100013']) {
    const lookup = await api.get('/catalog/orders/by-number/' + encodeURIComponent(number));
    check(lookup.id === 'CK-1025' && lookup.orderNumber === 'NB-LDS_BEN-2612100013', 'NOTEBOOK_NUMBER_ALIAS_MISMATCH');
  }
  const summary = await api.get('/supply/orders/CK-1025/tracker-summary');
  check(summary.orderId === 'CK-1025' && summary.schoolId === 1 && summary.orderNumber === 'NB-LDS_BEN-2612100013', 'NOTEBOOK_SUMMARY_LINEAGE');
  const form = await api.get('/supply/orders/CK-1025/form');
  check(form.order?.id === summary.orderId && form.order.schoolId === summary.schoolId, 'NOTEBOOK_FORM_LINEAGE');
  check(Array.isArray(form.lines) && Array.isArray(summary.lines) && form.lines.length > 0
    && form.lines.length === summary.lines.length, 'NOTEBOOK_SOURCE_LINES_MISSING');
  const remaining = new Map(form.lines.map(line => [line.lineNo, line]));
  for (const line of summary.lines) {
    const placed = remaining.get(line.lineNo);
    check(placed && Number.isSafeInteger(line.lineNo) && Number.isSafeInteger(line.bookCount) && line.bookCount > 0
      && Number.isSafeInteger(line.pageCount) && line.pageCount > 0 && line.bookCount === placed.bookCount
      && line.pageCount === placed.pageCount && placed.optionSelections?.SIZE && placed.optionSelections?.RULING
      && isDeepStrictEqual(line.selections, placed.optionSelections), 'NOTEBOOK_SOURCE_LINE_MISMATCH');
    remaining.delete(line.lineNo);
  }
  const total = summary.lines.reduce((sum, line) => sum + line.bookCount, 0);
  check(total === summary.orderedCount && total === summary.quantities.total, 'NOTEBOOK_TOTAL_MISMATCH');
  const longBooks = summary.lines.filter(line => (line.selections?.SIZE?.code ?? line.selections?.SIZE) === 'LONG')
    .reduce((sum, line) => sum + line.bookCount, 0);
  const longCards = summary.titleCards?.rows.find(row => row.type === 'LONG');
  check(longBooks > 0 && summary.titleCards.counts.long === longBooks && longCards?.notebooks === longBooks
    && longCards.sheets === Math.ceil(longBooks / 8) + 13, 'NOTEBOOK_TITLE_CARD_SOURCE_MISMATCH');
  journal.result('notebook', { id: 'CK-1025', compactNumber: 'NB-LDS_BEN-2612100013', aliasesResolve: true,
    sourceLines: summary.lines.length, orderedBooks: total, sourcePagesPresent: true });
}

// Each contender publishes its identity atomically in the filename before looking for peers.
// Only the contender removes its own file. A dead owner therefore cannot race an unlock of a new one.
export function acquireRoleLock(path) {
  const prefix = basename(path) + '.lock';
  const host = Buffer.from(hostname()).toString('hex');
  const own = prefix + '.' + host + '.' + process.pid + '.' + randomBytes(16).toString('hex');
  const file = resolve(dirname(path), own);
  writeFileSync(file, '', { flag: 'wx', mode: 0o600 });
  const release = () => unlinkSync(file);
  try {
    for (const entry of readdirSync(dirname(path))) {
      if (entry === own || (entry !== prefix && !entry.startsWith(prefix + '.'))) continue;
      const match = /^\.([a-f0-9]+)\.([1-9][0-9]*)\.[a-f0-9]{32}$/.exec(entry.slice(prefix.length));
      check(match && match[1] === host, 'ROLE_RUN_LOCK_OWNER_UNKNOWN');
      try { process.kill(Number(match[2]), 0); }
      catch (error) {
        if (error.code === 'ESRCH') continue;
        throw Error('ROLE_RUN_LOCK_OWNER_UNKNOWN');
      }
      throw Error('ROLE_RUN_LOCKED');
    }
    return release;
  } catch (error) { release(); throw error; }
}

export async function runRoleAcceptance(run,{directory=resolve('artifacts','operator-superadmin'),cleanupOnly=false,
  withSchool=withDevDemoSchool,withSuperadmin=withDevSuperadmin}={}) {
  check(/^role-[0-9]{8}-[a-z0-9]{2,12}$/.test(run||''),'ROLE_RUN_ID_REQUIRED');
  const path=resolve(directory,run+'.json');mkdirSync(dirname(path),{recursive:true});
  const release=acquireRoleLock(path);let journal;
  try {
    if(cleanupOnly)check(existsSync(path),'ROLE_CLEANUP_JOURNAL_REQUIRED');
    journal=new Journal(path,run);scenario(journal);
    if(cleanupOnly) {
      await withSchool(api=>recoverOwned(journal,api,fixtureIdentity(journal,run)));
      journal.result('cleanupSession',{logoutConfirmed:true});return {cleanupOnly:true,cleanup:journal.data.results.cleanup};
    }
    if(journal.data.results.cleanup?.fixtureDisabled) {
      check(journal.data.results.roleSplit?.separateAccounts && journal.data.results.notebook?.aliasesResolve
        && journal.data.results.session?.logoutConfirmed && journal.data.results.creatorFreshLogin?.passed
        && journal.data.results.cleanup.fixtureLogoutConfirmed && !journal.data.results.failure,'CLOSED_ROLE_FIXTURE_USE_NEW_RUN_ID');
      return {completed:true,cached:true,results:journal.data.results};
    }
    check(!journal.data.operations.fixture,'OWNED_FIXTURE_RECOVERY_REQUIRED');
    journal.data.attempts++;check(journal.data.attempts<=3,'ROLE_ATTEMPT_LIMIT');delete journal.data.results.failure;journal.save();
    let creatorId;
    await withSuperadmin(async(api,principal)=>{
      creatorId=principal.userId;check(Number.isSafeInteger(creatorId)&&creatorId>0,'SUPERADMIN_ID_REQUIRED');
      api.journal.data=journal.data;api.journal.save=()=>journal.save();
      try {await verifyKnownNotebook(api,journal);await verifyRoleSplit(api,journal,run,{creatorId});}
      finally {api.journal.cleanupMode=true;}
    });
    journal.result('session',{logoutConfirmed:true});
    await withSuperadmin(async(_api,principal)=>{check(principal.userId===creatorId,'CREATOR_ID_CHANGED');});
    journal.result('creatorFreshLogin',{passed:true,sameUserId:true,role:'SUPERADMIN',existingCredentials:true});
    return {completed:true,results:journal.data.results};
  }catch(error){
    const code=/^[A-Z0-9_]+$/.test(error.message)?error.message:'ROLE_CHECK_FAILED';
    journal?.result('failure',{code});throw Error(code);
  }finally{release();}
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  try {
    const [run, flag, ...extra] = process.argv.slice(2);
    check(extra.length === 0 && (!flag || flag === '--cleanup-only'), 'ROLE_ARGUMENTS_INVALID');
    console.log(JSON.stringify(await runRoleAcceptance(run, { cleanupOnly: flag === '--cleanup-only' })));
  } catch (error) {
    console.error(/^[A-Z0-9_]+$/.test(error.message) ? error.message : 'ROLE_CHECK_FAILED'); process.exitCode = 1;
  }
}
