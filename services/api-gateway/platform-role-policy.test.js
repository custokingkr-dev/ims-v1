'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');

test('Superadmin can read and act on production orders while profile administration stays Operator Superadmin only', () => {
  const { platformRoleAllowed: allowed } = require('./platform-role-policy');
  for (const path of ['/api/v1/workflows/production-orders', '/api/v1/workflows/production-orders/CK-7']) {
    assert.equal(allowed('SUPERADMIN', 'workflow', 'GET', path), true, path);
    assert.equal(allowed('SUPERADMIN', 'workflow', 'DELETE', path), false, path);
  }
  assert.equal(allowed('SUPERADMIN', 'workflow', 'POST', '/api/v1/workflows/production-orders/CK-7/tracks/SATIN/stages/DESIGNING/actions'), true);
  for (const path of ['/api/v1/workflows/production-templates', '/api/v1/workflows/production-templates/TIES_SATIN/publish',
    '/api/v1/workflows/production-orders/CK-7/migration-preview', '/api/v1/workflows/production-orders/CK-7/migration-apply']) {
    for (const method of ['GET', 'POST', 'PUT', 'DELETE']) assert.equal(allowed('SUPERADMIN', 'workflow', method, path), false, method + ' ' + path);
  }
  assert.equal(allowed('SUPERADMIN', 'workflow', 'POST', '/api/v1/workflows/production-orders/CK-7/tracks/SATIN/stages/DESIGNING/actions/extra'), false);
  assert.equal(allowed('SUPERADMIN', 'catalog', 'GET', '/api/v1/workflows/production-orders/CK-7'), false);
});

test('Superadmin can read the pinned order runtime and revision history without workflow setup authority',()=>{
  const {platformRoleAllowed:allowed}=require('./platform-role-policy');
  for(const suffix of ['runtime','revision-history']) {
    const path=`/api/v1/workflows/item-orders/CK-7/${suffix}`;
    assert.equal(allowed('SUPERADMIN','workflow','GET',path),true);
    for(const method of ['POST','PUT','PATCH','DELETE']) assert.equal(allowed('SUPERADMIN','workflow',method,path),false);
    assert.equal(allowed('SUPERADMIN','workflow','GET',path+'/extra'),false);
    assert.equal(allowed('SUPERADMIN','billing','GET',path),false);
  }
  for(const path of ['/api/v1/workflows/configurations','/api/v1/workflows/configurations/migrations/candidates'])
    assert.equal(allowed('SUPERADMIN','workflow','GET',path),false);
});

test('Superadmin can export saved order details and upload a design to an existing line only',()=>{
  const {platformRoleAllowed:allowed}=require('./platform-role-policy');
  for(const prefix of ['catalog','supply']) {
    assert.equal(allowed('SUPERADMIN','catalog','POST',`/api/v1/${prefix}/orders/CK-1/design-revisions`),true);
    assert.equal(allowed('SUPERADMIN','catalog','GET',`/api/v1/${prefix}/orders/CK-1/export`),true);
    assert.equal(allowed('SUPERADMIN','catalog','POST',`/api/v1/${prefix}/orders/CK-1/lines/11111111-1111-4111-8111-111111111111/design`),true);
    assert.equal(allowed('SUPERADMIN','catalog','POST',`/api/v1/${prefix}/orders/CK-1/export`),false);
    assert.equal(allowed('SUPERADMIN','catalog','DELETE',`/api/v1/${prefix}/orders/CK-1/lines/11111111-1111-4111-8111-111111111111/design`),false);
  }
});
test('Superadmin can read scoped Telegram order history without Telegram sender access', () => {
  const { platformRoleAllowed: allowed } = require('./platform-role-policy');
  assert.equal(allowed('SUPERADMIN', 'workflow', 'GET', '/api/v1/workflows/item-orders/CK-7/telegram-alerts'), true);
  for (const method of ['GET', 'POST', 'PUT']) assert.equal(allowed('SUPERADMIN', 'notification', method, '/api/v1/notifications/telegram/settings'), false);
  assert.equal(allowed('SUPERADMIN', 'workflow', 'POST', '/api/v1/workflows/item-orders/CK-7/telegram-alerts'), false);
});
test('Superadmin retains scoped order WhatsApp consent, history and retry but not sender or staff administration', () => {
  const { platformRoleAllowed } = require('./platform-role-policy');
  for (const [method, suffix] of [['GET', 'whatsapp-consent'], ['PUT', 'whatsapp-consent'], ['GET', 'whatsapp-alerts'], ['POST', 'whatsapp-alerts/00000000-0000-0000-0000-000000000001/retry']])
    assert.equal(platformRoleAllowed('SUPERADMIN', 'workflow', method, '/api/v1/workflows/item-orders/CK-7/' + suffix), true, method + ' ' + suffix);
  for (const [service, method, path] of [['identity', 'GET', '/api/v1/users/me/whatsapp-contact'], ['identity', 'PUT', '/api/v1/users/whatsapp-contacts/7'], ['notification', 'GET', '/api/v1/notifications/order-date-alerts/settings'], ['notification', 'PUT', '/api/v1/notifications/order-date-alerts/settings'], ['workflow', 'DELETE', '/api/v1/workflows/item-orders/CK-7/whatsapp-consent'], ['workflow', 'POST', '/api/v1/workflows/item-orders/CK-7/whatsapp-alerts/arbitrary/retry']])
    assert.equal(platformRoleAllowed('SUPERADMIN', service, method, path), false, method + ' ' + path);
});

test('Superadmin category management and review requests stay within exact workflow operations', () => {
  const { platformRoleAllowed: allowed } = require('./platform-role-policy');
  for (const [method, path] of [
    ['POST', '/api/v1/workflows/vendor-categories'],
    ['PUT', '/api/v1/workflows/vendor-categories/OFFSET_PRINTERS'],
    ['POST', '/api/v1/workflows/item-orders/CK-7/steps/7/request-review'],
    ['POST', '/api/v1/workflows/item-orders/CK-7/steps/7/sign-off'],
  ]) assert.equal(allowed('SUPERADMIN', 'workflow', method, path), true, method + ' ' + path);
  for (const [method, path] of [
    ['POST', '/api/v1/workflows/item-orders/CK-7/head-approval/approve'],
    ['POST', '/api/v1/workflows/item-orders/CK-7/head-approval/request-changes'],
    ['POST', '/api/v1/workflows/vendors'],
    ['PUT', '/api/v1/workflows/vendors/1'],
    ['DELETE', '/api/v1/workflows/vendor-categories/OFFSET_PRINTERS'],
    ['POST', '/api/v1/workflows/vendor-categories/extra'],
    ['PUT', '/api/v1/workflows/vendor-categories/OFFSET_PRINTERS/extra'],
  ]) assert.equal(allowed('SUPERADMIN', 'workflow', method, path), false, method + ' ' + path);
  assert.equal(allowed('SUPERADMIN', 'billing', 'POST', '/api/v1/workflows/vendor-categories'), false);
});

test('Superadmin can only use the exact operator-account creation operation in Identity', () => {
  const { platformRoleAllowed } = require('./platform-role-policy');
  const path = '/api/v1/users/provisioning/platform/operator-superadmin';
  assert.equal(platformRoleAllowed('SUPERADMIN', 'identity', 'POST', path), true);
  for (const method of ['GET', 'PUT', 'PATCH', 'DELETE']) assert.equal(platformRoleAllowed('SUPERADMIN', 'identity', method, path), false);
  for (const sibling of ['/api/v1/users', '/api/v1/users/provisioning/schools/1/users/ADMIN', path + '/extra']) {
    assert.equal(platformRoleAllowed('SUPERADMIN', 'identity', 'POST', sibling), false);
  }
  assert.equal(platformRoleAllowed('SUPERADMIN', 'billing', 'POST', path), false);
});

test('Superadmin ceiling admits existing order execution and narrowly scoped support reads', () => {
  const { platformRoleAllowed } = require('./platform-role-policy');
  for (const [service, method, path] of [
    ['catalog', 'GET', '/api/v1/catalog/orders/page'],
    ['catalog', 'GET', '/api/v1/supply/orders/CK-7/form'],
    ['catalog', 'PUT', '/api/v1/catalog/orders/CK-7/quote'],
    ['catalog', 'POST', '/api/v1/catalog/orders/CK-7/superadmin-approve'],
    ['catalog', 'PATCH', '/api/v1/sa/orders/CK-7/status'],
    ['workflow', 'GET', '/api/v1/workflows/item-orders/templates'],
    ['workflow', 'POST', '/api/v1/workflows/item-orders/CK-7/steps/5/complete'],
    ['workflow', 'GET', '/api/v1/workflows/vendors'],
    ['tenant', 'GET', '/api/v1/sa/schools'],
    ['identity', 'GET', '/api/v1/rbac/operators'],
    ['reporting', 'POST', '/api/v1/approvals/catalog%3ACK-7/approve'],
  ]) assert.equal(platformRoleAllowed('SUPERADMIN', service, method, path), true, method + ' ' + path);
});

test('removed Superadmin APIs stay denied for encoded paths, aliases and stale administrative grants', () => {
  const { platformRoleAllowed } = require('./platform-role-policy');
  for (const [service, method, path] of [
    ['student', 'GET', '/api/v1/student-photo-imports'],
    ['catalog', 'POST', '/api/v1/catalog/orders'],
    ['catalog', 'GET', '/api/v1/supply/product-catalog/admin/categories'],
    ['tenant', 'GET', '/api/v1/schools'],
    ['identity', 'POST', '/api/v1/rbac/users/7/platform-roles'],
    ['workflow', 'PUT', '/api/v1/workflows/item-orders/templates/NOTEBOOK_ORDER_TRACKER/steps/5/sla'],
    ['workflow', 'POST', '/api/v1/workflows/vendors'],
    ['workflow', 'GET', '/api/v1/workflows/settings/internal-approval-group'],
    ['workflow', 'GET', '/api/v1/workflows/school-whatsapp-groups/7'],
    ['workflow', 'GET', '/api/v1/workflows/school-whatsapp-groups/7/items'],
    ['workflow', 'GET', '/api/v1/workflows/time-slots/7'],
    ['workflow', 'PUT', '/api/v1/workflows/item-orders/CK-7/whatsapp-groups/school'],
    ['workflow', 'PUT', '/api/v1/workflows/time-slots/7/NOTEBOOK_ORDER_TRACKER/5'],
    ['reporting', 'GET', '/api/v1/reporting/vendor-dues'],
    ['reporting', 'POST', '/api/v1/approvals/firefighting%3AFF-7/approve'],
    ['billing', 'GET', '/api/v1/sa/invoices'],
    ['billing', 'GET', '/api/v1/catalog/orders'],
    ['firefighting', 'GET', '/api/v1/ff/requests'],
    ['workflow', 'PUT', '/api/v1/workflows/%64esigners/3'],
    ['catalog', 'GET', '/api/v1/catalog/orders/%ZZ'],
  ]) assert.equal(platformRoleAllowed('SUPERADMIN', service, method, path), false, method + ' ' + path);
  // Ordinary roles still rely on their existing owner scope/permissions, with no new gateway grant.
  assert.equal(platformRoleAllowed('OPERATIONS', 'catalog', 'GET', '/api/v1/catalog/orders'), true);
  assert.equal(platformRoleAllowed('OPERATOR_SUPERADMIN', 'workflow', 'POST', '/api/v1/workflows/vendors'), true);
});

test('Superadmin active vendor choices do not expose archived setup records through query flags', () => {
  const { platformRoleAllowed } = require('./platform-role-policy');
  assert.equal(platformRoleAllowed('SUPERADMIN', 'workflow', 'GET', '/api/v1/workflows/vendors', '?includeInactive=true'), false);
  assert.equal(platformRoleAllowed('SUPERADMIN', 'workflow', 'GET', '/api/v1/workflows/vendors', '?includeInactive=false&includeInactive=true'), false);
  assert.equal(platformRoleAllowed('SUPERADMIN', 'workflow', 'GET', '/api/v1/workflows/vendors', '?includeInactive=false'), true);
});

test('Superadmin may read and share a quotation, and only Operator Superadmin may save it', () => {
  const { platformRoleAllowed } = require('./platform-role-policy');
  for (const prefix of ['catalog', 'supply']) {
    const base = `/api/v1/${prefix}/orders/CK-1/quotation`;
    assert.equal(platformRoleAllowed('SUPERADMIN', 'catalog', 'GET', base), true);
    assert.equal(platformRoleAllowed('SUPERADMIN', 'catalog', 'PUT', base), false);
    assert.equal(platformRoleAllowed('OPERATOR_SUPERADMIN', 'catalog', 'PUT', base), true);
    assert.equal(platformRoleAllowed('SUPERADMIN', 'catalog', 'GET', base + '/download'), true);
    for (const action of ['send', 'reopen', 'accept']) assert.equal(platformRoleAllowed('SUPERADMIN', 'catalog', 'POST', `${base}/${action}`), true, action);
    for (const [method, path] of [['DELETE', base], ['POST', base], ['POST', base + '/download'], ['GET', base + '/send'], ['POST', base + '/send/extra']])
      assert.equal(platformRoleAllowed('SUPERADMIN', 'catalog', method, path), false, method + ' ' + path);
    assert.equal(platformRoleAllowed('SUPERADMIN', 'billing', 'GET', base), false);
  }
  assert.equal(platformRoleAllowed('OPERATOR_SUPERADMIN', 'catalog', 'DELETE', '/api/v1/supply/orders/CK-1/quotation'), true);
  assert.equal(platformRoleAllowed('SUPERADMIN', 'billing', 'GET', '/api/v1/sa/invoices'), false);
});

test('Superadmin is denied every invoice and seller path while the quotation paths stay open', () => {
  const { platformRoleAllowed } = require('./platform-role-policy');
  const methods = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'];
  for (const prefix of ['catalog', 'supply']) {
    const order = `/api/v1/${prefix}/orders/CK-1`;
    for (const method of methods) {
      for (const path of [`${order}/quotation/invoice`, `${order}/invoice/download`, `${order}/invoice/send`, `${order}/invoice`])
        assert.equal(platformRoleAllowed('SUPERADMIN', 'catalog', method, path), false, `${method} ${path}`);
    }
    assert.equal(platformRoleAllowed('SUPERADMIN', 'catalog', 'GET', `${order}/quotation`), true);
    assert.equal(platformRoleAllowed('SUPERADMIN', 'catalog', 'POST', `${order}/quotation/accept`), true);
    assert.equal(platformRoleAllowed('SUPERADMIN', 'catalog', 'GET', `${order}/quotation/download`), true);
  }
  for (const path of ['/api/v1/supply/order-invoices', '/api/v1/supply/order-invoices/stats',
    '/api/v1/supply/order-invoices/11111111-1111-4111-8111-111111111111/payment-status', '/api/v1/supply/invoice-seller-profile']) {
    for (const method of methods) assert.equal(platformRoleAllowed('SUPERADMIN', 'catalog', method, path), false, `${method} ${path}`);
    assert.equal(platformRoleAllowed('OPERATOR_SUPERADMIN', 'catalog', 'GET', path), true, path);
  }
  assert.equal(platformRoleAllowed('SUPERADMIN', 'catalog', 'POST', '/api/v1/supply/orders/CK-1/quotation%2Finvoice'), false);
});
