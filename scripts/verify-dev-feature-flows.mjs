import { mkdirSync, openSync, closeSync, unlinkSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { pathToFileURL } from 'node:url';
import { Journal, withDevDemoSchool, check } from './run-dev-workflow-acceptance.mjs';

const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
const ok = response => check(response.status >= 200 && response.status < 300, 'HTTP_' + response.status);

export async function verifyFeatureFlows(api, journal, run, { pause = wait } = {}) {
  const write = async (name, method, endpoint, body, prove, extra = {}) =>
    journal.mutate(name, { intent: { method, endpoint, body }, send: () => api.request(method, endpoint, body),
      prove: response => { ok(response); return prove(response.data); }, ...extra });
  const poll = async (name, read, accept) => {
    for (let attempt = 0; attempt < 25; attempt++) {
      const value = await read();
      if (accept(value)) return value;
      await pause(5000);
    }
    throw new Error(name + '_NOT_OBSERVED');
  };
  const photo = await api.get('/student-photo-imports/context');
  const school = photo.schools.find(value => value.id === 1);
  check(photo.managedDriveConfigured && school, 'PHOTO_SCOPE_UNAVAILABLE');
  const folder = await write('drive', 'POST', '/student-photo-imports/folders/1/provision', undefined, value => {
    check(value.schoolId === 1 && value.status === 'READY' && value.folderId, 'DRIVE_NOT_READY');
    return { schoolId: 1, status: value.status, academicYearId: value.academicYearId };
  }, { replaySafe: true });
  journal.result('drive', folder);

  for (const category of ['NOTEBOOKS', 'CERTIFICATES']) {
    const notes = 'Synthetic acceptance ' + run + ' ' + category;
    const orderData = category === 'NOTEBOOKS'
      ? { orderSelections: { CUSTOMIZATION: 'NON_CUSTOMIZED' }, lines: [
        { selections: { SIZE: 'LONG', RULING: 'SINGLE_RULE' }, bookCount: 1, pageCount: 198 }] }
      : { orderSelections: {}, lines: [
        { selections: { CATEGORY: 'GENERIC', SIZE: 'A4', GSM: 'GSM_300' }, bookCount: 20, pageCount: 1 }] };
    const owned = value => value && value.schoolId === 1 && value.notes === notes && value.category === category;
    const order = await write('create-v2-' + category, 'POST', '/supply/orders',
      { schoolId: 1, category, notes, orderData }, value => {
        check(owned(value) && value.formVersion === 2 && value.status === 'DRAFT', 'ORDER_CREATE_MISMATCH');
        return { id: value.id };
      }, { reconcile: async () => {
        const page = await api.get('/supply/orders?schoolId=1&page=0&size=200');
        const values = page.content;
        check(Array.isArray(values) && page.totalElements <= values.length, 'ORDER_LIST_TRUNCATED');
        const matching = values.filter(owned);
        check(matching.length <= 1, 'DUPLICATE_OWNED_ORDER');
        return matching.length ? { id: matching[0].id } : null;
      } });
    const prefix = '/supply/orders/' + encodeURIComponent(order.id);
    check(owned(await api.get(prefix)), 'ORDER_OWNERSHIP_CHANGED');
    await write('place-' + category, 'POST', prefix + '/place', {}, value => {
      check(value.id === order.id && value.trackerManaged && value.orderNumber, 'ORDER_PLACEMENT_MISMATCH');
      return { id: value.id, orderNumber: value.orderNumber };
    }, { reconcile: async () => {
      const value = await api.get(prefix);
      return value.placedAt && value.trackerManaged && value.orderNumber
        ? { id: value.id, orderNumber: value.orderNumber } : null;
    } });
    const workflowPath = '/workflows/item-orders/' + encodeURIComponent(order.id);
    const workflow = await poll('WORKFLOW', async () => {
      const response = await api.request('GET', workflowPath);
      if (response.status === 404) return null;
      ok(response); return response.data;
    }, value => value?.orderId === order.id && value.schoolId === 1);
    const summary = await api.get(prefix + '/tracker-summary');
    const lookup = await api.get('/catalog/orders/by-number/' + encodeURIComponent(workflow.orderNumber));
    check(lookup.id === order.id && summary.orderNumber === workflow.orderNumber && summary.trackerPending === false,
      'WORKFLOW_LINK_MISMATCH');
    if (category === 'NOTEBOOKS') {
      await write('step-data-v2', 'PUT', workflowPath + '/steps/1/data',
        { expectedVersion: journal.data.operations['step-data-v2']?.intent.body.expectedVersion ?? workflow.steps.find(step => step.step === 1).version, data: { orderPdfLink: 'https://example.invalid/' + run + '.pdf',
          introText: 'Synthetic test checklist. No message was sent.', introChecks: [0] } },
        value => ({ version: value.version }),
        { reconcile: async () => {
          const value = await api.get(workflowPath);
          return value.steps.find(step => step.step === 1)?.data?.orderPdfLink === 'https://example.invalid/' + run + '.pdf'
            ? { version: value.version } : null;
        } });
      const current = await api.get(workflowPath);
      await write('step-complete', 'POST', workflowPath + '/steps/1/complete',
        { expectedVersion: journal.data.operations['step-complete']?.intent.body.expectedVersion ?? current.steps.find(step => step.step === 1).version },
        value => ({ status: value.status, currentStep: value.progress.currentStep }),
        { reconcile: async () => {
          const value = await api.get(workflowPath);
          return value.progress.completed >= 1 ? { status: value.status, currentStep: value.progress.currentStep } : null;
        } });
    }
    const finalWorkflow = await api.get(workflowPath);
    const owner = await poll('CALLBACK', () => api.get(prefix),
      value => value.status === finalWorkflow.status && value.workflowStep?.completed === finalWorkflow.progress.completed);
    journal.result(category, { id: order.id, orderNumber: owner.orderNumber, definitionId: finalWorkflow.definitionId,
      status: owner.status, completedSteps: finalWorkflow.progress.completed, trackerPending: false, callbackMatches: true });
  }
  const title = 'Synthetic acceptance ' + run;
  const request = await write('procurement', 'POST', '/ff/requests', {
    schoolId: 1, title, category: 'Other', urgency: 'LOW', estimatedBudget: 63,
    description: 'Synthetic settlement simulation. No real purchase.', idempotencyKey: run + ':request'
  }, value => { check(value.schoolId === 1 && value.title === title, 'REQUEST_MISMATCH'); return { code: value.code }; },
  { replaySafe: true });
  const prefix = '/ff/requests/' + encodeURIComponent(request.code);
  const ownedRequest = await api.get(prefix);
  check(ownedRequest.code === request.code && ownedRequest.schoolId === 1 && ownedRequest.title === title,
    'PROCUREMENT_OWNERSHIP_CHANGED');
  const quote = await write('quote', 'POST', prefix + '/quotations', {
    vendorName: 'Synthetic Vendor ' + run, amount: 63, deliveryTimeline: 'Synthetic',
    notes: title, idempotencyKey: run + ':quote'
  }, value => ({ id: value.id }), { replaySafe: true });
  for (const [name, method, suffix, target, body] of [
    ['submit', 'POST', '/submit', 'AWAITING_BURSAR', undefined],
    ['bursar', 'POST', '/approve-bursar', 'AWAITING_PRINCIPAL', { note: title }],
    ['principal', 'POST', '/approve-principal', 'APPROVED', { selectedQuotationId: quote.id, note: title }],
    ['custoking', 'POST', '/approve-custoking', 'CUSTOKING_APPROVED', undefined],
    ['fulfilled', 'PATCH', '/fulfill', 'FULFILLED', undefined]
  ]) {
    await write(name, method, prefix + suffix, body, value => {
      check(value.status === target, 'PROCUREMENT_STATUS_MISMATCH'); return { status: target };
    }, { reconcile: async () => {
      const value = await api.get(prefix);
      return value.status === target ? { status: target } : null;
    } });
  }
  const findBill = async () => (await api.get('/reporting/vendor-dues?schoolId=1')).items
    .find(item => item.sourceType === 'FIREFIGHTING' && item.id === request.code);
  if (!(await api.get(prefix)).vendorPaidAt) {
    await poll('PROCUREMENT_DUE', findBill, bill => bill?.amountPaise === 6300);
    journal.result('procurementDue', { code: request.code, amountPaise: 6300 });
  }
  check(journal.data.results.procurementDue?.code === request.code
    && journal.data.results.procurementDue.amountPaise === 6300, 'DUE_EVIDENCE_REQUIRED_BEFORE_SETTLEMENT');
  await write('paid', 'POST', prefix + '/vendor-paid', { schoolId: 1, notes: title }, value => {
    check(value.vendorPaidAt, 'PAYMENT_NOT_PERSISTED'); return { paid: true };
  }, { reconcile: async () => (await api.get(prefix)).vendorPaidAt ? { paid: true } : null });
  await poll('PAYMENT_PROJECTION', findBill, bill => bill === undefined);
  journal.result('procurement', { code: request.code, amountRupees: 63, amountPaise: 6300, paid: true, dueRemoved: true });

  const retryTitle = title + ' approval retry';
  const retry = await write('retry-request', 'POST', '/ff/requests', {
    schoolId: 1, title: retryTitle, category: 'Other', urgency: 'LOW', estimatedBudget: 1,
    description: 'Synthetic approval retry. No real purchase.', idempotencyKey: run + ':retry-request'
  }, value => {
    check(value.schoolId === 1 && value.title === retryTitle, 'RETRY_REQUEST_MISMATCH');
    return { code: value.code };
  }, { replaySafe: true });
  const retryPath = '/ff/requests/' + encodeURIComponent(retry.code);
  const readRetry = async () => {
    const value = await api.get(retryPath);
    check(value.schoolId === 1 && value.title === retryTitle && value.code === retry.code, 'RETRY_OWNERSHIP_CHANGED');
    return value;
  };
  if (!journal.data.results.approvalRetries) {
    await readRetry();
    const decisionPath = '/approvals/' + encodeURIComponent('firefighting:' + retry.code);
    if (!journal.data.operations['retry-reject']) {
      await write('retry-quote', 'POST', retryPath + '/quotations', {
        vendorName: 'Synthetic Retry Vendor ' + run, amount: 1, deliveryTimeline: 'Synthetic',
        notes: retryTitle, idempotencyKey: run + ':retry-quote'
      }, value => ({ id: value.id }), { replaySafe: true });
      await write('retry-submit', 'POST', retryPath + '/submit', undefined, value => {
        check(value.status === 'AWAITING_BURSAR', 'RETRY_SUBMIT_MISMATCH'); return { submitted: true };
      }, { reconcile: async () => (await readRetry()).status === 'AWAITING_BURSAR' ? { submitted: true } : null });
      const readApproval = async () => (await api.get('/approvals?limit=500'))
        .find(value => value.id === 'firefighting:' + retry.code);
      const expectedError = (name, body, status) => journal.mutate(name, {
        intent: { method: 'POST', endpoint: decisionPath + '/approve', body }, replaySafe: true,
        send: () => api.request('POST', decisionPath + '/approve', body),
        prove: response => {
          check(response.status === status, 'RETRY_EXPECTED_' + status + '_GOT_' + response.status);
          return { httpStatus: status };
        }
      });
      await expectedError('retry-missing-stage', {}, 428);
      if ((await readRetry()).status === 'AWAITING_BURSAR') {
        await poll('RETRY_INITIAL_STAGE', readApproval, value => value?.expectedStatus === 'AWAITING_BURSAR');
      }
      await write('retry-approve', 'POST', decisionPath + '/approve', { expectedStatus: 'AWAITING_BURSAR' }, value => {
        check(value.sourceId === retry.code && value.status === 'APPROVED', 'RETRY_APPROVAL_MISMATCH');
        return { approvedOnce: true };
      }, { reconcile: async () => (await readRetry()).status === 'AWAITING_PRINCIPAL' ? { approvedOnce: true } : null });
      await expectedError('retry-immediate-conflict', { expectedStatus: 'AWAITING_BURSAR' }, 409);
      await poll('RETRY_ADVANCED_STAGE', readApproval, value => value?.expectedStatus === 'AWAITING_PRINCIPAL');
      await expectedError('retry-projected-conflict', { expectedStatus: 'AWAITING_BURSAR' }, 409);
      check((await readRetry()).status === 'AWAITING_PRINCIPAL', 'RETRY_ADVANCED_OWNER_TWICE');
    }
    await write('retry-reject', 'POST', decisionPath + '/reject', {
      expectedStatus: 'AWAITING_PRINCIPAL', reason: 'Synthetic acceptance complete'
    }, value => {
      check(value.sourceId === retry.code && value.status === 'REJECTED', 'RETRY_REJECTION_MISMATCH');
      return { rejected: true };
    }, { reconcile: async () => (await readRetry()).status === 'REJECTED' ? { rejected: true } : null });
    journal.result('approvalRetries', { code: retry.code, missingStage: 428, immediateRetry: 409,
      afterProjectionRetry: 409, advancedOnce: true, fixtureRejected: true });
  }
  check((await readRetry()).status === 'REJECTED', 'RETRY_FIXTURE_NOT_CLOSED');
}

async function main(run) {
  check(/^feature-[0-9]{8}-[a-z0-9]{2,16}$/.test(run || ''), 'RUN_ID_REQUIRED');
  const path = resolve('artifacts', 'feature-acceptance', run + '.json');
  mkdirSync(dirname(path), { recursive: true });
  const lock = openSync(path + '.lock', 'wx');
  let journal;

  try {
    journal = new Journal(path, run);
    if (journal.data.results.failure) {
      journal.data.checks.push({ previousFailure: journal.data.results.failure, resumedAt: new Date().toISOString() });
      delete journal.data.results.failure;
    }
    journal.data.attempts++;
    journal.save();
    await withDevDemoSchool(api => verifyFeatureFlows(api, journal, run));
    journal.result('session', { logoutConfirmed: true });
    console.log(JSON.stringify({ completed: true, results: journal.data.results }));
  } catch (error) {
    const code = /^[A-Z0-9_]+$/.test(error.message) ? error.message : 'CHECK_FAILED';
    journal?.result('failure', { code });
    console.error(code); process.exitCode = 1;
  } finally {
    closeSync(lock); unlinkSync(path + '.lock');
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  await main(process.argv[2]);
}
