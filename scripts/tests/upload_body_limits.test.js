'use strict';
// The browser reaches the gateway only through the frontend's nginx, so an upload must fit every hop.
// nginx once kept an 8m cap while the gateway took 27 MB design uploads and 11 MB workbooks, and an
// 18 MB design upload failed with nginx's bare 413. These checks fail when nginx and the gateway stop
// agreeing on which paths take a larger body, or how large.
const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');
const fs = require('node:fs');
const root = path.resolve(__dirname, '../..');
const nginx = fs.readFileSync(path.join(root, 'frontend/nginx.conf'), 'utf8');
const gateway = fs.readFileSync(path.join(root, 'services/api-gateway/transport.js'), 'utf8');
const MB = 1024 * 1024;

const nginxBytes = (value) => {
  const match = /^(\d+)([km]?)$/i.exec(value);
  assert.ok(match, `unreadable nginx size ${value}`);
  return Number(match[1]) * ({ '': 1, k: 1024, m: MB }[match[2].toLowerCase()]);
};
// Each block runs to the brace that closes it on a line of its own; ${API_UPSTREAM} has a brace of its own.
const locations = [...nginx.matchAll(/location ~ (\S+) \{([\s\S]*?)\r?\n[ \t]*\}[ \t]*\r?\n/g)].map(([, source, body]) => {
  const limit = /client_max_body_size (\S+);/.exec(body);
  return { pattern: new RegExp(source), body, bytes: limit ? nginxBytes(limit[1]) : null };
});
const gatewayPattern = (name) => {
  const match = new RegExp(`function ${name}[\\s\\S]*?&& \\/(.+?)\\/\\.test\\(pathname\\)`).exec(gateway);
  assert.ok(match, `transport.js has no ${name} path pattern`);
  return new RegExp(match[1]);
};
const constantBytes = (name) => () => {
  const match = new RegExp(`const ${name} = (\\d+) \\* 1024 \\* 1024;`).exec(gateway);
  assert.ok(match, `transport.js has no ${name}`);
  return Number(match[1]) * MB;
};
const designBytes = () => {
  const limits = [...gateway.matchAll(/(?:designDraftUpload|isDesignUpload\(req, rawPath\)) \? (?:\{ maxBodyBytes: )?(\d+) \* 1024 \* 1024/g)]
    .map(([, megabytes]) => Number(megabytes) * MB);
  assert.equal(limits.length, 2, 'both gateway design upload limits are found');
  assert.equal(limits[0], limits[1]);
  return limits[0];
};

const SAMPLE_PATHS = [
  '/api/v1/catalog/orders/ORD-1/assets',
  '/api/v1/supply/orders/42/assets',
  '/api/v1/catalog/orders/ORD-1/design-revisions',
  '/api/v1/supply/orders/ORD-1/lines/L-2/design',
  '/api/v1/catalog/orders/ORD-1/assets/7',
  '/api/v1/catalog/orders/assets',
  '/api/v1/catalog/orders/ORD-1/lines/L-2/design/extra',
  '/api/v1/catalog/orders/workbook-preview',
  '/api/v1/supply/orders/ORD-1/workbook-preview',
  '/api/v1/catalog/orders/ORD-1/x/workbook-preview',
  '/api/v1/catalog/workbook-preview',
  '/api/v1/students/import',
  '/api/v1/students/import/upload-preview',
  '/api/v1/students/import/upload-preview/x',
  '/api/v1/students/imports/preview',
];
const UPLOADS = [
  { name: 'design', gatewayRule: 'isDesignUpload', example: SAMPLE_PATHS[0], bytes: designBytes },
  { name: 'workbook', gatewayRule: 'isWorkbookUpload', example: SAMPLE_PATHS[7], bytes: constantBytes('NOTEBOOK_WORKBOOK_MAX_BODY_BYTES') },
  { name: 'student import', gatewayRule: 'isStudentImportUpload', example: SAMPLE_PATHS[12], bytes: constantBytes('STUDENT_IMPORT_MAX_BODY_BYTES') },
];

for (const upload of UPLOADS) {
  test(`nginx and the gateway treat exactly the same paths as ${upload.name} uploads`, () => {
    const ours = locations.find((location) => location.pattern.test(upload.example));
    assert.ok(ours, `nginx has no location for ${upload.name} uploads`);
    const theirs = gatewayPattern(upload.gatewayRule);
    for (const candidate of SAMPLE_PATHS) assert.equal(ours.pattern.test(candidate), theirs.test(candidate), candidate);
  });

  test(`nginx streams a ${upload.name} upload through at the size the gateway accepts`, () => {
    const ours = locations.find((location) => location.pattern.test(upload.example));
    assert.ok(ours, `nginx has no location for ${upload.name} uploads`);
    assert.equal(ours.bytes, upload.bytes());
    assert.match(ours.body, /proxy_request_buffering off;/);
    assert.match(ours.body, /proxy_pass \$api_upstream;/);
  });
}

test('no path is claimed by two nginx upload locations', () => {
  for (const candidate of SAMPLE_PATHS) {
    assert.ok(locations.filter((location) => location.pattern.test(candidate)).length <= 1, candidate);
  }
});

test('every other API request may be as large as the gateway default before nginx refuses it', () => {
  const serverLimit = /^ {2}client_max_body_size (\S+);/m.exec(nginx);
  assert.ok(serverLimit, 'nginx sets a server-wide client_max_body_size');
  const fallback = /GATEWAY_MAX_BODY_BYTES \|\| (\d+) \* 1024 \* 1024/.exec(
    fs.readFileSync(path.join(root, 'services/api-gateway/server.js'), 'utf8'));
  assert.ok(fallback, 'server.js has a default body limit');
  assert.ok(nginxBytes(serverLimit[1]) >= Number(fallback[1]) * MB);
});
