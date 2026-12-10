import { randomBytes } from 'node:crypto';
import { mkdirSync, readdirSync, writeFileSync, unlinkSync, existsSync } from 'node:fs';
import { resolve, dirname, basename } from 'node:path';
import { hostname } from 'node:os';
import { isDeepStrictEqual } from 'node:util';
import { pathToFileURL } from 'node:url';
import { Api, Journal, check, withDevDemoSchool } from './run-dev-workflow-acceptance.mjs';

const successful = response => check(response.status >= 200 && response.status < 300, 'ROLE_HTTP_' + response.status);
const reads = ['/zones', '/student-photo-imports/context', '/students/export/context',
  '/workflows/vendors', '/workflows/settings/internal-approval-group', '/billing/sa/invoices'];
const denied = [['GET', '/schools'], ['GET', '/zones'], ['GET', '/student-photo-imports/context'],
  ['GET', '/students/export/context'], ['GET', '/billing/sa/invoices'],
  ['GET', '/reporting/vendor-dues?schoolId=1'], ['GET', '/workflows/settings/internal-approval-group'],
  ['GET', '/workflows/school-whatsapp-groups/1'], ['GET', '/workflows/time-slots/1'],
  ['POST', '/workflows/vendors'], ['POST', '/catalog/orders'],
  ['PUT', '/workflows/item-orders/templates/NOTEBOOK_ORDER_TRACKER/steps/5/sla']];

function fixtureIdentity(root, journal, run) {
  check(/^role-[0-9]{8}-[a-z0-9]{2,12}$/.test(run || ''), 'ROLE_RUN_ID_REQUIRED');
  if (!journal.data.fixtureNonce) {
    check(!journal.data.operations.fixture, 'ROLE_FIXTURE_OWNERSHIP_MARKER_MISSING');
    journal.data.fixtureNonce = randomBytes(16).toString('hex');
    journal.save();
  }
  check(/^[0-9a-f]{32}$/.test(journal.data.fixtureNonce), 'ROLE_FIXTURE_OWNERSHIP_MARKER_INVALID');
  const email = `operator-${run}@synthetic.invalid`;
  const fullName = 'Synthetic role acceptance ' + run + ' ' + journal.data.fixtureNonce;
  const intent = { method: 'POST', endpoint: '/users/provisioning/platform/operator-superadmin', email, fullName };
  const owned = user => {
    check(user && Number.isSafeInteger(user.id) && user.id > 1 && user.email === email && user.fullName === fullName
      && !user.branchId && !user.zoneId && ['SUPERADMIN', 'OPERATOR_SUPERADMIN'].includes(user.role), 'UNOWNED_ROLE_FIXTURE');
    return user;
  };
  const find = async ({ fresh = false } = {}) => {
    const matching = [];
    for (const role of ['OPERATOR_SUPERADMIN', 'SUPERADMIN']) {
      const users = await root.get('/users?role=' + role + '&limit=500');
      // Reserve one result for the create itself, in case its response is lost.
      const limit = fresh && role === 'OPERATOR_SUPERADMIN' ? 499 : 500;
      check(Array.isArray(users) && users.length < limit, 'ROLE_DIRECTORY_NOT_BOUNDED');
      matching.push(...users.filter(user => user.email === email));
    }
    check(matching.length <= 1, 'ROLE_FIXTURE_AMBIGUOUS');
    return matching[0] ?? null;
  };
  const read = async id => {
    const user = owned(await root.get('/users/' + id));
    check(user.id === id, 'UNOWNED_ROLE_FIXTURE');
    return user;
  };
  return { email, fullName, owned, find, read, intent };
}

async function closeFixture(journal, root, fixture, session = null) {
  root.journal.cleanupMode = true;
  let fixtureLogoutConfirmed = null;
  try {
    if (session?.loggedIn) {
      fixtureLogoutConfirmed = false;
      fixtureLogoutConfirmed = await session.logout();
      check(fixtureLogoutConfirmed === true, 'FIXTURE_LOGOUT_UNCONFIRMED');
    }
  } finally {
    const operation = journal.data.operations.fixture;
    if (operation) {
      check(isDeepStrictEqual(operation.intent, fixture.intent), 'JOURNAL_INTENT_CHANGED');
      // A confirmed ID still requires a current exact identity read before any mutation.
      let id = operation.proof?.id;
      if (!id) {
        check(operation.state === 'uncertain', 'ROLE_PROVISION_STATE_UNKNOWN');
        const match = await fixture.find();
        check(match, 'ROLE_UNCERTAIN_CREATE_NOT_FOUND');
        id = fixture.owned(match).id;
      }
      const user = await fixture.read(id);
      check(typeof user.active === 'boolean', 'ROLE_FIXTURE_ACTIVITY_UNKNOWN');
      if (user.active) {
        try { successful(await root.request('POST', `/users/${id}/disable`, {})); }
        catch (error) {
          if (error.message !== 'HTTP_RESULT_UNCONFIRMED') throw error;
        }
      }
      check((await fixture.read(id)).active === false, 'ROLE_FIXTURE_DISABLE_UNCONFIRMED');
      journal.result('cleanup', { fixtureUserId: id, fixtureDisabled: true, fixtureLogoutConfirmed });
    }
  }
}

/** Uses only a fixed dev fixture namespace; passwords/tokens are never journaled. */
export async function verifyRoleSplit(root, journal, run, {
  createSession = scope => new Api(scope, 'SUPERADMIN'),
  temporaryPassword = randomBytes(24).toString('base64url') + 'aA9!',
} = {}) {
  const fixture = fixtureIdentity(root, journal, run);
  const { email, fullName, read } = fixture;
  const session = createSession(root.journal);
  try {
    for (const path of reads) successful(await root.request('GET', path));
    const provisioned = await journal.mutate('fixture', {
      intent: fixture.intent,
      reconcile: async () => {
        const user = await fixture.find({ fresh: !journal.data.operations.fixture });
        if (!user) return null;
        check(journal.data.operations.fixture?.state === 'uncertain', 'ROLE_FIXTURE_ALREADY_EXISTS');
        return { id: fixture.owned(user).id };
      },
      send: () => root.request('POST', '/users/provisioning/platform/operator-superadmin', {
        email, fullName, temporaryPassword, reason: 'Synthetic dev role acceptance ' + run,
      }),
      prove: response => { successful(response); return { id: fixture.owned({ ...response.data, id: response.data.userId }).id }; },
    });
    const id = provisioned.id;
    check((await read(id)).active === true, 'ROLE_FIXTURE_ALREADY_CLOSED');
    await journal.mutate('restrict-fixture', {
      intent: { method: 'POST', endpoint: `/rbac/users/${id}/roles/platform`, role: 'SUPERADMIN' },
      reconcile: async () => (await read(id)).role === 'SUPERADMIN' ? { restricted: true } : null,
      send: () => root.request('POST', `/rbac/users/${id}/roles/platform`, { role: 'SUPERADMIN' }),
      prove: response => { successful(response); return { restricted: true }; },
    });
    check((await read(id)).role === 'SUPERADMIN', 'ROLE_TRANSITION_NOT_OBSERVED');
    // A fresh ephemeral secret per attempt permits safe recovery without persisting credentials.
    await journal.mutate('fixture-secret-' + journal.data.attempts, {
      intent: { method: 'POST', endpoint: `/users/${id}/password-reset`, purpose: 'Fresh owned-fixture sign-in' },
      replaySafe: true,
      send: () => root.request('POST', `/users/${id}/password-reset`, { password: temporaryPassword }),
      prove: response => { successful(response); return { changed: true }; },
    });
    await session.login(email, temporaryPassword, 'SUPERADMIN');
    for (const path of ['/catalog/orders/page?size=1', '/workflows/item-orders?limit=1', '/sa/schools']) {
      const response = await session.request('GET', path); successful(response);
      if (path === '/sa/schools') {
        check(Array.isArray(response.data) && response.data.every(school => Object.keys(school)
          .every(key => ['id', 'name', 'city'].includes(key))), 'ORDER_LOOKUP_EXPOSES_ADMIN_DATA');
      }
    }
    for (const [method, path] of denied) {
      const response = await session.request(method, path, method === 'GET' ? undefined : {});
      check(response.status === 403, 'SUPERADMIN_BOUNDARY_HTTP_' + response.status);
    }
    journal.result('roleSplit', { passed: true, fixtureUserId: id, operatorAdminReads: reads.length,
      retainedSuperadminReads: 3, removedSuperadminRequestsDenied: denied.length, schoolLookupMinimal: true });
  } finally {
    await closeFixture(journal, root, fixture, session);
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

export async function runRoleAcceptance(run, { directory = resolve('artifacts', 'operator-superadmin'),
  cleanupOnly = false, withSchool = withDevDemoSchool } = {}) {
  check(/^role-[0-9]{8}-[a-z0-9]{2,12}$/.test(run || ''), 'ROLE_RUN_ID_REQUIRED');
  const path = resolve(directory, run + '.json');
  mkdirSync(dirname(path), { recursive: true });
  const release = acquireRoleLock(path);
  let journal;
  try {
    if (cleanupOnly) check(existsSync(path), 'ROLE_CLEANUP_JOURNAL_REQUIRED');
    journal = new Journal(path, run);
    if (cleanupOnly) {
      check(journal.data.operations.fixture, 'ROLE_CLEANUP_HAS_NO_PROVISION_INTENT');
      await withSchool(async root => {
        await closeFixture(journal, root, fixtureIdentity(root, journal, run));
      });
      journal.result('cleanupSession', { logoutConfirmed: true });
      return { cleanupOnly: true, cleanup: journal.data.results.cleanup };
    }
    if (journal.data.results.cleanup?.fixtureDisabled) {
      check(journal.data.results.roleSplit?.passed && journal.data.results.notebook?.aliasesResolve
        && journal.data.results.session?.logoutConfirmed && !journal.data.results.failure, 'CLOSED_ROLE_FIXTURE_USE_NEW_RUN_ID');
      return { completed: true, cached: true, results: journal.data.results };
    }
    journal.data.attempts++;
    check(journal.data.attempts <= 3, 'ROLE_ATTEMPT_LIMIT');
    delete journal.data.results.failure; journal.save();
    await withSchool(async api => {
      await verifyKnownNotebook(api, journal);
      await verifyRoleSplit(api, journal, run);
    });
    journal.result('session', { logoutConfirmed: true });
    return { completed: true, results: journal.data.results };
  } catch (error) {
    const code = /^[A-Z0-9_]+$/.test(error.message) ? error.message : 'ROLE_CHECK_FAILED';
    journal?.result('failure', { code }); throw Error(code);
  } finally { release(); }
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
