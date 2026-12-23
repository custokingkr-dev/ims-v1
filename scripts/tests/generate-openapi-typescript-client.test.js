'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { validateContract, renderClient, typeFor, operations } = require('../generate-openapi-typescript-client');
const root = path.resolve(__dirname, '../..');
const inventory = require('../../services/api-gateway/api-route-inventory.json');
const read = (name) => JSON.parse(fs.readFileSync(path.join(root, 'contracts/openapi', name), 'utf8'));

test('revision confirmation is allowed only on registered workflow mutations and managed asset writes', () => {
  const header={name:'X-Workflow-Revision',in:'header',required:false,schema:{type:'string',format:'uuid'},'x-ims-client-name':'workflowRevision','x-ims-header-encoding':'uri-component'};
  const spec=read('orderWorkflowClient.v1.openapi.json');const op=spec.paths['/api/v1/workflows/item-orders/{orderId}/steps/{step}/data'].put;
  op.parameters=[...(op.parameters||[]).filter(p=>p.in!=='header'),structuredClone(header)];assert.doesNotThrow(()=>validateContract(spec,inventory));
  assert.match(renderClient(spec,'workflow'),/parameters.workflowRevision === undefined/);
  op.parameters.at(-1).name='Authorization';assert.throws(()=>validateContract(spec,inventory),/Unsupported/);
  const catalog=read('catalogClient.v1.openapi.json');const upload=catalog.paths['/api/v1/catalog/orders/{id}/assets'].post;upload.parameters=[...upload.parameters.filter(p=>p.in!=='header'),structuredClone(header)];assert.doesNotThrow(()=>validateContract(catalog,inventory));
  const readOnly=read('orderWorkflowClient.v1.openapi.json');readOnly.paths['/api/v1/workflows/item-orders/{orderId}'].get.parameters.push(header);assert.throws(()=>validateContract(readOnly,inventory),/Unsupported/);
  const unrelated=read('feeClient.v1.openapi.json');const fee=operations(unrelated).find(o=>o.method==='post');fee.parameters.push(header);
  // operations() returns a composed copy, so install the mutated parameter list on the actual operation.
  unrelated.paths[fee.url][fee.method].parameters=fee.parameters;assert.throws(()=>validateContract(unrelated,inventory),/Unsupported/);
});

test('all domain contracts match canonical inventory and their Java record bindings', () => {
  let count = 0;
  for (const name of fs.readdirSync(path.join(root, 'contracts/openapi')).filter((file) => file.endsWith('.openapi.json'))) {
    const spec = read(name);
    validateContract(spec, inventory);
    count += operations(spec).length;
    assert.equal(fs.readFileSync(path.join(root, 'frontend/src/generated', spec['x-ims-client-file']), 'utf8'), renderClient(spec, name));
  }
  assert.ok(count >= 42, `Expected critical workflow coverage, found ${count}`);
});

test('controller aliases and internal authentication operations cannot enter browser clients', () => {
  const spec = read('feeClient.v1.openapi.json');
  spec.paths['/api/v1/workspace/fees/record-payment'] = spec.paths['/api/v1/fees/payments'];
  delete spec.paths['/api/v1/fees/payments'];
  assert.throws(() => validateContract(spec, inventory), /canonical controller inventory/);
  spec.paths['/api/v1/auth/introspect'] = spec.paths['/api/v1/workspace/fees/record-payment'];
  delete spec.paths['/api/v1/workspace/fees/record-payment'];
  assert.throws(() => validateContract(spec, inventory), /Non-browser path/);
});

test('path parameters must be declared and generated paths encode untrusted identifiers', () => {
  const spec = read('quotationDocumentClient.v1.openapi.json');
  const generated = renderClient(spec, 'quotationDocumentClient.v1.openapi.json');
  assert.match(generated, /encodeURIComponent\(String\(parameters.code\)\)/);
  assert.match(generated, /encodeURIComponent\(String\(parameters.quotationId\)\)/);
  spec.paths['/api/v1/ff/requests/{code}/quotations/{quotationId}/document'].get.parameters = [];
  assert.throws(() => validateContract(spec, inventory), /Missing path parameter/);
});

test('unknown schemas, duplicate IDs, external references and unsupported media fail closed', () => {
  assert.throws(() => typeFor({ type: 'undefined' }), /Unsupported schema/);
  let spec = read('studentClient.v1.openapi.json');
  spec.paths['/api/v1/students/{id}/photo'].post.operationId = 'createStudent';
  assert.throws(() => validateContract(spec, inventory), /duplicate operationId/);
  spec = read('studentClient.v1.openapi.json');
  spec.components.schemas.StudentDetail.properties.id = { $ref: 'https://invalid.test/schema' };
  assert.throws(() => validateContract(spec, inventory), /Unresolved reference/);
  spec = read('studentClient.v1.openapi.json');
  spec.paths['/api/v1/students'].post.requestBody.content = { 'application/xml': { schema: {} } };
  assert.throws(() => validateContract(spec, inventory), /Unsupported request content/);
});

test('Java DTO additions or removals make the contract gate fail', () => {
  const spec = read('feeClient.v1.openapi.json');
  delete spec.components.schemas.RecordPaymentRequest.properties.schoolId;
  assert.throws(() => validateContract(spec, inventory), /properties drifted/);
});

test('missing gateway ownership and response-required drift fail the gate', () => {
  const spec = read('identity-auth.v1.openapi.json');
  spec.components.schemas.AuthResponse.required = ['accessToken'];
  assert.throws(() => validateContract(spec, inventory), /serialized properties must remain required/);
  const fee = read('feeClient.v1.openapi.json');
  assert.throws(() => validateContract(fee, { ...inventory, gatewayRoutes: [] }), /not routed to its declared gateway owner/);
});

test('multipart clients let the browser supply the boundary and downloads request Blob', () => {
  const result = renderClient(read('quotationDocumentClient.v1.openapi.json'), 'quotationDocumentClient.v1.openapi.json');
  assert.match(result, /new FormData\(\)/);
  assert.match(result, /form.append\("file", request.file\)/);
  assert.doesNotMatch(result, /Content-Type|Service-Token/);
  assert.match(result, /responseType: 'blob'/);
  assert.match(result, /removeDocument.*Promise<void>/);
});

test('live broadcast queueing binds explicit mode and fingerprint while preserving empty dry-run requests', () => {
  const spec = read('broadcastClient.v1.openapi.json');
  const variants = spec.components.schemas.QueueBroadcastRequest.oneOf;
  const live = variants.find(schema => schema.properties.mode.enum.includes('LIVE'));
  const dry = variants.find(schema => schema.properties.mode.enum.includes('DRY_RUN'));
  assert.deepEqual(live.required, ['mode', 'previewFingerprint']);
  assert.equal(live.properties.previewFingerprint.minLength, 1);
  assert.equal(dry.required?.length ?? 0, 0);
  assert.equal(spec.paths['/api/v1/notifications/broadcasts/{id}/send'].post.requestBody.required, true);
  assert.ok(spec.components.schemas.BroadcastCapabilities.properties.mode.enum.includes('LIVE'));
  assert.equal(spec.components.schemas.BroadcastCapabilities.properties.canSend.type, 'boolean');
  assert.equal(spec.components.schemas.BroadcastCapabilities.properties.canSend.enum, undefined);
  assert.equal(spec.paths['/api/v1/notifications/broadcasts/capabilities'].get.parameters[0].name, 'schoolId');
  const result = renderClient(spec, 'broadcastClient.v1.openapi.json');
  assert.match(result, /queueBroadcast\(parameters: \{ id: string; \}, request: QueueBroadcastRequest\)/);
  assert.match(result, /http.post<BroadcastOutcomes>\(`[^`]+\/send`, request\)/);
});

test('erasure confirmation headers are explicit, encoded once and cannot become identity headers', () => {
  const original = read('studentClient.v1.openapi.json');
  const generated = renderClient(original, 'studentClient.v1.openapi.json');
  assert.match(generated, /"X-Student-Delete-Confirmation": encodeURIComponent\(String\(parameters.confirmation\)\)/);
  for (const name of ['Authorization', 'X-Student-Service-Token', 'X-Authenticated-School-Id', 'Cookie']) {
    const spec = structuredClone(original);
    spec.paths['/api/v1/students/{id}'].delete.parameters[1].name = name;
    assert.throws(() => validateContract(spec, inventory), /Unsupported or duplicate parameter/);
  }
  for (const patch of [{ required: false }, { 'x-ims-header-encoding': 'raw' }, { schema: { type: 'integer' } }, { 'x-ims-client-name': 'id' }]) {
    const spec = structuredClone(original);
    Object.assign(spec.paths['/api/v1/students/{id}'].delete.parameters[1], patch);
    assert.throws(() => validateContract(spec, inventory), /Unsupported or duplicate parameter/);
  }
  const spec = structuredClone(original);
  spec.paths['/api/v1/students'].post.parameters.push(spec.paths['/api/v1/students/{id}'].delete.parameters[1]);
  assert.throws(() => validateContract(spec, inventory), /Unsupported or duplicate parameter/);
});

test('import multipart text is explicit and complex form fields fail closed', () => {
  const original = read('studentClient.v1.openapi.json');
  const generated = renderClient(original, 'studentClient.v1.openapi.json');
  assert.match(generated, /form.append\("rowsJson", request.rowsJson\)/);
  assert.doesNotMatch(generated, /Content-Type|Service-Token/);
  for (const field of [{ type: 'object' }, { type: 'integer' }, { type: 'string', format: 'date-time' }]) {
    const spec = structuredClone(original);
    spec.components.schemas.ImportFileUpload.properties.rowsJson = field;
    assert.throws(() => validateContract(spec, inventory), /Multipart generation supports explicit string or binary fields/);
  }
});

test('serialized student dates, nullable record fields and property additions cannot drift silently', () => {
  const original = read('studentClient.v1.openapi.json');
  for (const [schema, field] of [['StudentRecord', 'dob'], ['StudentImportBatch', 'completedAt'], ['StudentImportUsage', 'usageDate']]) {
    const spec = structuredClone(original);
    spec.components.schemas[schema].properties[field] = { type: 'integer' };
    assert.throws(() => validateContract(spec, inventory), /type drifted from Java/);
  }
  const spec = structuredClone(original);
  delete spec.components.schemas.StudentImportEvidenceRow.properties.rawJson;
  assert.throws(() => validateContract(spec, inventory), /properties drifted/);
});


test('only bounded transport options enter a client and cannot replace its wire contract', () => {
  const spec = read('photoImportClient.v1.openapi.json');
  validateContract(spec, inventory);
  const generated = renderClient(spec, 'photoImportClient.v1.openapi.json');
  assert.match(generated, /Pick<AxiosRequestConfig, "signal" \| "timeout" \| "onDownloadProgress">/);
  assert.match(generated, /signal: requestOptions\?\.signal/);
  assert.doesNotMatch(generated, /\.\.\.requestOptions/);
  for (const options of [['headers'], ['baseURL'], ['url'], ['params'], ['responseType'], ['timeout', 'timeout'], false, null]) {
    assert.throws(() => validateContract({ ...spec, 'x-ims-request-options': options }, inventory), /Request options/);
  }
  spec.components.schemas.PhotoImportClientRequestOptions = { type: 'string' };
  assert.throws(() => validateContract(spec, inventory), /Reserved request options type/);
});

test('UUID record type changes fail the photo contract gate', () => {
  const spec = read('photoImportClient.v1.openapi.json');
  spec.components.schemas.PhotoImportBatch.properties.id = { type: 'integer' };
  assert.throws(() => validateContract(spec, inventory), /type drifted from Java UUID/);
});

test('the tracker\'s school-core and identity calls are contracted and bound to their Java records', () => {
  const catalog = read('catalogClient.v1.openapi.json');
  const generated = renderClient(catalog, 'catalogClient.v1.openapi.json');
  assert.match(generated, /form\.append\("assetKind", request\.assetKind\);/);
  assert.match(generated, /form\.append\("file", request\.file\);/);
  assert.match(generated, /responseType: 'blob'/);
  assert.ok(catalog.components.schemas.CatalogOrder.properties.trackerManaged);

  const admin = read('operatorAdminClient.v1.openapi.json');
  validateContract(admin, inventory);
  for (const [schema, field] of [['OperatorAssignment', 'catalogCategory'], ['OperatorScopeRequest', 'schoolId']]) {
    const drifted = structuredClone(admin);
    delete drifted.components.schemas[schema].properties[field];
    assert.throws(() => validateContract(drifted, inventory), /properties drifted/);
  }
  assert.match(renderClient(admin, 'operatorAdminClient.v1.openapi.json'), /provisionSchoolUser\(parameters: \{ schoolId: number; role: string; \}, request: ProvisionSchoolUserRequest\)/);
  validateContract(read('tenantSchoolClient.v1.openapi.json'), inventory);
});
