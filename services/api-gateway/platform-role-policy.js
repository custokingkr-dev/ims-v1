'use strict';

// An upper bound for the primary SUPERADMIN role. Owner services remain authoritative for permissions and scope.
function platformRoleAllowed(role, service, method, upstreamPath, search = '') {
  if (String(role || '').toUpperCase() !== 'SUPERADMIN') return true;
  let path;
  try { path = decodeURIComponent(upstreamPath); } catch { return false; }
  if (path.includes('\\') || /(?:^|\/)\.{1,2}(?:\/|$)/.test(path)) return false;
  const read = method === 'GET';
  if (service === 'identity') return method === 'POST' && path === '/api/v1/users/provisioning/platform/operator-superadmin'
    || read && path === '/api/v1/rbac/operators'
    || ['GET', 'POST'].includes(method) && /^\/api\/v1\/auth\/(introspect|refresh|logout)$/.test(path);
  if (service === 'tenant') return read && path === '/api/v1/sa/schools';
  if (service === 'audit') return method === 'POST' && path === '/api/v1/audit/events';
  if (service === 'reporting') return read && path === '/api/v1/approvals'
    || method === 'POST' && /^\/api\/v1\/approvals\/catalog:[^/]+\/(approve|reject)$/.test(path);
  if (service === 'catalog') {
    if (read && /^\/api\/v1\/(catalog|supply)\/orders\/[^/]+\/export$/.test(path)) return true;
    if (/^\/api\/v1\/(catalog|supply)\/orders\/[^/]+\/quotation(?:\/(?:send|reopen|accept|download))?$/.test(path)) {
      if (path.endsWith('/quotation')) return read || method === 'PUT';
      return path.endsWith('/download') ? read : method === 'POST';
    }
    if (method === 'POST' && /^\/api\/v1\/(catalog|supply)\/orders\/[^/]+\/lines\/[0-9a-fA-F-]{36}\/design$/.test(path)) return true;
    if (read && /^\/api\/v1\/(catalog\/(categories|items)|supply\/catalog-categories|supply\/product-catalog\/(categories|forms\/[^/]+))$/.test(path)) return true;
    if (read && /^\/api\/v1\/(catalog|supply)\/orders(?:\/(?:page|pending-approval|stats|summary|by-number\/[^/]+|[^/]+(?:\/(?:form|tracker-summary|production-workflow|assets(?:\/[^/]+\/content)?))?))?$/.test(path)) return true;
    if (read && /^\/api\/v1\/sa\/orders(?:\/[^/]+)?$/.test(path)) return true;
    if (method === 'PATCH' && /^\/api\/v1\/(catalog|supply)\/orders\/[^/]+(?:\/status)?$/.test(path)) return true;
    if (method === 'PATCH' && /^\/api\/v1\/sa\/orders\/[^/]+\/status$/.test(path)) return true;
    if (method === 'PUT' && /^\/api\/v1\/(catalog|supply)\/orders\/[^/]+\/(quote|production-workflow\/stages\/[^/]+)$/.test(path)) return true;
    if (method === 'POST' && /^\/api\/v1\/(catalog|supply)\/orders\/[^/]+\/(place|deliver|design-approved|superadmin-approve|superadmin-reject|vendor-paid|tracker\/ensure|workbook-preview|assets|design-revisions|production-workflow\/stages\/[^/]+\/complete)$/.test(path)) return true;
    return method === 'DELETE' && /^\/api\/v1\/(catalog|supply)\/orders\/[^/]+\/assets\/[^/]+$/.test(path);
  }
  if (service === 'workflow') {
    if (read && /^\/api\/v1\/workflows\/production-orders(?:\/[^/]+)?$/.test(path)) return true;
    if (method === 'POST' && /^\/api\/v1\/workflows\/production-orders\/[^/]+\/tracks\/[^/]+\/stages\/[^/]+\/actions$/.test(path)) return true;
    if (['GET', 'PUT'].includes(method) && /^\/api\/v1\/workflows\/item-orders\/[^/]+\/whatsapp-consent$/.test(path)) return true;
    if (read && /^\/api\/v1\/workflows\/item-orders\/[^/]+\/whatsapp-alerts$/.test(path)) return true;
    if (read && /^\/api\/v1\/workflows\/item-orders\/[^/]+\/telegram-alerts$/.test(path)) return true;
    if (method === 'POST' && /^\/api\/v1\/workflows\/item-orders\/[^/]+\/whatsapp-alerts\/[0-9a-fA-F-]{36}\/retry$/.test(path)) return true;
    if (method === 'POST' && path === '/api/v1/workflows/vendor-categories') return true;
    if (method === 'PUT' && /^\/api\/v1\/workflows\/vendor-categories\/[A-Z][A-Z0-9_]{1,39}$/.test(path)) return true;
    if (path === '/api/v1/workflows/vendors' && new URLSearchParams(search).getAll('includeInactive')
      .some(value => !['false', '0'].includes(value.toLowerCase()))) return false;
    if (read && /^\/api\/v1\/workflows\/item-orders(?:\/templates(?:\/[^/]+)?|\/[^/]+(?:\/(runtime|revision-history|activity|calls|whatsapp-groups))?)?$/.test(path)) return true;
    if (read && /^\/api\/v1\/workflows\/(designers|vendors|vendor-categories)$/.test(path)) return true;
    if (method === 'PUT' && /^\/api\/v1\/workflows\/item-orders\/[^/]+\/(assignee|contacts|designer|vendor-selections|steps\/\d+\/(assignee|data))$/.test(path)) return true;
    return method === 'POST' && /^\/api\/v1\/workflows\/item-orders\/[^/]+\/(calls|claim|notes|steps\/\d+\/(complete|reopen|sign-off|request-review))$/.test(path);
  }
  return false;
}

module.exports = { platformRoleAllowed };
