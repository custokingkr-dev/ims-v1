import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Journal } from '../run-dev-workflow-acceptance.mjs';
import { verifyFeatureFlows } from '../verify-dev-feature-flows.mjs';

function fixture(t, loseRejection = false) {
  const directory = mkdtempSync(join(tmpdir(), 'ims-feature-runner-test-'));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const run = 'feature-20261210-fixture';
  const journal = new Journal(join(directory, 'journal.json'), run);
  const orders = [], requests = [], workflows = new Map(), writes = [];
  let lost = false;
  const response = data => ({ status: 200, data: structuredClone(data) });
  const api = {
    async get(path) { const result = await this.request('GET', path); assert.equal(result.status, 200); return result.data; },
    async request(method, path, body) {
      if (method !== 'GET') writes.push({ method, path, body });
      if (path === '/student-photo-imports/context') return response({ managedDriveConfigured: true, schools: [{ id: 1 }] });
      if (path === '/student-photo-imports/folders/1/provision') return response({ schoolId: 1, status: 'READY', folderId: 'synthetic', academicYearId: 'synthetic' });
      if (path.startsWith('/supply/orders?')) return response({ content: orders, totalElements: orders.length });
      if (path === '/supply/orders' && method === 'POST') {
        const order = { ...body, id: 'CK-' + (orders.length + 1), formVersion: 2, status: 'DRAFT' };
        orders.push(order); return response(order);
      }
      const orderMatch = /^\/supply\/orders\/(CK-\d+)(\/.*)?$/.exec(path);
      if (orderMatch) {
        const order = orders.find(value => value.id === orderMatch[1]); assert.ok(order);
        if (orderMatch[2] === '/place') {
          Object.assign(order, { placedAt: 'synthetic', trackerManaged: true, orderNumber: 'NUMBER-' + order.id, status: 'ORDER_DETAILS', workflowStep: { completed: 0 } });
          workflows.set(order.id, { orderId: order.id, schoolId: 1, orderNumber: order.orderNumber,
            definitionId: order.category === 'NOTEBOOKS' ? 'NOTEBOOK_ORDER_TRACKER' : 'GENERAL_ITEM_ORDER_WORKFLOW',
            status: order.status, progress: { completed: 0, currentStep: 1 }, steps: [{ step: 1, version: 0, data: {} }] });
        }
        return response(orderMatch[2] === '/tracker-summary' ? { orderNumber: order.orderNumber, trackerPending: false } : order);
      }
      if (path.startsWith('/catalog/orders/by-number/')) return response(orders.find(value => value.orderNumber === path.split('/').at(-1)));
      const workflowMatch = /^\/workflows\/item-orders\/(CK-\d+)(\/steps\/1\/(data|complete))?$/.exec(path);
      if (workflowMatch) {
        const workflow = workflows.get(workflowMatch[1]); assert.ok(workflow);
        if (workflowMatch[3] === 'data') Object.assign(workflow.steps[0], { version: 1, data: body.data });
        if (workflowMatch[3] === 'complete') {
          workflow.status = 'PRODUCTION_PLANNING'; workflow.progress = { completed: 1, currentStep: 2 };
          Object.assign(orders.find(value => value.id === workflow.orderId), { status: workflow.status, workflowStep: { completed: 1 } });
        }
        return response(workflow);
      }
      if (path === '/ff/requests' && method === 'POST') {
        const request = { ...body, code: 'FF-' + (requests.length + 1), status: 'DRAFT' };
        requests.push(request); return response(request);
      }
      const requestMatch = /^\/ff\/requests\/(FF-\d+)(\/.*)?$/.exec(path);
      if (requestMatch) {
        const request = requests.find(value => value.code === requestMatch[1]); assert.ok(request);
        if (requestMatch[2] === '/quotations') return response({ id: 'quote-' + request.code });
        const target = { '/submit': 'AWAITING_BURSAR', '/approve-bursar': 'AWAITING_PRINCIPAL', '/approve-principal': 'APPROVED', '/approve-custoking': 'CUSTOKING_APPROVED', '/fulfill': 'FULFILLED' }[requestMatch[2]];
        if (target) request.status = target;
        if (requestMatch[2] === '/vendor-paid') request.vendorPaidAt = 'synthetic';
        return response(request);
      }
      if (path === '/reporting/vendor-dues?schoolId=1') return response({ items: requests.filter(value => value.status === 'FULFILLED' && !value.vendorPaidAt).map(value => ({ id: value.code, sourceType: 'FIREFIGHTING', amountPaise: 6300 })) });
      if (path === '/approvals?limit=500') return response(requests.filter(value => value.status.startsWith('AWAITING_')).map(value => ({ id: 'firefighting:' + value.code, status: 'PENDING', expectedStatus: value.status })));
      const decision = /^\/approvals\/firefighting%3A(FF-\d+)\/(approve|reject)$/.exec(path);
      if (decision) {
        const request = requests.find(value => value.code === decision[1]); assert.ok(request);
        if (!body.expectedStatus) return { status: 428 };
        if (body.expectedStatus !== request.status) return { status: 409 };
        request.status = decision[2] === 'approve' ? 'AWAITING_PRINCIPAL' : 'REJECTED';
        if (loseRejection && decision[2] === 'reject' && !lost) { lost = true; throw new Error('Lost final response'); }
        return response({ sourceId: request.code, status: decision[2] === 'approve' ? 'APPROVED' : 'REJECTED' });
      }
      throw new Error('Unexpected fixture route ' + method + ' ' + path);
    }
  };
  return { api, journal, run, writes, orders, requests };
}

test('a completed hosted feature run resumes without another mutation', async t => {
  const f = fixture(t);
  await verifyFeatureFlows(f.api, f.journal, f.run, { pause: async () => {} });
  assert.equal(f.journal.data.results.procurement.dueRemoved, true);
  assert.equal(f.journal.data.results.approvalRetries.afterProjectionRetry, 409);
  const count = f.writes.length;
  await verifyFeatureFlows(f.api, f.journal, f.run, { pause: async () => {} });
  assert.equal(f.writes.length, count);
  assert.equal(f.orders.length, 2); assert.equal(f.requests.length, 2);
});

test('a lost final rejection reconciles without repeating approval or creating fixtures', async t => {
  const f = fixture(t, true);
  await assert.rejects(verifyFeatureFlows(f.api, f.journal, f.run, { pause: async () => {} }), /Lost final response/);
  assert.equal(f.journal.data.operations['retry-reject'].state, 'uncertain');
  const count = f.writes.length;
  await verifyFeatureFlows(f.api, f.journal, f.run, { pause: async () => {} });
  assert.equal(f.journal.data.operations['retry-reject'].reconciled, true);
  assert.equal(f.journal.data.results.approvalRetries.fixtureRejected, true);
  assert.equal(f.writes.length, count);
  assert.equal(f.orders.length, 2); assert.equal(f.requests.length, 2);
});
