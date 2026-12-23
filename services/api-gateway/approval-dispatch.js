'use strict';

// Only these six commands can follow an authenticated reporting approval. The peer,
// path and request identifier come from gateway configuration and the original URL.
const commands = new Map([
  ['CATALOG_APPROVE', ['catalog', 'approve', 'superadmin-approve', null]],
  ['CATALOG_REJECT', ['catalog', 'reject', 'superadmin-reject', 'reason']],
  ['BURSAR_APPROVE', ['firefighting', 'approve', 'approve-bursar', 'note']],
  ['PRINCIPAL_APPROVE', ['firefighting', 'approve', 'approve-principal', 'note']],
  ['CUSTOKING_APPROVE', ['firefighting', 'approve', 'approve-custoking', null]],
  ['FIREFIGHTING_REJECT', ['firefighting', 'reject', 'reject', 'reason']],
]);

function approvalRequest(method, service, pathname) {
  if (service !== 'reporting' || method !== 'POST') return null;
  const match = /^\/api\/v1\/approvals\/([^/]+)\/([^/]+)$/.exec(pathname);
  if (!match) return null;
  let id, action;
  try {
    id = decodeURIComponent(match[1]);
    action = decodeURIComponent(match[2]).trim().toLowerCase();
  } catch {
    return { invalid: true };
  }
  const separator = id.indexOf(':');
  const sourceId = id.slice(separator + 1);
  if (sourceId === '.' || sourceId === '..' || /[\/\\\x00-\x1f\x7f]/.test(id + action)) return { invalid: true };
  return {
    source: separator < 0 ? '' : id.slice(0, separator).trim().toLowerCase(),
    sourceId,
    action,
  };
}

async function commitApproval(original, resolution, sendCommand) {
  const plan = await resolution.json();
  const [service, action, endpoint, noteField] = commands.get(plan?.command) || [];
  if (!service || service !== original.source || action !== original.action ||
      !original.sourceId || (noteField && typeof plan.note !== 'string')) {
    return Response.json({ message: 'Invalid approval command from reporting' }, { status: 502 });
  }
  const prefix = service === 'catalog' ? '/api/v1/supply/orders/' : '/api/v1/ff/requests/';
  const path = prefix + encodeURIComponent(original.sourceId) + '/' + endpoint;
  const body = noteField ? { [noteField]: plan.note } : null;
  if (plan.command === 'FIREFIGHTING_REJECT') {
    if (!['AWAITING_BURSAR', 'AWAITING_PRINCIPAL', 'APPROVED'].includes(plan.expectedStatus)) {
      return Response.json({ message: 'Missing or invalid projected approval stage' }, { status: 502 });
    }
    body.expectedStatus = plan.expectedStatus;
  }
  const result = await sendCommand(service, path, body);
  await result.body?.cancel();
  if (!result.ok) {
    if (result.status === 404) return Response.json({ message: 'Approval target not found' }, { status: 404 });
    if (result.status >= 400 && result.status < 500) {
      return Response.json({ message: 'Owner rejected the approval command' }, { status: 409 });
    }
    return Response.json({ message: 'Approval owner is unavailable' }, { status: 502 });
  }
  return Response.json({
    id: service + ':' + original.sourceId, sourceType: service.toUpperCase(), sourceId: original.sourceId,
    status: action === 'approve' ? 'APPROVED' : 'REJECTED',
  });
}

module.exports = { approvalRequest, commitApproval };
