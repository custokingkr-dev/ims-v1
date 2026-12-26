'use strict';
// The browser reaches the gateway only through the frontend's nginx, so a design upload must fit every
// hop. nginx once kept an 8m cap while the gateway and school-core took 27 MB, and 18 MB uploads failed
// with nginx's bare 413. These checks fail when the two hops stop agreeing on the paths or the limit.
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
const designLocation = () => {
  // Up to the brace that closes the block on a line of its own; ${API_UPSTREAM} has a brace of its own.
  const match = /location ~ (\S+) \{([\s\S]*?)\r?\n[ \t]*\}[ \t]*\r?\n/.exec(nginx);
  assert.ok(match, 'nginx has no regex location for design uploads');
  const limit = /client_max_body_size (\S+);/.exec(match[2]);
  assert.ok(limit, 'the design upload location sets no client_max_body_size');
  return { pattern: new RegExp(match[1]), body: match[2], bytes: nginxBytes(limit[1]) };
};
const gatewayPattern = () => {
  const match = /function isDesignUpload[\s\S]*?&& \/(.+?)\/\.test\(pathname\)/.exec(gateway);
  assert.ok(match, 'transport.js has no isDesignUpload path pattern');
  return new RegExp(match[1]);
};

test('nginx and the gateway treat exactly the same paths as design uploads', () => {
  const ours = designLocation().pattern;
  const theirs = gatewayPattern();
  const paths = [
    '/api/v1/catalog/orders/ORD-1/assets',
    '/api/v1/supply/orders/42/assets',
    '/api/v1/catalog/orders/ORD-1/design-revisions',
    '/api/v1/supply/orders/ORD-1/lines/L-2/design',
    '/api/v1/catalog/orders/ORD-1/assets/7',
    '/api/v1/catalog/orders/ORD-1/workbook-preview',
    '/api/v1/catalog/orders/assets',
    '/api/v1/students/import',
    '/api/v1/catalog/orders/ORD-1/lines/L-2/design/extra',
  ];
  for (const candidate of paths) assert.equal(ours.test(candidate), theirs.test(candidate), candidate);
  assert.ok(ours.test(paths[0]) && !ours.test(paths[4]));
});

test('nginx lets a design upload through at the size the gateway accepts, streamed', () => {
  const location = designLocation();
  const limits = [...gateway.matchAll(/(?:designDraftUpload|isDesignUpload\(req, rawPath\)) \? (?:\{ maxBodyBytes: )?(\d+) \* 1024 \* 1024/g)];
  assert.equal(limits.length, 2, 'both gateway design upload limits are found');
  for (const [, megabytes] of limits) assert.equal(location.bytes, Number(megabytes) * MB);
  assert.match(location.body, /proxy_request_buffering off;/);
  assert.match(location.body, /proxy_pass \$api_upstream;/);
});

test('every other API request may be as large as the gateway default before nginx refuses it', () => {
  const serverLimit = /^ {2}client_max_body_size (\S+);/m.exec(nginx);
  assert.ok(serverLimit, 'nginx sets a server-wide client_max_body_size');
  const fallback = /GATEWAY_MAX_BODY_BYTES \|\| (\d+) \* 1024 \* 1024/.exec(
    fs.readFileSync(path.join(root, 'services/api-gateway/server.js'), 'utf8'));
  assert.ok(fallback, 'server.js has a default body limit');
  assert.ok(nginxBytes(serverLimit[1]) >= Number(fallback[1]) * MB);
});
