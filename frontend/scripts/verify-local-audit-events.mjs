import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';

// Called only by verify-local-zone-flow against its own disposable database.
export async function verifyAuditEvents({ sql, school, runId, signIn }) {
  const email = 'audit-' + runId + '@example.invalid';
  const password = randomBytes(18).toString('hex');
  const actorId = Number(sql(`SET search_path TO tenant_school, public;
INSERT INTO identity.app_users(full_name, email, password_hash, role, branch_id, branch_name, created_at)
VALUES ('Local audit operator', '${email}', crypt('${password}', gen_salt('bf', 10)), 'ADMIN', ${school.id}, 'Fixture School', now());
INSERT INTO identity.user_role_assignments(user_id, role_id)
SELECT u.id, r.id FROM identity.app_users u CROSS JOIN identity.roles r WHERE u.email='${email}' AND r.name='ADMIN';
SELECT id FROM identity.app_users WHERE email='${email}';`));
  assert.ok(Number.isSafeInteger(actorId) && actorId > 0);
  const { page, user } = await signIn(email, password);
  assert.equal(user.userId, actorId);
  assert.equal(user.branchId, school.id);

  async function request(path, event) {
    return page.evaluate(async ({ path, event, token }) => {
      const response = await fetch(path, {
        method: event ? 'POST' : 'GET',
        headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
        body: event && JSON.stringify(event),
      });
      return { status: response.status, link: response.headers.get('Link'), body: await response.json() };
    }, { path, event, token: user.accessToken });
  }

  const direct = '/api/v1/audit/events';
  const alias = '/audit-api/v1/audit/events';
  const action = 'LOCAL_UI_CHECK_' + runId;
  const expected = [];
  for (const [path, entityId] of [[direct, 'direct'], [alias, 'diagnostic']]) {
    const created = await request(path, { action, entityType: 'LOCAL_SMOKE', entityId });
    assert.equal(created.status, 201, 'POST ' + path);
    assert.equal(created.body.status, 'ACCEPTED');
    assert.ok(Number.isSafeInteger(created.body.id) && created.body.id > 0);
    if (path === alias) assert.ok(created.link?.includes('<' + direct + '>; rel="successor-version"'));
    expected.push({
      id: created.body.id, action: 'CLIENT.' + action, entityId, userId: actorId, schoolId: school.id,
      actorEmail: email, provenance: 'CLIENT_TELEMETRY', outcome: 'UNVERIFIED',
    });
  }
  const persisted = JSON.parse(sql(`SELECT json_agg(json_build_object(
    'id', id, 'action', action, 'entityId', entity_id, 'userId', user_id, 'schoolId', school_id,
    'actorEmail', actor_email, 'provenance', provenance, 'outcome', outcome) ORDER BY id)
    FROM audit.audit_events WHERE action='CLIENT.${action}'`));
  assert.deepEqual(persisted, expected);
  const query = '?' + new URLSearchParams({ schoolId: String(school.id), userId: String(actorId), action: 'CLIENT.' + action });
  const current = await request(direct + query);
  const diagnostic = await request(alias + query);
  assert.equal(current.status, 200);
  assert.equal(diagnostic.status, 200);
  assert.deepEqual(current.body, diagnostic.body);
  assert.ok(diagnostic.link?.includes('<' + direct + '>; rel="successor-version"'));
  assert.equal(current.body.totalElements, 2);
  for (const dbRow of persisted) {
    const row = current.body.content.find(entry => entry.id === dbRow.id);
    assert.ok(row, 'The audit query must include each accepted event ID');
    for (const [field, value] of Object.entries(dbRow)) assert.equal(row[field], value, field);
  }
  console.log('PASS: audit direct/diagnostic POST 201 ACCEPTED and GET 200; both IDs, actor, school, provenance and outcome matched PostgreSQL.');
}
